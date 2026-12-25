package dev.nxnative.android;

import android.content.Context;
import android.os.CombinedVibration;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.InputDevice;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * The game's rumble (the host's rumble thread, nxhost_rumble_callback) on a vibrator: a controller's own (InputDevice.getVibratorManager), else the phone's, which is
 * also player 1's without a controller (the on-screen controls). A handheld's built-in pad has no vibrator of its own and need not say it is built in: the AYN Odin 2
 * Portal's is an "Xbox Wireless Controller" on USB that reports itself external, and its motor is the phone's vibrator. The host sends a player's vibration only while
 * route() has given it one (Native.rumbleRoute), and only when it changes.
 * A Switch 2 game streams HD rumble: Donkey Kong Bananza sends 400 values a second, short peaks (0.3-0.55) between near-silence. Passed on one by one, every value
 * cancelled the vibration before it and lasted about 12 ms, too short for a phone's motor to spin up: it ran at 6-9 %. So the vibrator follows the rumble's envelope
 * instead: every TICK_MS the strongest value since the last tick (and the value holding now), easing off by DECAY a tick once the game goes quiet, and a new vibration
 * only when the amplitude moved by a few steps. A square root lifts the game's usual 0.1-0.4 and keeps their order, so the game's own rumble setting still scales it.
 * The vibrators have one motor, so the sharpness (low / high frequency) is not used. DM_RUMBLE=0 in env.txt turns rumble off, DM_RUMBLE_GAIN scales it (0..3, the host's).
 */
final class Rumble {
    private final Vibrator phone;
    private final Map<Integer, Vibrator> byPlayer = new HashMap<>();   // under this
    private final VibrationAttributes attrs = android.os.Build.VERSION.SDK_INT >= 33 ? new VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_MEDIA).build() : null;   // API 33
    private static final int TICK_MS = 40, STEP = 6;   // the envelope's rate, and the least amplitude change (of 255) worth a new vibration
    private static final float DECAY = 0.6f;            // a tick's fall once the game goes quiet: about 0.2 s from full to off
    /** Per vibrator (players can share the phone's): the value now, the peak since the last tick, the level sent (0..1, under this) */
    private static final class Env { float now, peak, out; int amp; }
    private final Map<Vibrator, Env> env = new IdentityHashMap<>();
    private final Map<Vibrator, VibratorManager> multiMotor = new IdentityHashMap<>();   // under this: a controller with two motors or more, all of them driven
    private ScheduledExecutorService ticker;
    private final Map<Integer, Integer> padOf = new java.util.concurrent.ConcurrentHashMap<>();   // Allulator: the controller of each player that has one
    private volatile float strength;   // Allulator: how strong, of what the game asks for (Pads.rumble)
    private volatile boolean muted;   // the in-game panel's Rumble off (mute): the game's changes are dropped until it is on again

    Rumble(Context c) {
        VibratorManager vm = c.getSystemService(VibratorManager.class);
        Vibrator v = vm != null ? vm.getDefaultVibrator() : null;
        phone = v != null && v.hasVibrator() ? v : null;
        strength(c);
    }

    /** Allulator: the strength for every game. Off there and still used: this game's own switch is on */
    void strength(Context c) { int p = com.allulator.core.Pads.rumble(c); strength = p > 0 ? p / 100f : 1; }

    /** Right after Native.start (the host reads DM_RUMBLE then, and its lines reach the log): installs the listener and gives player 1 the phone (until a controller takes it) */
    boolean start() {
        if (!Native.setRumbleListener(this)) return false;
        set(0, phone);
        Native.note("rumble: " + (phone != null ? "the phone's vibrator" + (phone.hasAmplitudeControl() ? "" : " (no amplitude control: full strength)") : "no vibrator in the phone"));
        return true;
    }

    /** A controller has a player (after its first key, or when connected): its own vibrator, else the phone's */
    void route(int device) {
        int p = Native.devicePlayer(device);
        InputDevice d = InputDevice.getDevice(device);
        if (p < 0 || d == null) return;
        padOf.put(p, device);
        VibratorManager vm = d.getVibratorManager();
        int[] ids = vm.getVibratorIds();
        Vibrator v = ids.length > 0 ? vm.getDefaultVibrator() : phone;
        synchronized (this) {
            if (ids.length > 1 && v != null) multiMotor.put(v, vm);
        }
        if (set(p, v, com.allulator.core.PadFeel.hasOwn(device))) Native.note("rumble: player " + (p + 1) + " (" + d.getName() + ") on " + (v == null ? "no vibrator" : ids.length > 1 ? "the controller's " + ids.length + " vibrators" : ids.length > 0 ? "the controller's vibrator" : "the phone's vibrator"));
    }

    /** The host moved controllers to other players (GameActivity.padPlayers, Native.deviceFirst): every route is made again from the devices' players now */
    void reroute(Iterable<Integer> devices) {
        Integer[] players;
        synchronized (this) { players = byPlayer.keySet().toArray(new Integer[0]); }
        padOf.clear();
        for (int p : players) set(p, p == 0 ? phone : null);
        for (int id : devices) route(id);
    }

    /** A player's vibrator; true when it changed */
    private boolean set(int player, Vibrator v) { return set(player, v, false); }

    /** Allulator: @param own the controller has motors that Android does not know of (PadFeel): the game's vibration is wanted without a vibrator too */
    private boolean set(int player, Vibrator v, boolean own) {
        Vibrator was;
        synchronized (this) { was = byPlayer.get(player); if (was == v && byPlayer.containsKey(player)) return false; byPlayer.put(player, v); }
        if (was != null) was.cancel();
        Native.rumbleRoute(player, v != null || own);
        return true;
    }

    /** From the host's rumble thread (nxlaunch.c rumble): intensity 0..1, 0 = quiet. Only noted here: tick() drives the vibrator */
    @SuppressWarnings("unused")
    void onRumble(int player, float intensity, float sharpness) {
        if (muted) return;
        if (fine(player, intensity, sharpness)) intensity = 0;
        Vibrator v;
        synchronized (this) {
            v = byPlayer.get(player);
            if (v == null) return;
            Env e = env.get(v); if (e == null) env.put(v, e = new Env());
            e.now = Math.max(0, Math.min(1, intensity)); e.peak = Math.max(e.peak, e.now);
            if (ticker == null && e.now > 0) {
                ticker = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "rumble"); t.setDaemon(true); return t; });
                ticker.scheduleAtFixedRate(this::tick, 0, TICK_MS, TimeUnit.MILLISECONDS);
            }
        }
    }

    /** Allulator: a PlayStation controller on the cable follows every value by itself, the sharpness too. The square root is the vibrators' own (tick) */
    private boolean fine(int player, float intensity, float sharpness) {
        Integer pad = padOf.get(player);
        return pad != null && com.allulator.core.PadFeel.touch(pad, strength * (float)Math.sqrt(Math.max(0, Math.min(1, intensity))), sharpness);
    }

    /** Every TICK_MS: each vibrator to its envelope (the peak since the last tick, else the level easing off) */
    private void tick() {
        Map<Vibrator, Integer> send = new IdentityHashMap<>();
        synchronized (this) {
            for (Map.Entry<Vibrator, Env> m : env.entrySet()) {
                Env e = m.getValue();
                float target = Math.max(e.peak, e.now); e.peak = 0;
                e.out = Math.max(target, e.out * DECAY);
                if (e.out < 0.02f) e.out = 0;
                int amp = e.out <= 0 ? 0 : Math.max(1, Math.min(255, Math.round(255 * strength * (float)Math.sqrt(e.out))));
                if (amp == e.amp || (amp != 0 && e.amp != 0 && Math.abs(amp - e.amp) < STEP)) continue;
                e.amp = amp; send.put(m.getKey(), amp);
            }
        }
        for (Map.Entry<Vibrator, Integer> m : send.entrySet()) {
            Vibrator v = m.getKey();
            VibratorManager vm;
            synchronized (this) { vm = multiMotor.get(v); }
            if (m.getValue() == 0) {
                if (vm != null) vm.cancel(); else v.cancel();
            } else {
                // One long step that repeats: held until the next change replaces it or cancel() stops it
                VibrationEffect fx = VibrationEffect.createWaveform(new long[] {10_000}, new int[] {m.getValue()}, 0);
                if (vm != null) {
                    CombinedVibration cv = CombinedVibration.createParallel(fx);
                    if (android.os.Build.VERSION.SDK_INT >= 33 && attrs != null) vm.vibrate(cv, attrs); else vm.vibrate(cv);
                } else {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && attrs != null) v.vibrate(fx, attrs); else v.vibrate(fx);
                }
            }
        }
    }

    /** The in-game panel's Rumble switch while the game runs: off stops every vibrator at once; on takes the game's next change */
    void mute(boolean m) { muted = m; if (m) stopAll(); }

    /** The screen goes away or the game is suspended: every vibrator stops (the host sends the next change when the game rumbles again) */
    void stopAll() {
        for (int player : padOf.keySet()) fine(player, 0, 0);
        Vibrator[] all;
        VibratorManager[] vms;
        synchronized (this) {
            all = byPlayer.values().toArray(new Vibrator[0]);
            vms = multiMotor.values().toArray(new VibratorManager[0]);
            for (Env e : env.values()) { e.now = e.peak = e.out = 0; e.amp = 0; }
        }
        for (VibratorManager vm : vms) if (vm != null) vm.cancel();
        for (Vibrator v : all) if (v != null) v.cancel();
    }
}
