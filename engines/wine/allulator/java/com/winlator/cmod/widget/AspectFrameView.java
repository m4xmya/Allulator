package com.winlator.cmod.widget;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.View;

import com.winlator.cmod.widget.gpu.KgslLoadFallback;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Draws the pillarbox/letterbox area around the fitted PC game picture in four selectable modes:
 * <ul>
 *   <li>{@link #MODE_BLACK}: classic pure black bars (centered).</li>
 *   <li>{@link #MODE_PATTERN}: centered picture framed by an obsidian-and-gold ornamental tapestry.</li>
 *   <li>{@link #MODE_RIGHT_GUIDE}: picture shifted flush right, merging both empty strips into one
 *       wide left dock holding interactive quick-action buttons, a Winlator shortcuts guide, a PC /
 *       controller legend, and a live 1-line status footer.</li>
 *   <li>{@link #MODE_RIGHT_STATS}: picture shifted flush right, turning the wide left dock into a
 *       live FPS, sparkline, multi-sensor thermal, GPU load, CPU clocks, battery power, and RAM
 *       telemetry dashboard.</li>
 * </ul>
 * Static chrome is rendered into a cached offscreen bitmap; live telemetry in Modes 2/3 refreshes
 * at 2 Hz with all sysfs/proc/KGSL reads performed off the UI thread.
 */
public final class AspectFrameView extends View {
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

    private int mode = MODE_BLACK;
    private float picLeft, picTop, picRight, picBottom;
    private boolean hasRect;
    private Actions actions;
    private VulkanRendererControls frameGenSource;

    // Offscreen cache for static background/artwork/chrome
    private Bitmap cache;
    private int cacheW, cacheH, cacheMode;
    private float cacheL, cacheT, cacheR, cacheB;
    private boolean cachePaused, cacheControls;

    // Interactive quick-action button hit boxes (active in MODE_RIGHT_GUIDE & MODE_RIGHT_STATS)
    private static final int ACT_MENU = 0, ACT_PAUSE = 1, ACT_CONTROLS = 2, ACT_MODE = 3, ACT_COUNT = 4;
    private final RectF[] btnRects = new RectF[ACT_COUNT];
    private int flashBtn = -1;
    private final Runnable clearFlash = () -> { flashBtn = -1; invalidate(); };

    // Live frame counter (works even when Winlator's floating HUD is off)
    private final AtomicInteger frameAccum = new AtomicInteger(0);
    private long lastFpsNs;
    private long lastGenFrames;
    private boolean genPrimed;

    // Sparkline ring buffer
    private static final int HIST_LEN = 36;
    private final float[] fpsHist = new float[HIST_LEN];
    private int histCount, histHead;
    private float statsBodyTop;
    private float dockX0, dockX1;

    // Live telemetry state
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

    private volatile boolean zonesScanned;
    private final List<File> cpuTempFiles = new ArrayList<>(), gpuTempFiles = new ArrayList<>(),
            ddrTempFiles = new ArrayList<>(), skinTempFiles = new ArrayList<>();
    private List<CpuCluster> clusters;

    // Latest polled values (written by bg thread / tick, read on UI thread)
    private volatile boolean fpsFresh;
    private long askedNs;
    private volatile float liveFps, dispFps, frameMs;
    private volatile boolean fgActive;
    private volatile String fgName = "FG";
    private volatile int gpuBusyPct = -1;
    private volatile int throttleLevel = -1;
    private volatile int batLevel = -1;
    private volatile boolean batCharging;
    private volatile float batTemp = Float.NaN, batVolts = Float.NaN, batWatts = Float.NaN;
    private volatile float cpuTempC = Float.NaN, gpuTempC = Float.NaN, ddrTempC = Float.NaN, skinTempC = Float.NaN;
    private volatile long appRssBytes = -1, memTotalBytes, memAvailBytes;
    private volatile boolean memLow;
    private volatile float[] cpuCapGHz = new float[0], cpuMaxGHz = new float[0];
    private volatile String gpuSysfsPath;
    private volatile boolean gpuSysfsProbed;

    private static final String[] GPU_BUSY_PATHS = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/kgsl/kgsl-3d0/devfreq/gpu_load",
            "/sys/class/misc/mali0/device/utilisation",
            "/sys/class/misc/mali0/device/utilization"
    };

    // Reusable drawing objects
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path sparkPath = new Path();
    private final Path sparkFill = new Path();
    private final Path diamondPath = new Path();
    private final RectF tmp = new RectF();

    // PC / XInput controller reference grid (6 rows x 2 cols)
    private static final String[] GUIDE_KEYS = {
            "RT", "LT", "RB", "LB",
            "A",  "B",  "X",  "Y",
            "L3", "R3", "⊞",  "☰"
    };
    private static final String[] GUIDE_LABELS = {
            "Fire / R2", "Aim / L2", "Action R1", "Skill L1",
            "Confirm",   "Cancel",   "Reload",    "Interact",
            "Sprint",    "Camera",   "Map / Tab", "Esc / Menu"
    };
    private static final String[] GUIDE_ICONS = {
            "▶", "◀", "⏶", "⏷",
            "●", "✕", "■", "▲",
            "◉", "◎", "❖", "≡"
    };

    // Palette matching Elden Native / OnePlus 15 obsidian-and-gold aesthetic
    private static final int COL_BG_DARK = 0xFF0A0B0E;
    private static final int COL_BG_MID  = 0xFF13151A;
    private static final int COL_BG_EDGE = 0xFF1B1D24;
    private static final int COL_GOLD    = 0xFFD2AC62;
    private static final int COL_GOLD_HI = 0xFFF2D694;
    private static final int COL_GOLD_LO = 0xFF6B5327;
    private static final int COL_GOLD_DM = 0x44C8A252;
    private static final int COL_LATTICE = 0x1AC8A252;
    private static final int COL_CARD_BG = 0xCC16181F;
    private static final int COL_TEXT_HI = 0xFFF1ECE1;
    private static final int COL_TEXT_LO = 0xFFA8A295;
    private static final int COL_GREEN   = 0xFF66BB6A;
    private static final int COL_AMBER   = 0xFFFFCA28;
    private static final int COL_RED     = 0xFFEF5350;
    private static final int COL_CYAN    = 0xFF4FC3F7;
    private static final int COL_BAR_BG  = 0x55363228;

    private final Runnable telemetryTick = new Runnable() {
        @Override
        public void run() {
            if (!telemetryRunning || !isRightDocked(mode)) return;
            sampleFpsOnUiThread();
            ticks++;
            scheduleBackgroundPoll();
            invalidate();
            uiHandler.postDelayed(this, 500L);
        }
    };

    private final Runnable backgroundPoll = this::pollHardwareMetrics;

    public AspectFrameView(Context c) {
        super(c);
        appCtx = c.getApplicationContext();
        powerManager = c.getSystemService(PowerManager.class);
        activityManager = c.getSystemService(ActivityManager.class);
        batteryManager = c.getSystemService(BatteryManager.class);
        for (int i = 0; i < ACT_COUNT; i++) btnRects[i] = new RectF();
        setWillNotDraw(false);
    }

    public static int clampMode(int m) {
        return m < MODE_BLACK || m >= MODE_COUNT ? MODE_BLACK : m;
    }

    public static boolean isRightDocked(int m) {
        return m == MODE_RIGHT_GUIDE || m == MODE_RIGHT_STATS;
    }

    public void setActions(Actions a) {
        actions = a;
        invalidateCache();
    }

    public void setFrameGenerationSource(VulkanRendererControls source) {
        frameGenSource = source;
        genPrimed = false;
        lastGenFrames = 0;
    }

    public void recordFrame() {
        frameAccum.incrementAndGet();
    }

    public void recordFrames(long count) {
        if (count > 0) frameAccum.addAndGet((int) Math.min(count, 10000L));
    }

    /** For the menu, which asks every second. @return frames per second since it last asked, or -1: it did not ask just before */
    public int framesNow() {
        long now = System.nanoTime();
        long since = now - askedNs;
        askedNs = now;
        if (telemetryRunning) return Math.round(liveFps);   // its own clock takes the frames away
        int frames = frameAccum.getAndSet(0);
        return since < 200_000_000L || since > 3_000_000_000L ? -1 : Math.round(frames / (since / 1e9f));
    }

    public void setMode(int m) {
        int cm = clampMode(m);
        if (mode == cm) return;
        mode = cm;
        invalidateCache();
        setVisibility(mode == MODE_BLACK ? GONE : VISIBLE);
        if (isRightDocked(mode) && isAttachedToWindow()) {
            startTelemetry();
        } else {
            stopTelemetry();
        }
        invalidate();
    }

    public int getMode() {
        return mode;
    }

    public void setPictureRect(float x, float y, float w, float h) {
        float l = x, t = y, r = x + w, b = y + h;
        if (hasRect && Math.abs(l - picLeft) < 0.5f && Math.abs(t - picTop) < 0.5f
                && Math.abs(r - picRight) < 0.5f && Math.abs(b - picBottom) < 0.5f) return;
        picLeft = l; picTop = t; picRight = r; picBottom = b;
        hasRect = true;
        invalidateCache();
        invalidate();
    }

    public void refreshState() {
        if (!isRightDocked(mode)) return;
        boolean paused = actions != null && actions.isPaused();
        boolean ctrls = actions != null && actions.isControlsVisible();
        if (paused != cachePaused || ctrls != cacheControls) {
            invalidateCache();
            invalidate();
        }
    }

    public void onActivityResume() {
        if (isRightDocked(mode)) startTelemetry();
    }

    public void onActivityPause() {
        stopTelemetry();
    }

    private void startTelemetry() {
        if (telemetryRunning) return;
        telemetryRunning = true;
        lastFpsNs = System.nanoTime();
        frameAccum.set(0);
        genPrimed = false;
        uiHandler.removeCallbacks(telemetryTick);
        uiHandler.post(telemetryTick);
    }

    private void stopTelemetry() {
        telemetryRunning = false;
        uiHandler.removeCallbacks(telemetryTick);
    }

    /** Called by TouchpadView when a tap lands on a quick-action button in the left dock. */
    public boolean handleDockTap(float x, float y) {
        if (!isRightDocked(mode) || actions == null || !hasRect || x >= picLeft) return false;
        for (int i = 0; i < ACT_COUNT; i++) {
            if (btnRects[i].contains(x, y)) {
                flashBtn = i;
                removeCallbacks(clearFlash);
                postDelayed(clearFlash, 180);
                invalidate();
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                switch (i) {
                    case ACT_MENU:     actions.openMenu();       break;
                    case ACT_PAUSE:    actions.togglePause();    break;
                    case ACT_CONTROLS: actions.toggleControls(); break;
                    case ACT_MODE:     actions.cycleMode();      break;
                }
                return true;
            }
        }
        return false;
    }

    public boolean isDockButton(float x, float y) {
        if (!isRightDocked(mode) || !hasRect || x >= picLeft) return false;
        for (int i = 0; i < ACT_COUNT; i++) {
            if (btnRects[i].contains(x, y)) return true;
        }
        return false;
    }

    private void sampleFpsOnUiThread() {
        long now = System.nanoTime();
        long dt = now - lastFpsNs;
        if (dt < 200_000_000L) return;
        int frames = frameAccum.getAndSet(0);
        lastFpsNs = now;
        float sec = dt / 1e9f;
        float fps = frames / sec;
        if (frames > 0 || fpsFresh) {
            liveFps = fps;
            frameMs = fps > 0.1f ? (1000f / fps) : 0f;
            fpsFresh = frames > 0;
        }

        // Check LSFG / WFG generated frames if active
        VulkanRendererControls src = frameGenSource;
        boolean fgOn = src != null && src.isFrameGenerationEnabled();
        fgActive = fgOn;
        if (fgOn) {
            long totalGen = src.getGeneratedFrameCount();
            if (genPrimed && totalGen >= lastGenFrames) {
                float genFps = (totalGen - lastGenFrames) / sec;
                dispFps = liveFps + genFps;
            } else {
                dispFps = liveFps;
            }
            lastGenFrames = totalGen;
            genPrimed = true;
            String eng = src.getFrameGenerationEngine();
            fgName = "wfg".equalsIgnoreCase(eng) ? "WFG" : "LSFG";
        } else {
            dispFps = 0f;
            genPrimed = false;
        }

        if (fpsFresh) {
            float shown = (fgActive && dispFps > liveFps) ? dispFps : liveFps;
            fpsHist[histHead] = shown;
            histHead = (histHead + 1) % HIST_LEN;
            if (histCount < HIST_LEN) histCount++;
        }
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
        // 1. Process RSS & System RAM
        try {
            String status = new String(Files.readAllBytes(new File("/proc/self/status").toPath()), StandardCharsets.US_ASCII);
            appRssBytes = parseVmRssBytes(status);
        } catch (Throwable ignored) {}
        if (activityManager != null) {
            activityManager.getMemoryInfo(memInfo);
            memAvailBytes = memInfo.availMem;
            memTotalBytes = memInfo.totalMem;
            memLow = memInfo.lowMemory;
        }

        // 2. Multi-sensor Thermal Zones (CPU, GPU, DDR, Skin/Body)
        scanThermalZonesOnce();
        cpuTempC = readMaxTempC(cpuTempFiles);
        gpuTempC = readMaxTempC(gpuTempFiles);
        ddrTempC = readMaxTempC(ddrTempFiles);
        skinTempC = readMaxTempC(skinTempFiles);

        // 3. CPU Cluster Clock Caps
        readCpuClusters();

        // 4. GPU Load % (sysfs first, then Winlator's rootless Adreno KGSL memstore fallback)
        gpuBusyPct = readGpuBusyPercent();

        // 5. Battery level, temp, volts, watts
        readBattery();

        // 6. Overall throttle state
        throttleLevel = computeThrottleLevel();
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

    private static long parseVmRssBytes(String status) {
        int idx = status.indexOf("VmRSS:");
        if (idx < 0) return -1;
        int nl = status.indexOf('\n', idx);
        String line = nl > idx ? status.substring(idx + 6, nl).trim() : status.substring(idx + 6).trim();
        String[] parts = line.split("\\s+");
        if (parts.length == 0) return -1;
        try { return Long.parseLong(parts[0]) * 1024L; } catch (NumberFormatException e) { return -1; }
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

    private int computeThrottleLevel() {
        int thermal = -1;
        float headroom = Float.NaN;
        if (powerManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermal = powerManager.getCurrentThermalStatus();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ticks % 4 == 1) {
                try { headroom = powerManager.getThermalHeadroom(10); } catch (Throwable ignored) {}
            }
        }
        float mainCap = Float.NaN;
        float[] caps = cpuCapGHz, maxs = cpuMaxGHz;
        if (caps.length > 0 && maxs[0] > 0.1f) mainCap = caps[0] / maxs[0];
        if (thermal < 0 && Float.isNaN(headroom) && Float.isNaN(mainCap)) return -1;
        if (thermal >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= 1.0f || mainCap < 0.65f) return 2;
        if (thermal >= PowerManager.THERMAL_STATUS_LIGHT || headroom >= 0.85f || mainCap < 0.85f) return 1;
        return 0;
    }

    private void invalidateCache() { cacheMode = -1; }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (isRightDocked(mode)) startTelemetry();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        stopTelemetry();
        removeCallbacks(clearFlash);
        if (cache != null) { cache.recycle(); cache = null; }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (mode == MODE_BLACK || !hasRect) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean paused = actions != null && actions.isPaused();
        boolean ctrls = actions != null && actions.isControlsVisible();
        if (cache == null || cacheW != w || cacheH != h || cacheMode != mode
                || Math.abs(cacheL - picLeft) >= 0.5f || Math.abs(cacheT - picTop) >= 0.5f
                || Math.abs(cacheR - picRight) >= 0.5f || Math.abs(cacheB - picBottom) >= 0.5f
                || cachePaused != paused || cacheControls != ctrls) {
            rebuildCache(w, h, paused, ctrls);
        }
        if (cache != null) {
            p.reset();
            p.setFilterBitmap(false);
            canvas.drawBitmap(cache, 0, 0, p);
        }

        float dp = getResources().getDisplayMetrics().density;
        if (mode == MODE_RIGHT_GUIDE && dockX1 > dockX0) {
            drawGuideMiniFooter(canvas, h, dp);
        } else if (mode == MODE_RIGHT_STATS && dockX1 > dockX0) {
            drawLiveStatsCards(canvas, h, dp);
        }

        if (isRightDocked(mode) && flashBtn >= 0 && flashBtn < ACT_COUNT) {
            p.reset();
            p.setAntiAlias(true);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x55F2D694);
            canvas.drawRoundRect(btnRects[flashBtn], 7 * dp, 7 * dp, p);
        }
    }

    private void rebuildCache(int w, int h, boolean paused, boolean ctrls) {
        if (cache == null || cache.getWidth() != w || cache.getHeight() != h) {
            if (cache != null) cache.recycle();
            try {
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError e) {
                cache = null;
                return;
            }
        } else {
            cache.eraseColor(Color.TRANSPARENT);
        }
        cacheW = w; cacheH = h; cacheMode = mode;
        cacheL = picLeft; cacheT = picTop; cacheR = picRight; cacheB = picBottom;
        cachePaused = paused; cacheControls = ctrls;
        for (int i = 0; i < ACT_COUNT; i++) btnRects[i].setEmpty();
        dockX0 = 0; dockX1 = 0; statsBodyTop = 0;

        Canvas c = new Canvas(cache);
        float dp = getResources().getDisplayMetrics().density;

        if (mode == MODE_PATTERN) {
            drawPatternMode(c, w, h, dp);
        } else if (mode == MODE_RIGHT_GUIDE) {
            drawRightGuideMode(c, h, dp, paused, ctrls);
        } else if (mode == MODE_RIGHT_STATS) {
            drawRightStatsChrome(c, h, dp, paused, ctrls);
        }
    }

    // ---- Shared Tapestry & Gold Frame Primitives ----

    private void drawTapestryFill(Canvas c, float x0, float y0, float x1, float y1, float dp, boolean edgeOnRight) {
        if (x1 - x0 < 2 || y1 - y0 < 2) return;
        c.save();
        c.clipRect(x0, y0, x1, y1);

        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        int[] cols = edgeOnRight ? new int[]{COL_BG_DARK, COL_BG_MID, COL_BG_EDGE}
                : new int[]{COL_BG_EDGE, COL_BG_MID, COL_BG_DARK};
        p.setShader(new LinearGradient(x0, y0, x1, y0, cols, new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        float cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f;
        float rad = Math.max(x1 - x0, (y1 - y0) * 0.45f);
        p.setShader(new RadialGradient(cx, cy, Math.max(1f, rad),
                new int[]{0x22D2AC62, 0x0AD2AC62, 0x00000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        float step = 22f * dp;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.8f * dp));
        p.setColor(COL_LATTICE);
        float span = (x1 - x0) + (y1 - y0);
        for (float d = -y1 + y0; d < span; d += step) {
            c.drawLine(x0 + d, y0, x0 + d + (y1 - y0), y1, p);
            c.drawLine(x0 + d, y1, x0 + d + (y1 - y0), y0, p);
        }

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x28D2AC62);
        float knotStep = step * 2f;
        float kr = 1.6f * dp;
        for (float gy = y0 + step; gy < y1; gy += knotStep) {
            for (float gx = x0 + step; gx < x1; gx += knotStep) {
                drawDiamond(c, gx, gy, kr, p);
            }
        }

        p.setShader(new LinearGradient(x0, y0, x0, y1,
                new int[]{0x55000000, 0x00000000, 0x00000000, 0x66000000},
                new float[]{0f, 0.14f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        c.restore();
    }

    private void drawGoldBorderEdge(Canvas c, float edgeX, float y0, float y1, float dp, boolean insideIsLeft) {
        float dir = insideIsLeft ? -1f : 1f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        float gw = 10f * dp;
        float gx0 = insideIsLeft ? edgeX - gw : edgeX;
        float gx1 = insideIsLeft ? edgeX : edgeX + gw;
        p.setShader(new LinearGradient(gx0, y0, gx1, y0,
                insideIsLeft ? new int[]{0x00D2AC62, 0x3AD2AC62} : new int[]{0x3AD2AC62, 0x00D2AC62},
                null, Shader.TileMode.CLAMP));
        c.drawRect(gx0, y0, gx1, y1, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 1.4f * dp));
        p.setColor(COL_GOLD);
        c.drawLine(edgeX + dir * 0.8f * dp, y0, edgeX + dir * 0.8f * dp, y1, p);

        p.setStrokeWidth(Math.max(1f, 0.8f * dp));
        p.setColor(COL_GOLD_LO);
        float innerX = edgeX + dir * 4.5f * dp;
        c.drawLine(innerX, y0 + 12 * dp, innerX, y1 - 12 * dp, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_GOLD_HI);
        drawDiamond(c, innerX, y0 + 12 * dp, 2.8f * dp, p);
        drawDiamond(c, innerX, (y0 + y1) * 0.5f, 3.4f * dp, p);
        drawDiamond(c, innerX, y1 - 12 * dp, 2.8f * dp, p);
    }

    private void drawDiamond(Canvas c, float cx, float cy, float r, Paint paint) {
        diamondPath.reset();
        diamondPath.moveTo(cx, cy - r);
        diamondPath.lineTo(cx + r, cy);
        diamondPath.lineTo(cx, cy + r);
        diamondPath.lineTo(cx - r, cy);
        diamondPath.close();
        c.drawPath(diamondPath, paint);
    }

    private void drawFiligreeDivider(Canvas c, float x0, float x1, float y, float dp) {
        float cx = (x0 + x1) * 0.5f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.9f * dp));
        p.setShader(new LinearGradient(x0, y, x1, y,
                new int[]{0x00D2AC62, COL_GOLD, 0x00D2AC62}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(x0, y, x1, y, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_GOLD_HI);
        drawDiamond(c, cx, y, 2.6f * dp, p);
    }

    private void drawCardBox(Canvas c, float x0, float y0, float x1, float y1, float dp, boolean accent) {
        tmp.set(x0, y0, x1, y1);
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(accent ? 0xD81B1712 : COL_CARD_BG);
        c.drawRoundRect(tmp, 7 * dp, 7 * dp, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.9f, (accent ? 1.0f : 0.75f) * dp));
        p.setColor(accent ? 0x88D2AC62 : COL_GOLD_DM);
        c.drawRoundRect(tmp, 7 * dp, 7 * dp, p);
    }

    private void drawProgressBar(Canvas c, float x0, float y, float w, float h, float frac, int fillCol, float dp) {
        float f = Math.max(0f, Math.min(1f, frac));
        float rad = h * 0.5f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_BAR_BG);
        tmp.set(x0, y, x0 + w, y + h);
        c.drawRoundRect(tmp, rad, rad, p);
        if (f > 0.01f) {
            p.setColor(fillCol);
            tmp.set(x0, y, x0 + Math.max(h, w * f), y + h);
            c.drawRoundRect(tmp, rad, rad, p);
        }
    }

    // ---- MODE 1: Centered + Ornamental Borders ----

    private void drawPatternMode(Canvas c, int w, int h, float dp) {
        if (picLeft > 2) {
            drawTapestryFill(c, 0, 0, picLeft, h, dp, true);
            drawSideEmblem(c, 0, 0, picLeft, h, dp, "W");
            drawGoldBorderEdge(c, picLeft, 0, h, dp, true);
        }
        if (w - picRight > 2) {
            drawTapestryFill(c, picRight, 0, w, h, dp, false);
            drawSideEmblem(c, picRight, 0, w, h, dp, "✦");
            drawGoldBorderEdge(c, picRight, 0, h, dp, false);
        }
        if (picTop > 2) {
            drawTapestryFill(c, picLeft, 0, picRight, picTop, dp, true);
            p.reset(); p.setColor(COL_GOLD); p.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
            c.drawLine(picLeft, picTop - 0.8f * dp, picRight, picTop - 0.8f * dp, p);
        }
        if (h - picBottom > 2) {
            drawTapestryFill(c, picLeft, picBottom, picRight, h, dp, true);
            p.reset(); p.setColor(COL_GOLD); p.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
            c.drawLine(picLeft, picBottom + 0.8f * dp, picRight, picBottom + 0.8f * dp, p);
        }
    }

    private void drawSideEmblem(Canvas c, float x0, float y0, float x1, float y1, float dp, String glyph) {
        float sw = x1 - x0, sh = y1 - y0;
        if (sw < 28 * dp) return;
        float cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f;

        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.9f * dp));
        p.setShader(new LinearGradient(cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f,
                new int[]{0x00D2AC62, 0x55D2AC62, 0x88D2AC62, 0x55D2AC62, 0x00D2AC62},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f, p);
        p.setShader(null);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x66D2AC62);
        drawDiamond(c, cx, y0 + sh * 0.22f, 3.2f * dp, p);
        drawDiamond(c, cx, y1 - sh * 0.22f, 3.2f * dp, p);

        float ringR = Math.min(sw * 0.34f, 32f * dp);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.4f * dp);
        p.setColor(0x77D2AC62);
        c.drawCircle(cx, cy, ringR, p);
        p.setStrokeWidth(0.8f * dp);
        p.setColor(0x44F2D694);
        c.drawCircle(cx, cy, ringR * 0.78f, p);

        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(0x99F2D694);
        tp.setTextSize(ringR * 0.85f);
        Paint.FontMetrics fm = tp.getFontMetrics();
        c.drawText(glyph, cx, cy - (fm.ascent + fm.descent) * 0.5f, tp);
    }

    // ---- Shared Left Dock Header + 2x2 Quick Action Buttons ----

    private float drawDockHeaderAndButtons(Canvas c, int h, float dp, String title, String subtitle, boolean paused, boolean ctrls) {
        if (picTop > 2) drawTapestryFill(c, picLeft, 0, picRight, picTop, dp, true);
        if (h - picBottom > 2) drawTapestryFill(c, picLeft, picBottom, picRight, h, dp, true);

        float dw = picLeft;
        if (dw < 24 * dp) return -1f;

        drawTapestryFill(c, 0, 0, dw, h, dp, true);
        drawGoldBorderEdge(c, dw, 0, h, dp, true);

        float padX = Math.max(8f * dp, Math.min(13f * dp, dw * 0.075f));
        dockX0 = padX;
        dockX1 = dw - padX - 4f * dp;
        float uw = dockX1 - dockX0;
        if (uw < 36 * dp) return -1f;

        float y = 8f * dp;
        float availH = h - 16f * dp;

        // Header
        float hdrH = Math.min(30f * dp, availH * 0.095f);
        float badgeR = Math.min(9f * dp, hdrH * 0.38f);
        p.reset(); p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x33D2AC62);
        c.drawCircle(dockX0 + badgeR, y + hdrH * 0.5f, badgeR, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.1f * dp);
        p.setColor(COL_GOLD_HI);
        c.drawCircle(dockX0 + badgeR, y + hdrH * 0.5f, badgeR, p);
        tp.reset(); tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD_HI);
        tp.setTextSize(badgeR * 1.15f);
        Paint.FontMetrics bfm = tp.getFontMetrics();
        c.drawText("W", dockX0 + badgeR, y + hdrH * 0.5f - (bfm.ascent + bfm.descent) * 0.5f, tp);

        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD_HI);
        float titleSp = Math.min(10.5f * dp, Math.max(7.8f * dp, uw * 0.088f));
        tp.setTextSize(titleSp);
        float tx = dockX0 + badgeR * 2f + 5f * dp;
        c.drawText(title, tx, y + hdrH * 0.45f, tp);

        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_LO);
        tp.setTextSize(titleSp * 0.65f);
        c.drawText(subtitle, tx, y + hdrH * 0.85f, tp);

        y += hdrH + 4f * dp;
        drawFiligreeDivider(c, dockX0, dockX1, y, dp);
        y += 6f * dp;

        // 2x2 Quick-Action Buttons
        float gap = 5f * dp;
        float btnW = (uw - gap) * 0.5f;
        float btnH = Math.min(26f * dp, Math.max(20f * dp, availH * 0.078f));
        String[] bLabels = {
                "⚙ Menu",
                paused ? "▶ Resume" : "⏸ Pause",
                ctrls ? "🎮 Hide" : "🎮 Touch",
                "🖼 Mode"
        };
        for (int i = 0; i < ACT_COUNT; i++) {
            int col = i % 2, row = i / 2;
            float bx = dockX0 + col * (btnW + gap);
            float by = y + row * (btnH + gap);
            btnRects[i].set(bx, by, bx + btnW, by + btnH);
            drawQuickButton(c, btnRects[i], bLabels[i], i == ACT_MENU, dp);
        }
        y += btnH * 2 + gap + 7f * dp;
        return y;
    }

    // ---- MODE 2: Flush-Right Game + Merged Left Interactive Guide Dock ----

    private void drawRightGuideMode(Canvas c, int h, float dp, boolean paused, boolean ctrls) {
        float y = drawDockHeaderAndButtons(c, h, dp, "WINLATOR GUIDE", "SHORTCUTS & CONTROLS", paused, ctrls);
        if (y < 0) return;
        float x0 = dockX0, x1 = dockX1, uw = x1 - x0;
        float botFooter = 24f * dp;
        float availH = h - 16f * dp;

        // Quick Guide Card
        float hintH = Math.min(48f * dp, Math.max(38f * dp, availH * 0.14f));
        drawCardBox(c, x0, y, x1, y + hintH, dp, true);

        float hx = x0 + 6f * dp;
        float hs = Math.min(7.8f * dp, Math.max(6.4f * dp, uw * 0.062f));
        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD_HI);
        tp.setTextSize(hs);
        c.drawText("QUICK SHORTCUTS", hx, y + hintH * 0.29f, tp);

        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(hs * 0.90f);
        c.drawText("• Tap ⚙ Menu or Back", hx, y + hintH * 0.59f, tp);
        tp.setColor(COL_TEXT_LO);
        c.drawText("• 4-finger tap / swipe left", hx, y + hintH * 0.85f, tp);

        y += hintH + 7f * dp;
        drawFiligreeDivider(c, x0, x1, y, dp);
        y += 5f * dp;

        // Controls Reference Grid (6 rows x 2 columns)
        float remH = (h - botFooter) - y;
        if (remH < 48 * dp) return;

        float secH = 11f * dp;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(Math.min(8.2f * dp, Math.max(6.8f * dp, uw * 0.066f)));
        c.drawText("GAMEPAD & PC KEYS", x0 + 2f * dp, y + secH * 0.78f, tp);
        y += secH + 3f * dp;

        remH = (h - botFooter) - y;
        int rows = 6;
        float gap = 4.5f * dp;
        float rowGap = 3.2f * dp;
        float rowH = Math.min(24f * dp, (remH - rowGap * (rows - 1)) / rows);
        if (rowH < 12 * dp) return;

        float colW = (uw - gap) * 0.5f;
        float ic = Math.min(rowH * 0.65f, 13f * dp);
        float keySz = Math.min(7.8f * dp, Math.max(6.0f * dp, rowH * 0.40f));
        float lblSz = Math.min(7.2f * dp, Math.max(5.8f * dp, colW * 0.125f));

        for (int i = 0; i < GUIDE_KEYS.length; i++) {
            int col = i % 2, row = i / 2;
            float rx = x0 + col * (colW + gap);
            float ry = y + row * (rowH + rowGap);

            drawCardBox(c, rx, ry, rx + colW, ry + rowH, dp, false);

            // Glyph icon badge
            float ix = rx + 4f * dp + ic * 0.5f;
            float iy = ry + rowH * 0.5f;
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setTextSize(ic * 0.85f);
            tp.setColor(COL_GOLD);
            Paint.FontMetrics ifm = tp.getFontMetrics();
            c.drawText(GUIDE_ICONS[i], ix, iy - (ifm.ascent + ifm.descent) * 0.5f, tp);

            float textX = rx + 4f * dp + ic + 3.5f * dp;
            float baseY = ry + rowH * 0.5f;
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setTextSize(keySz);
            tp.setColor(COL_GOLD_HI);
            c.drawText(GUIDE_KEYS[i], textX, baseY - 0.5f * dp, tp);

            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            tp.setTextSize(lblSz);
            tp.setColor(COL_TEXT_HI);
            c.drawText(ellipsize(GUIDE_LABELS[i], tp, (rx + colW) - textX - 3f * dp), textX, baseY + lblSz * 0.92f, tp);
        }
    }

    private void drawGuideMiniFooter(Canvas c, int h, float dp) {
        float y = h - 18f * dp;
        float x0 = dockX0, x1 = dockX1;
        drawFiligreeDivider(c, x0, x1, y - 3f * dp, dp);

        int dotCol = throttleColor(throttleLevel);
        p.reset(); p.setAntiAlias(true); p.setStyle(Paint.Style.FILL); p.setColor(dotCol);
        float dr = 3.2f * dp;
        c.drawCircle(x0 + dr + 1f * dp, y + 7f * dp, dr, p);

        StringBuilder sb = new StringBuilder();
        if (fpsFresh) {
            if (fgActive && dispFps > liveFps + 0.5f)
                sb.append(String.format(Locale.ROOT, "%.0f→%.0f fps", liveFps, dispFps));
            else
                sb.append(String.format(Locale.ROOT, "%.0f fps", liveFps));
        } else {
            sb.append("-- fps");
        }
        if (gpuBusyPct >= 0) sb.append(String.format(Locale.ROOT, " · GPU %d%%", gpuBusyPct));
        if (!Float.isNaN(batTemp)) sb.append(String.format(Locale.ROOT, " · %.0f°C", batTemp));

        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(Math.min(7.8f * dp, (x1 - x0) * 0.065f));
        c.drawText(ellipsize(sb.toString(), tp, (x1 - x0) - dr * 2 - 6f * dp), x0 + dr * 2 + 5f * dp, y + 9.5f * dp, tp);
    }

    // ---- MODE 3: Flush-Right Game + Merged Left Live Telemetry Dashboard ----

    private void drawRightStatsChrome(Canvas c, int h, float dp, boolean paused, boolean ctrls) {
        float y = drawDockHeaderAndButtons(c, h, dp, "WINLATOR STATS", "LIVE TELEMETRY", paused, ctrls);
        if (y < 0) return;
        statsBodyTop = y;
    }

    private void drawLiveStatsCards(Canvas c, int h, float dp) {
        if (statsBodyTop <= 0) return;
        float x0 = dockX0, x1 = dockX1;
        float y = statsBodyTop;
        float botPad = 7f * dp;
        float rem = (h - botPad) - y;
        if (rem < 110 * dp) return;

        float gap = 5f * dp;
        float avail = rem - gap * 3;
        float hFps = avail * 0.29f;
        float hThm = avail * 0.27f;
        float hClk = avail * 0.24f;
        float hPwr = avail * 0.20f;
        float px = x0 + 6.5f * dp, pr = x1 - 6.5f * dp, innerW = pr - px;

        // ---- CARD 1: HERO FPS + LIVE SPARKLINE ----
        drawCardBox(c, x0, y, x1, y + hFps, dp, true);
        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        String rend = actions != null ? actions.rendererLabel() : null;
        c.drawText(rend != null && !rend.isEmpty() ? ("PERF · " + rend.toUpperCase(Locale.ROOT)) : "PERFORMANCE", px, y + 10f * dp, tp);

        int thCol = throttleColor(throttleLevel);
        String thLbl = throttleLevel == 0 ? "COOL" : throttleLevel == 1 ? "WARM" : throttleLevel == 2 ? "THROTTLED" : "LIVE";
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(thCol);
        tp.setTextSize(6.6f * dp);
        c.drawText("● " + thLbl, pr, y + 10f * dp, tp);

        String fpsMain = "--";
        String fpsSub = "waiting...";
        int fpsCol = COL_GOLD_HI;
        if (fpsFresh) {
            boolean fg = fgActive && dispFps > liveFps + 0.5f;
            fpsMain = fg ? String.format(Locale.ROOT, "%.0f→%.0f", liveFps, dispFps)
                    : String.format(Locale.ROOT, "%.0f", liveFps);
            fpsSub = String.format(Locale.ROOT, "%.1f ms%s", frameMs, fg ? " · " + fgName : "");
            fpsCol = liveFps >= 55f ? COL_CYAN : liveFps >= 28.5f ? COL_GREEN : liveFps >= 20f ? COL_AMBER : COL_RED;
        }
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(fpsCol);
        float heroSz = Math.min(17.5f * dp, hFps * 0.28f);
        tp.setTextSize(heroSz);
        float heroBaseY = y + 11.5f * dp + heroSz;
        c.drawText(fpsMain, px, heroBaseY, tp);

        float numW = tp.measureText(fpsMain);
        tp.setTextSize(7.4f * dp);
        tp.setColor(COL_TEXT_LO);
        c.drawText(" FPS", px + numW, heroBaseY - 0.8f * dp, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(7.2f * dp);
        c.drawText(fpsSub, pr, heroBaseY - 0.8f * dp, tp);

        float gTop = heroBaseY + 4f * dp;
        float gBot = y + hFps - 5f * dp;
        if (gBot - gTop >= 10f * dp) drawSparkline(c, px, gTop, pr, gBot, dp);
        y += hFps + gap;

        // ---- CARD 2: MULTI-SENSOR THERMALS (CPU / GPU / BODY / BATT + DDR) ----
        drawCardBox(c, x0, y, x1, y + hThm, dp, true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        c.drawText("THERMALS", px, y + 10f * dp, tp);

        if (!Float.isNaN(ddrTempC)) {
            tp.setTextAlign(Paint.Align.RIGHT);
            tp.setColor(tempColor(ddrTempC, 75f, 88f));
            tp.setTextSize(6.6f * dp);
            c.drawText(String.format(Locale.ROOT, "DDR %.0f°C", ddrTempC), pr, y + 10f * dp, tp);
        }

        float tTop = y + 13.5f * dp;
        float tBot = y + hThm - 5f * dp;
        float tGapX = 4.5f * dp, tGapY = 4f * dp;
        float tCellW = (innerW - tGapX) * 0.5f;
        float tCellH = (tBot - tTop - tGapY) * 0.5f;
        drawTempCell(c, px,                tTop,                  tCellW, tCellH, "CPU",  cpuTempC,  75f, 88f, 100f, dp);
        drawTempCell(c, px + tCellW + tGapX, tTop,                tCellW, tCellH, "GPU",  gpuTempC,  75f, 90f, 105f, dp);
        drawTempCell(c, px,                tTop + tCellH + tGapY, tCellW, tCellH, "BODY", skinTempC, 38f, 42f, 50f,  dp);
        drawTempCell(c, px + tCellW + tGapX, tTop + tCellH + tGapY, tCellW, tCellH, "BATT", batTemp, 37f, 41f, 50f,  dp);
        y += hThm + gap;

        // ---- CARD 3: GPU LOAD & CPU CLOCK CAPS ----
        drawCardBox(c, x0, y, x1, y + hClk, dp, false);
        float cRowH = (hClk - 8f * dp) / 3f;
        float cy = y + 4.5f * dp;

        int gpuPct = gpuBusyPct;
        int gpuCol = gpuPct < 0 ? COL_TEXT_LO : gpuPct <= 75 ? COL_GREEN : gpuPct <= 92 ? COL_AMBER : COL_RED;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        c.drawText("GPU LOAD", px, cy + 7.5f * dp, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(gpuCol);
        tp.setTextSize(7.4f * dp);
        c.drawText(gpuPct >= 0 ? (gpuPct + "%") : "--", pr, cy + 7.5f * dp, tp);
        drawProgressBar(c, px, cy + 10.5f * dp, innerW, 3.2f * dp, gpuPct >= 0 ? gpuPct / 100f : 0f, gpuCol, dp);

        float[] caps = cpuCapGHz, maxs = cpuMaxGHz;
        for (int i = 0; i < 2; i++) {
            float ry = cy + (i + 1) * cRowH;
            boolean ok = i < caps.length && i < maxs.length && maxs[i] > 0.1f;
            float cap = ok ? caps[i] : 0f;
            float max = ok ? maxs[i] : 1f;
            float ratio = ok ? cap / max : 0f;
            int cCol = !ok ? COL_TEXT_LO : ratio >= 0.85f ? COL_GREEN : ratio >= 0.65f ? COL_AMBER : COL_RED;
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            tp.setColor(COL_TEXT_HI);
            tp.setTextSize(6.8f * dp);
            c.drawText(i == 0 ? "CPU Mid" : "CPU Prime", px, ry + 7.5f * dp, tp);
            tp.setTextAlign(Paint.Align.RIGHT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setColor(cCol);
            c.drawText(ok ? String.format(Locale.ROOT, "%.1f/%.1f GHz", cap, max) : "-- GHz", pr, ry + 7.5f * dp, tp);
            drawProgressBar(c, px, ry + 10.5f * dp, innerW, 3.2f * dp, ratio, cCol, dp);
        }
        y += hClk + gap;

        // ---- CARD 4: BATTERY POWER & MEMORY ----
        drawCardBox(c, x0, y, x1, y + hPwr, dp, false);
        float pRowH = (hPwr - 8f * dp) * 0.5f;
        float py = y + 4.5f * dp;

        int bLvl = batLevel;
        int bCol = bLvl < 0 ? COL_TEXT_LO : bLvl > 30 ? COL_GREEN : bLvl > 15 ? COL_AMBER : COL_RED;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        String batLeft = bLvl >= 0 ? ("BAT " + bLvl + (batCharging ? "% ⚡" : "%")) : "BAT --";
        c.drawText(batLeft, px, py + 7.5f * dp, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(6.8f * dp);
        String pwrRight = !Float.isNaN(batWatts) ? String.format(Locale.ROOT, "%.1f W", batWatts)
                : !Float.isNaN(batVolts) ? String.format(Locale.ROOT, "%.2f V", batVolts) : "";
        c.drawText(pwrRight, pr, py + 7.5f * dp, tp);
        drawProgressBar(c, px, py + 10.5f * dp, innerW, 3.2f * dp, bLvl >= 0 ? bLvl / 100f : 0f, bCol, dp);

        float my = py + pRowH;
        float memFrac = 0f;
        String appStr = "App --", ramStr = "RAM --";
        if (memTotalBytes > 0) {
            long used = Math.max(0L, memTotalBytes - memAvailBytes);
            memFrac = (float) used / (float) memTotalBytes;
            appStr = appRssBytes > 0 ? String.format(Locale.ROOT, "App %.1fG", appRssBytes / (1024f * 1024f * 1024f)) : "App --";
            ramStr = String.format(Locale.ROOT, "%.1f/%.0fG", used / (1024f * 1024f * 1024f), memTotalBytes / (1024f * 1024f * 1024f));
        }
        int ramCol = memLow ? COL_RED : memFrac > 0.85f ? COL_AMBER : COL_GOLD;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(6.7f * dp);
        c.drawText(appStr, px, my + 7.5f * dp, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(COL_TEXT_LO);
        c.drawText(ramStr, pr, my + 7.5f * dp, tp);
        drawProgressBar(c, px, my + 10.5f * dp, innerW, 3.2f * dp, memFrac, ramCol, dp);
    }

    private void drawTempCell(Canvas c, float x, float y, float w, float h, String name, float tempC, float warnC, float hotC, float maxC, float dp) {
        tmp.set(x, y, x + w, y + h);
        p.reset(); p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x88101218);
        c.drawRoundRect(tmp, 5 * dp, 5 * dp, p);
        int col = Float.isNaN(tempC) ? COL_TEXT_LO : tempColor(tempC, warnC, hotC);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.75f, 0.7f * dp));
        p.setColor((col & 0x00FFFFFF) | 0x55000000);
        c.drawRoundRect(tmp, 5 * dp, 5 * dp, p);

        tp.reset(); tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_TEXT_LO);
        tp.setTextSize(Math.min(6.8f * dp, h * 0.34f));
        c.drawText(name, x + 4.5f * dp, y + h * 0.44f, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(col);
        tp.setTextSize(Math.min(9.2f * dp, h * 0.46f));
        String val = Float.isNaN(tempC) ? "--" : String.format(Locale.ROOT, "%.0f°", tempC);
        c.drawText(val, x + w - 4f * dp, y + h * 0.50f, tp);

        float frac = Float.isNaN(tempC) ? 0f : (tempC - 20f) / Math.max(10f, maxC - 20f);
        drawProgressBar(c, x + 4f * dp, y + h - 5.5f * dp, w - 8f * dp, 2.8f * dp, frac, col, dp);
    }

    private static int tempColor(float t, float warn, float hot) {
        return t < warn ? COL_GREEN : t < hot ? COL_AMBER : COL_RED;
    }

    private void drawSparkline(Canvas c, float x0, float y0, float x1, float y1, float dp) {
        float w = x1 - x0, h = y1 - y0;
        p.reset(); p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x5508090C);
        tmp.set(x0, y0, x1, y1);
        c.drawRoundRect(tmp, 4 * dp, 4 * dp, p);

        float peak = 0f;
        for (int i = 0; i < histCount; i++) if (fpsHist[i] > peak) peak = fpsHist[i];
        float maxFps = peak > 70f ? 130f : peak > 38f ? 65f : 40f;
        float refVal = maxFps >= 120f ? 60f : 30f;
        float refY = y1 - (refVal / maxFps) * h;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.8f, 0.7f * dp));
        p.setColor(0x44D2AC62);
        c.drawLine(x0 + 2 * dp, refY, x1 - 2 * dp, refY, p);

        if (histCount < 2) return;
        sparkPath.reset();
        sparkFill.reset();
        int start = (histHead - histCount + HIST_LEN) % HIST_LEN;
        float stepX = w / (float) (HIST_LEN - 1);
        float offsetX = x0 + (HIST_LEN - histCount) * stepX;

        for (int i = 0; i < histCount; i++) {
            float v = Math.max(0f, Math.min(maxFps, fpsHist[(start + i) % HIST_LEN]));
            float gx = offsetX + i * stepX;
            float gy = y1 - (v / maxFps) * (h - 3 * dp) - 1.5f * dp;
            if (i == 0) {
                sparkPath.moveTo(gx, gy);
                sparkFill.moveTo(gx, y1);
                sparkFill.lineTo(gx, gy);
            } else {
                sparkPath.lineTo(gx, gy);
                sparkFill.lineTo(gx, gy);
            }
            if (i == histCount - 1) {
                sparkFill.lineTo(gx, y1);
                sparkFill.close();
            }
        }

        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(x0, y0, x0, y1,
                new int[]{0x55D2AC62, 0x05D2AC62}, null, Shader.TileMode.CLAMP));
        c.drawPath(sparkFill, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.3f, 1.3f * dp));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(COL_GOLD_HI);
        c.drawPath(sparkPath, p);
    }

    private static int throttleColor(int lv) {
        return lv == 0 ? COL_GREEN : lv == 1 ? COL_AMBER : lv == 2 ? COL_RED : Color.GRAY;
    }

    private static String ellipsize(String s, Paint paint, float maxW) {
        if (s == null || paint.measureText(s) <= maxW) return s == null ? "" : s;
        int n = paint.breakText(s, true, Math.max(1f, maxW - paint.measureText("…")), null);
        return n <= 0 ? "" : s.substring(0, n) + "…";
    }

    private void drawQuickButton(Canvas c, RectF box, String label, boolean accent, float dp) {
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(box.left, box.top, box.left, box.bottom,
                accent ? new int[]{0xEE342815, 0xEE221A0E} : new int[]{0xDD22242C, 0xDD15171D},
                null, Shader.TileMode.CLAMP));
        c.drawRoundRect(box, 7 * dp, 7 * dp, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, (accent ? 1.25f : 0.85f) * dp));
        p.setColor(accent ? COL_GOLD_HI : COL_GOLD);
        c.drawRoundRect(box, 7 * dp, 7 * dp, p);

        tp.reset();
        tp.setAntiAlias(true);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(accent ? COL_GOLD_HI : COL_TEXT_HI);
        float ts = Math.min(8.8f * dp, Math.max(6.8f * dp, box.width() * 0.145f));
        tp.setTextSize(ts);
        Paint.FontMetrics fm = tp.getFontMetrics();
        float cy = box.centerY() - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(label, box.centerX(), cy, tp);
    }
}
