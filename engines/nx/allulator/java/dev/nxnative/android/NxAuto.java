package dev.nxnative.android;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;

/**
 * What is prepared without being asked, while Allulator is on the screen: a preparation that was cut off goes on, and a game that had all its shaders gets
 * the ones an update of Allulator needs. What the person paused stays paused, and what failed is theirs to try again. {@link NxPrepare#pump} asks here.
 */
final class NxAuto {
    private static final String TAG = "nxnative", SWITCH = "auto_prepare";
    /** A preparation that is cut off this often at the same place, or this often at all, does not go on by itself any more */
    private static final int SAME_PLACE = 3, AT_ALL = 30;

    private NxAuto() {}

    static boolean on(Context c) { return Prefs.of(c).getBoolean(SWITCH, true); }

    static void on(Context c, boolean on) {
        Prefs.of(c).edit().putBoolean(SWITCH, on).commit();
        if (!on) NxPrepare.dequeueOwn(c);
    }

    private static SharedPreferences memory(Context c) { return Prefs.open(c, "auto_prepare"); }

    // ---- When ----

    /** Android starts such work only for an app that is on the screen */
    static boolean front() {
        ActivityManager.RunningAppProcessInfo i = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(i);
        return i.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND || i.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
    }

    /** Why nothing starts by itself now, in a few words; null when it may */
    static String hold(Context c) {
        if (lowBattery(c)) return "Waits for the charger";
        PowerManager pm = c.getSystemService(PowerManager.class);
        if (pm != null && pm.getCurrentThermalStatus() >= PackPolicy.SEVERE) return "Waits for the phone to cool down";
        return NxLibrary.gameOpen(c) ? "Waits until the running game is closed" : null;
    }

    /** As PackService reads and judges it */
    private static boolean lowBattery(Context c) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) return false;
        int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        boolean charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        return level >= 0 && scale > 0 && PackPolicy.reason(level * 100 / scale, charging, PackPolicy.NONE, "", false) != null;
    }

    // ---- A preparation that was cut off ----

    /** Goes on with the preparation in front when it was cut off. @return whether it was started */
    static boolean goOn(Context c, Job j) {
        if (!on(c) || !cutOff(c, j) || hold(c) != null) return false;
        String job = j.file.getPath() + "@" + j.created();
        int at = (int) Math.round(j.overall() * 1000), same = 0, all = 0;
        String[] was = memory(c).getString("went_on", "").split("\t");   // job, place, times at this place, times at all
        if (was.length == 4 && was[0].equals(job)) {
            all = Integer.parseInt(was[3]);
            if (Math.abs(at - Integer.parseInt(was[1])) <= 5) same = Integer.parseInt(was[2]);
        }
        if (same >= SAME_PLACE || all >= AT_ALL) return false;
        try { NxPrepare.trim(j); } catch (java.io.IOException e) { Log.w(TAG, "prepare: " + e); }
        if (NxPrepare.start(c, j) != null) return false;
        memory(c).edit().putString("went_on", job + "\t" + at + "\t" + (same + 1) + "\t" + (all + 1)).commit();
        Log.i(TAG, "prepare: goes on by itself with " + j.titleId() + " at " + at / 10 + "%, was " + j.state() + " " + j.reason());
        return true;
    }

    /** The same for a game that is not in front any more: another one was prepared since */
    static boolean goOnOther(Context c) {
        if (!on(c)) return false;
        for (Game g : Game.load(c)) if (goOn(c, NxPrepare.unfinished(new File(g.gameDir), g.titleId))) return true;
        return false;
    }

    private static boolean cutOff(Context c, Job j) {
        if (j == null || NxLibrary.at(c, j.dump()) == null || !NxLibrary.mayRead(c, j.dump()) || !j.dump().exists()) return false;
        switch (j.state()) {
            case "running": case "pending": case "queued": return true;
            case "paused": return !j.reason().equals("user");
            default: return false;
        }
    }

    // ---- Shaders again after an update ----

    /** Puts the games that need it into the line; it takes them one at a time */
    static void renew(Context c) {
        if (!on(c) || hold(c) != null) return;
        for (Game g : Game.load(c)) {
            try {
                NxPrepare.Wish w = NxPrepare.waits(c, new File(g.gameDir)) ? null : renewal(c, g);
                if (w != null) NxPrepare.enqueue(c, w);
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w(TAG, "prepare again " + g.titleId, e);
                tried(c, g);
            }
        }
    }

    /** null when the game has what it needs, if from an earlier version, never had all its shaders, or was tried with this install of the app */
    private static NxPrepare.Wish renewal(Context c, Game card) {
        String id = card.titleId;
        File dump = new File(card.gameDir);
        if (Profile.of(id) == null || Pack.libraryProblem(new File(card.packDir), id) == null || memory(c).getLong(NxLibrary.key(card), 0) == installed(c)) return null;
        if (!NxLibrary.mayRead(c, dump) || NxLibrary.lost(c, card) != null || !Pack.isDump(dump)) return null;
        Game g = NxLibrary.mend(c, card);
        File dir = new File(g.packDir);
        boolean had = Pack.libraryOf(dir) != null || !ShaderLibs.older(dir, id, BuildConfig.NX_DMSH_VK_CHAIN).isEmpty();
        if (!had || Pack.libraryProblem(dir, id) == null || NxLibrary.wholeOlder(dir, id) != null) return null;
        Job j = NxPrepare.unfinished(dump, id);
        if (j != null && !(j.state().equals("failed") && j.fix().equals(PrepareText.FIX_UPDATE) && !j.brokenApk(Job.installed(c)))) return null;   // only an update could help it, and there was one
        Pack p = NxLibrary.pack(dir);
        if (p == null || p.simulated || p.unfinishedModule() != null || !BuildCheck.build(p, dump).ok()) return null;
        // New code takes a playable game away for some minutes, so only a game that cannot be played anyway gets it by itself
        boolean code = !NxLibrary.hasShaders(c, dir, id) && Boolean.FALSE.equals(PackCheck.code(c, p, dump));
        return new NxPrepare.Wish(dump, false, code, true, true, false);
    }

    /** Not by itself again until the app is installed anew: it was started, or the person took it out of the line */
    static void tried(Context c, Game g) { memory(c).edit().putLong(NxLibrary.key(g), installed(c)).commit(); }

    /** Never 0, which stands for a game that was not tried */
    private static long installed(Context c) { return Math.max(1, Job.installed(c)); }
}
