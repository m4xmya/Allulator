package com.winlator.cmod.widget;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.BitmapFactory;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.allulator.ui.Glyph;
import com.allulator.ui.PlatformLook;
import com.allulator.ui.SideButton;
import com.allulator.ui.SideKey;
import com.allulator.ui.SideReadings;
import com.allulator.ui.SideView;
import com.winlator.cmod.core.ProcessHelper;
import com.winlator.cmod.widget.gpu.KgslLoadFallback;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * What stands beside the picture (the game's settings, Side bars): black, a pattern, or the picture at the right with the controls or the
 * readings beside it. How it looks is the same in all three engines and is in {@link SideView}. This one counts the frames and reads the
 * phone's sensors by itself, on a thread of its own and only while the panel is shown.
 */
public final class AspectFrameView extends SideView {
    public static final int MODE_BLACK = 0;
    public static final int MODE_PATTERN = 1;
    public static final int MODE_RIGHT_GUIDE = 2;
    public static final int MODE_RIGHT_STATS = 3;
    public static final int MODE_COUNT = 4;

    public interface Actions {
        void openMenu();
        void togglePause();
        void toggleControls();
        void cycleMode();
        boolean isPaused();
        boolean isControlsVisible();
        String rendererLabel();
    }

    private static final SideButton TOUCH = new SideButton(Glyph.TOUCH_ON, "Touch"), HIDE = new SideButton(Glyph.TOUCH_OFF, "Hide");
    private static final String[][] KEYS = {
            {"A", "Confirm"}, {"B", "Cancel"}, {"X", "Reload"}, {"Y", "Interact"}, {"LB", "Skill"}, {"RB", "Action"},
            {"LT", "Aim"}, {"RT", "Fire"}, {"L3", "Sprint"}, {"R3", "Camera"}, {"View", "Map"}, {"Menu", "Esc"},
    };

    private Actions actions;
    private VulkanRendererControls frameGenSource;

    // The frames, counted here: the numbers over the game may be off
    private final AtomicInteger frameAccum = new AtomicInteger(0);
    private final AtomicLong allFrames = new AtomicLong();
    private long lastFpsNs, lastGenFrames, askedNs;
    private boolean genPrimed;
    private volatile float liveFps;

    private boolean telemetryRunning;
    private int ticks;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private static ExecutorService bgExecutor;
    private final Context appCtx;
    private final PowerManager powerManager;
    private final ActivityManager activityManager;
    private final ActivityManager.MemoryInfo memInfo = new ActivityManager.MemoryInfo();
    private final BatteryManager batteryManager;

    private static final class CpuCluster {
        String dir;
        int cores;
        long maxKHz, capKHz;
    }

    private boolean zonesScanned;
    private final List<File> cpuTempFiles = new ArrayList<>(), gpuTempFiles = new ArrayList<>(),
            ddrTempFiles = new ArrayList<>(), skinTempFiles = new ArrayList<>();
    private List<CpuCluster> clusters;
    private String gpuSysfsPath;
    private boolean gpuSysfsProbed;

    // Read on the thread of its own, given to the panel with the next tick
    private volatile int gpuBusyPct = -1, batLevel = -1, thermal = -1;
    private volatile boolean batCharging, memLow;
    private volatile float batTemp = Float.NaN, batVolts = Float.NaN, batWatts = Float.NaN, headroom = Float.NaN;
    private volatile float cpuTempC = Float.NaN, gpuTempC = Float.NaN, ddrTempC = Float.NaN, skinTempC = Float.NaN;
    private volatile long gameBytes, memTotalBytes, memAvailBytes;
    private volatile float[] cpuCapGHz = new float[0], cpuMaxGHz = new float[0];

    private static final String[] GPU_BUSY_PATHS = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
            "/sys/class/misc/mali0/device/utilisation",
            "/sys/class/misc/mali0/device/utilization"
    };

    private final Runnable telemetryTick = new Runnable() {
        @Override
        public void run() {
            if (!telemetryRunning) return;
            tellPanel();
            ticks++;
            scheduleBackgroundPoll();
            invalidate();
            uiHandler.postDelayed(this, 500L);
        }
    };

    private final Runnable backgroundPoll = this::pollHardwareMetrics;

    public AspectFrameView(Context c) {
        super(c, PlatformLook.WINDOWS);
        appCtx = c.getApplicationContext();
        powerManager = c.getSystemService(PowerManager.class);
        activityManager = c.getSystemService(ActivityManager.class);
        batteryManager = c.getSystemService(BatteryManager.class);
        List<SideKey> keys = new ArrayList<>();
        for (String[] k : KEYS) keys.add(new SideKey(com.allulator.core.Pads.cap(k[0]), k[1]));
        getArt().setKeys(keys);
        getArt().setHints(Arrays.asList("Menu, up here", "Back on the phone", "Four fingers at once"));
    }

    public static int clampMode(int m) { return clamp(m); }

    public static boolean isRightDocked(int m) { return beside(m); }

    public void setActions(Actions a) {
        actions = a;
    }

    /** The game's own picture at the top of the panel, or null for the platform's mark. */
    public void setGameIcon(File icon) {
        getArt().setIcon(icon != null && icon.isFile() ? BitmapFactory.decodeFile(icon.getPath()) : null);
        invalidate();
    }

    public void setFrameGenerationSource(VulkanRendererControls source) {
        frameGenSource = source;
        genPrimed = false;
        lastGenFrames = 0;
    }

    public void recordFrame() {
        allFrames.incrementAndGet();
        frameAccum.incrementAndGet();
    }

    public void recordFrames(long count) {
        if (count <= 0) return;
        allFrames.addAndGet(count);
        frameAccum.addAndGet((int) Math.min(count, 10000L));
    }

    /** Every frame of the game since it started. */
    public long framesSoFar() { return allFrames.get(); }

    /** For the menu, which asks every second. @return frames per second since it last asked, or -1: it did not ask just before */
    public int framesNow() {
        long now = System.nanoTime();
        long since = now - askedNs;
        askedNs = now;
        if (telemetryRunning) return Math.round(liveFps);   // its own clock takes the frames away
        int frames = frameAccum.getAndSet(0);
        return since < 200_000_000L || since > 3_000_000_000L ? -1 : Math.round(frames / (since / 1e9f));
    }

    @Override
    protected List<SideButton> buttons() {
        return Arrays.asList(MENU, pause(actions != null && actions.isPaused()), actions != null && actions.isControlsVisible() ? HIDE : TOUCH, SIDE);
    }

    @Override
    protected void pressed(int button) {
        if (actions == null) return;
        switch (button) {
            case 0: actions.openMenu(); break;
            case 1: actions.togglePause(); break;
            case 2: actions.toggleControls(); break;
            default: actions.cycleMode();
        }
    }

    /** Called by TouchpadView when a tap lands in the panel. */
    public boolean handleDockTap(float x, float y) { return tap(x, y); }

    public boolean isDockButton(float x, float y) { return isButton(x, y); }

    public void onActivityResume() {
        watching(isRightDocked(getMode()));
    }

    public void onActivityPause() {
        watching(false);
    }

    @Override
    protected void watching(boolean on) {
        if (telemetryRunning == on) return;
        telemetryRunning = on;
        uiHandler.removeCallbacks(telemetryTick);
        if (!on) return;
        lastFpsNs = System.nanoTime();
        frameAccum.set(0);
        genPrimed = false;
        uiHandler.post(telemetryTick);
    }

    private void tellPanel() {
        long now = System.nanoTime();
        long dt = now - lastFpsNs;
        if (dt < 200_000_000L) return;
        SideReadings r = getArt().readings;
        int frames = frameAccum.getAndSet(0);
        lastFpsNs = now;
        float sec = dt / 1e9f;
        if (frames > 0 || r.fresh) {
            liveFps = frames / sec;
            r.fps = liveFps;
            r.frameMs = frames > 0 ? 1000f / liveFps : 0f;
            r.fresh = frames > 0;
        }

        // What LSFG or WFG puts in between
        VulkanRendererControls src = frameGenSource;
        r.shownFps = 0f;
        if (src != null && src.isFrameGenerationEnabled()) {
            long made = src.getGeneratedFrameCount();
            if (genPrimed && made >= lastGenFrames) r.shownFps = liveFps + (made - lastGenFrames) / sec;
            lastGenFrames = made;
            genPrimed = true;
            r.addedBy = "wfg".equalsIgnoreCase(src.getFrameGenerationEngine()) ? "WFG" : "LSFG";
        } else genPrimed = false;

        r.gpuPercent = gpuBusyPct;
        r.cpuC = cpuTempC;
        r.gpuC = gpuTempC;
        r.memoryC = ddrTempC;
        r.bodyC = skinTempC;
        r.batteryC = batTemp;
        r.battery = batLevel;
        r.charging = batCharging;
        r.watts = batWatts;
        r.volts = batVolts;
        r.gameBytes = gameBytes;
        r.ramTotal = memTotalBytes;
        r.ramFree = memAvailBytes;
        r.ramLow = memLow;
        r.thermal = thermal;
        r.headroom = headroom;
        r.coresNow = cpuCapGHz;
        r.coresMax = cpuMaxGHz;
        String renderer = actions != null ? actions.rendererLabel() : null;
        r.driver = renderer == null ? "" : renderer;
        getArt().advance();
    }

    private void scheduleBackgroundPoll() {
        if (ticks % 2 != 1 && memTotalBytes > 0) return; // Poll hardware every ~1 s
        synchronized (AspectFrameView.class) {
            if (bgExecutor == null) {
                bgExecutor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "aspect-telemetry");
                    t.setDaemon(true);
                    return t;
                });
            }
        }
        bgExecutor.execute(backgroundPoll);
    }

    private void pollHardwareMetrics() {
        if (ticks % 8 == 1) gameBytes = readGameBytes();
        if (activityManager != null) {
            activityManager.getMemoryInfo(memInfo);
            memAvailBytes = memInfo.availMem;
            memTotalBytes = memInfo.totalMem;
            memLow = memInfo.lowMemory;
        }
        scanThermalZonesOnce();
        cpuTempC = readMaxTempC(cpuTempFiles);
        gpuTempC = readMaxTempC(gpuTempFiles);
        ddrTempC = readMaxTempC(ddrTempFiles);
        skinTempC = readMaxTempC(skinTempFiles);
        readCpuClusters();
        gpuBusyPct = readGpuBusyPercent();   // sysfs first, then Winlator's rootless Adreno KGSL memstore fallback
        readBattery();
        if (powerManager != null) {
            thermal = powerManager.getCurrentThermalStatus();
            // Android answers NaN to who asks more often than once in a second
            if (ticks % 4 == 1) try { headroom = powerManager.getThermalHeadroom(10); } catch (Throwable ignored) {}
        }
    }

    /** The memory of the game's programs. They are not in this process: Wine starts them beside it. */
    private static long readGameBytes() {
        long pages = 0;
        for (String pid : ProcessHelper.listRunningWineProcesses()) {
            try {
                pages += Long.parseLong(new String(Files.readAllBytes(new File("/proc/" + pid + "/statm").toPath()), StandardCharsets.US_ASCII).split(" ")[1]);
            } catch (IOException | RuntimeException ignored) {}   // it has just ended
        }
        return pages * android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
    }

    private void scanThermalZonesOnce() {
        if (zonesScanned) return;
        zonesScanned = true;
        File[] zs = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zs == null) return;
        for (File z : zs) {
            File tf = new File(z, "type"), vf = new File(z, "temp");
            if (!tf.canRead() || !vf.canRead()) continue;
            String t;
            try {
                t = new String(Files.readAllBytes(tf.toPath()), StandardCharsets.US_ASCII).trim().toLowerCase(Locale.ROOT);
            } catch (IOException | RuntimeException e) { continue; }
            if (t.contains("trip") || t.contains("hyst") || t.contains("step") || t.contains("limits")) continue;
            if (t.startsWith("gpuss") || t.startsWith("gpu-") || t.equals("gpu")) gpuTempFiles.add(vf);
            else if (t.startsWith("cpu-") || t.startsWith("cpuss") || t.startsWith("cpullc")) cpuTempFiles.add(vf);
            else if (t.equals("ddr") || t.startsWith("ddr-") || t.startsWith("ddr_")) ddrTempFiles.add(vf);
            else if (t.startsWith("shell_") || t.contains("skin") || t.equals("quiet-therm") || t.equals("quiet_therm")) skinTempFiles.add(vf);
        }
    }

    private static float readMaxTempC(List<File> files) {
        float best = Float.NaN;
        for (int i = 0; i < files.size(); i++) {
            long raw = readLong(files.get(i));
            if (raw <= 0) continue;
            float c = raw > 200 ? raw / 1000f : (float) raw;
            if (c < 5f || c > 135f) continue;
            if (Float.isNaN(best) || c > best) best = c;
        }
        return best;
    }

    private static long readLong(File f) {
        try {
            return Long.parseLong(new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim());
        } catch (IOException | RuntimeException e) {
            return -1;
        }
    }

    private void readCpuClusters() {
        if (clusters == null) {
            clusters = new ArrayList<>();
            File[] ps = new File("/sys/devices/system/cpu/cpufreq").listFiles((d, n) -> n.startsWith("policy"));
            if (ps != null) {
                for (File pf : ps) {
                    CpuCluster k = new CpuCluster();
                    k.dir = pf.getPath();
                    k.maxKHz = readLong(new File(pf, "cpuinfo_max_freq"));
                    try {
                        k.cores = new String(Files.readAllBytes(new File(pf, "related_cpus").toPath()), StandardCharsets.US_ASCII)
                                .trim().split("\\s+").length;
                    } catch (IOException | RuntimeException e) { k.cores = 1; }
                    if (k.maxKHz > 0) clusters.add(k);
                }
                clusters.sort((a, b) -> a.cores != b.cores ? b.cores - a.cores : Long.compare(a.maxKHz, b.maxKHz));
            }
        }
        int valid = 0;
        for (CpuCluster k : clusters) {
            k.capKHz = readLong(new File(k.dir, "scaling_max_freq"));
            if (k.capKHz > 0) valid++;
        }
        float[] caps = new float[valid], maxs = new float[valid];
        int idx = 0;
        for (CpuCluster k : clusters) {
            if (k.capKHz <= 0) continue;
            caps[idx] = k.capKHz / 1e6f;
            maxs[idx] = k.maxKHz / 1e6f;
            idx++;
        }
        cpuCapGHz = caps;
        cpuMaxGHz = maxs;
    }

    private int readGpuBusyPercent() {
        if (!gpuSysfsProbed) {
            gpuSysfsProbed = true;
            for (String path : GPU_BUSY_PATHS) {
                File f = new File(path);
                if (f.canRead()) {
                    gpuSysfsPath = path;
                    break;
                }
            }
        }
        if (gpuSysfsPath != null) {
            try {
                String raw = new String(Files.readAllBytes(new File(gpuSysfsPath).toPath()), StandardCharsets.US_ASCII).trim();
                String[] parts = raw.replace("%", "").trim().split("\\s+");
                if (parts.length == 2) {
                    long busy = Long.parseLong(parts[0]);
                    long total = Long.parseLong(parts[1]);
                    if (total > 0) return (int) Math.max(0, Math.min(100, (busy * 100L) / total));
                } else if (parts.length >= 1) {
                    return Math.max(0, Math.min(100, Integer.parseInt(parts[0])));
                }
            } catch (Throwable ignored) {}
        }
        try {
            Integer fallback = KgslLoadFallback.busyPercent();
            if (fallback != null && fallback >= 0) return Math.min(100, fallback);
        } catch (Throwable ignored) {}
        return -1;
    }

    private void readBattery() {
        Intent b = appCtx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return;
        int l = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int s = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int mv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        batLevel = (l >= 0 && s > 0) ? (l * 100 / s) : -1;
        batTemp = t != Integer.MIN_VALUE ? t / 10f : Float.NaN;
        batVolts = mv > 1000 ? mv / 1000f : (mv > 0 && mv < 20 ? (float) mv : Float.NaN);
        batCharging = st == BatteryManager.BATTERY_STATUS_CHARGING
                || st == BatteryManager.BATTERY_STATUS_FULL
                || b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        if (batteryManager != null && !Float.isNaN(batVolts)) {
            int rawI = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            if (rawI != Integer.MIN_VALUE && rawI != 0) {
                float amps = Math.abs(rawI) > 10000 ? Math.abs(rawI) / 1e6f : Math.abs(rawI) / 1000f;
                float w = amps * batVolts;
                batWatts = (w > 0.05f && w < 120f) ? w : Float.NaN;
            } else {
                batWatts = Float.NaN;
            }
        } else {
            batWatts = Float.NaN;
        }
    }
}
