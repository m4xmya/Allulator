package dev.nxnative.android;

import android.app.ActivityManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Environment;
import android.util.Log;

import com.allulator.core.EngineId;
import com.allulator.core.GameRef;
import com.allulator.core.GameStatus;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The engine's list of games as Allulator sees it: keys, status, removing. Blocking; called on the engine's one worker thread. */
final class NxLibrary {
    private static final String TAG = "nxnative";
    static final String NO_ACCESS = "Allulator may not read this place yet. Allow access to all files first.";

    private NxLibrary() {}

    // ---- Which game ----

    /** The same on every start, whatever pack folder the game uses (Game.orderId changes with it) */
    static String key(Game g) { return g.titleId + "|" + g.gameDir; }

    static Game of(Context c, String key) {
        for (Game g : Game.load(c)) if (key(g).equals(key)) return g;
        return null;
    }

    static Game at(Context c, File dump) {
        for (Game g : Game.load(c)) if (GameList.samePath(g.gameDir, dump.getPath())) return g;
        return null;
    }

    static Game put(Context c, Game g, List<String> replace) {
        forget(g);
        return Game.put(c, unnamed(c, g, replace), replace);
    }

    // ---- The name the person gave it ----

    /** The name the list shows: the person's own word for word, else the game's with its edition */
    static String title(Context c, Game g) { return edition(c, g) && !Game.renamed(c, g) ? Edition.name(g) : g.name; }

    static void rename(Context c, Game g, String wanted) {
        String own = GameNames.original(Prefs.gameNames(c), g.orderId(), g.name), w = GameNames.clean(wanted);
        boolean shown = edition(c, g) && w.equals(Edition.name(new Game(g.titleId, own, g.gameDir, g.packDir)));   // the name it had anyway, sent back unchanged
        Game.rename(c, g, shown ? "" : w);
        forget(g);
    }

    /**
     * An entry with its own name, for {@link Game#put}, which writes the person's name over it again. Game keeps that name by title and pack folder: it moves along
     * when the entry this one takes the place of had another pack folder
     */
    private static Game unnamed(Context c, Game g, List<String> replace) {
        synchronized (Game.class) {
            for (Game x : Game.load(c)) {
                boolean same = x.titleId.equalsIgnoreCase(g.titleId) && (GameList.samePath(x.gameDir, g.gameDir) || replace != null && replace.contains(x.gameDir));
                if (!same || !Game.renamed(c, x)) continue;
                String own = g.name.equals(x.name) ? GameNames.original(Prefs.gameNames(c), x.orderId(), x.name) : g.name;
                moveName(c, x, g, own);
                return new Game(g.titleId, own, g.gameDir, g.packDir, g.used);
            }
        }
        return g;
    }

    private static void moveName(Context c, Game from, Game to, String own) {
        Prefs.gameNames(c, GameNames.put(GameNames.remove(Prefs.gameNames(c), from.orderId()), to.orderId(), own, from.name));
    }

    /** The entry of this dump uses this pack from now on */
    static void usePack(Context c, File dump, File pack) {
        Game g = at(c, dump);
        if (g == null || g.packDir.equals(pack.getPath())) return;
        put(c, new Game(g.titleId, g.name, g.gameDir, pack.getPath(), g.used), null);
    }

    static boolean mayRead(Context c, File f) {
        return CopyPlan.inApp(AppStorage.root(c), f.getPath()) || PickedNup.is(c, f) || Environment.isExternalStorageManager();
    }

    /** Whether f is dir or below it, links followed */
    static boolean inside(File f, File dir) {
        try {
            return f.getCanonicalFile().toPath().startsWith(dir.getCanonicalFile().toPath());
        } catch (IOException e) {
            return f.getAbsoluteFile().toPath().startsWith(dir.getAbsoluteFile().toPath());
        }
    }

    /** "Games/Name" for /storage/emulated/0/Games/Name */
    static String place(String path) {
        String home = Environment.getExternalStorageDirectory().getPath() + "/";
        return path.startsWith(home) ? path.substring(home.length()) : path;
    }

    // ---- The list ----

    static List<GameRef> games(Context c) {
        List<Game> list = Game.load(c);
        Map<String, File> icons = NxIcons.of(c, list);
        List<GameRef> out = new ArrayList<>();
        for (Game g : list) {
            Status s = status(c, g);
            out.add(ref(g, s, icons.get(key(g)), title(c, g)));
        }
        return out;
    }

    static GameRef ref(Context c, Game g) { return ref(g, status(c, g), NxIcons.of(c, List.of(g)).get(key(g)), title(c, g)); }

    private static GameRef ref(Game g, Status s, File icon, String title) {
        return new GameRef(EngineId.SWITCH2, key(g), title, place(g.gameDir), g.used, s.status, icon, s.detail);
    }

    private static boolean edition(Context c, Game g) {
        try {
            return Edition.on(c, g.titleId) && Edition.offered(g);
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- Status ----

    static final class Status {
        final GameStatus status;
        final String detail;
        Status(GameStatus status, String detail) { this.status = status; this.detail = detail; }
    }

    private static final class Seen {
        final String stamp;
        final long at;
        final Status status;
        Seen(String stamp, long at, Status status) { this.stamp = stamp; this.at = at; this.status = status; }
    }

    /** Whether nobody has tested this game on a phone and it was not started yet in spite of that (NxLaunch asks once) */
    static boolean untried(Context c, String id) { return ExperimentalGames.contains(id) && !Prefs.of(c).getBoolean(Prefs.gameKey("experimental_ack", id), false); }

    static void tried(Context c, String id) { if (untried(c, id)) Prefs.of(c).edit().putBoolean(Prefs.gameKey("experimental_ack", id), true).commit(); }

    /** What nothing on disk tells apart (a file deep inside a folder dump) is looked at again after this long */
    private static final long FRESH_MS = 60_000;
    private static final Map<String, Seen> seen = new HashMap<>();
    private static final Set<String> mended = new HashSet<>();

    static void forget(Game g) { synchronized (seen) { seen.remove(key(g)); } }

    static void forgetAll() { synchronized (seen) { seen.clear(); } }

    static Status status(Context c, Game g) {
        try {
            File dump = new File(g.gameDir);
            Job j = NxPrepare.running(c);
            if (NxPrepare.isFor(j, g)) {
                String text = NxPrepare.workingText(j);
                boolean code = j.redoesCode() || !plays(c, g);
                if (!code) text = text.replace("Preparing", "Building shaders");   // only its shaders are made
                return new Status(!code && draws(new File(g.packDir), g.titleId) ? GameStatus.READY : GameStatus.BUSY, text);
            }
            NxPrepare.Wish w = NxPrepare.wish(c, dump);
            if (w != null) {
                if (plays(c, g)) return new Status(GameStatus.READY, draws(new File(g.packDir), g.titleId) ? "Its shaders are built later" : DARK);
                String hold = w.own ? NxAuto.hold(c) : null;
                if (hold != null) return needs(hold);
                if (!NxPrepare.held(c)) return new Status(GameStatus.BUSY, "Waiting to be prepared");
                return new Status(GameStatus.NEEDS_SETUP, "Waits for another game's preparation");
            }
            String stamp = stamp(c, g);
            long now = System.currentTimeMillis();
            synchronized (seen) {
                Seen s = seen.get(key(g));
                if (s != null && s.stamp.equals(stamp) && now - s.at >= 0 && now - s.at < FRESH_MS) return s.status;
            }
            Status s = look(c, g);
            synchronized (seen) { seen.put(key(g), new Seen(stamp, now, s)); }
            return s;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "status of " + g.titleId, e);
            return new Status(GameStatus.MISSING, "Its files cannot be read");
        }
    }

    private static String stamp(Context c, Game g) {
        File dump = new File(g.gameDir), pack = new File(g.packDir), tsv = new File(pack, "pack.tsv"), shaders = new File(pack, "shaders");
        File job = Job.fileOf(DumpCheck.workOf(dump, g.titleId)), lib = Pack.libraryOf(pack);
        return dump.lastModified() + ":" + dump.length() + ":" + tsv.lastModified() + ":" + tsv.length() + ":" + shaders.lastModified() + ":" + (lib == null ? 0 : lib.lastModified())
                + ":" + job.lastModified() + ":" + g.packDir + ":" + Prefs.layerEnv(c, g.titleId) + ":" + Prefs.folder(c, "save_" + g.titleId) + ":" + Environment.isExternalStorageManager()
                + ":" + Edition.on(c, g.titleId) + ":" + NxPrepare.problem(dump);
    }

    private static Status needs(String detail) { return new Status(GameStatus.NEEDS_SETUP, detail); }

    private static Status missing(String detail) { return new Status(GameStatus.MISSING, detail); }

    /** MainActivity.problem's order, in one line each. Everything on disk is looked at; no hash of a whole file is made */
    private static Status look(Context c, Game card) {
        if (Profile.of(card.titleId) == null) return missing("This version of Allulator cannot run it");
        if (!mayRead(c, new File(card.gameDir))) return needs("Allow access to all files first");
        Game g = Edition.forPlay(c, card);
        if (g == null) return needs("The Switch 2 Edition is not prepared");
        g = mend(c, g);
        if (Folders.goneSave(c, g) != null) return needs("Its save folder is gone");
        if (lost(c, g) != null) return missing("Files not found");
        File pd = new File(g.packDir), dump = new File(g.gameDir);
        boolean isDump = Pack.isDump(dump);
        Pack p = pack(pd);
        if (p == null || p.simulated || p.unfinishedModule() != null || PackCheck.rewriting(c, pd, dump, g.titleId) != null) {
            Job j = NxPrepare.unfinished(dump, g.titleId);
            if (j != null) return needs(NxPrepare.stoppedText(j));
            if (NxPrepare.problem(dump) != null) return needs("Preparing did not start");
            return needs(isDump ? "Prepare it first" : "Its prepared data is missing");
        }
        BuildCheck.Result b = BuildCheck.build(p, dump);
        switch (b.kind) {
            case OK: break;
            case UNSUPPORTED: case ROMFS: return new Status(GameStatus.READY, "Untested version");
            case UNREADABLE: return missing("The game file cannot be read");
            default: return needs(isDump ? "Prepare it again" : "Its prepared data is for another version");
        }
        if (!hasShaders(c, pd, g.titleId)) return needs(isDump ? "Prepare it again" : "Its prepared data is for another version of Allulator");
        return new Status(GameStatus.READY, !draws(pd, g.titleId) ? DARK : untried(c, g.titleId) ? "Not tested yet" : "");
    }

    private static final String DARK = "Black at first: its shaders are made while you play";

    /** A pack folder that is gone is looked for again, and an older shader library that only needs a new header gets it: once in each start of the app */
    static Game mend(Context c, Game g) {
        Game n = Folders.repack(c, g);
        if (!n.packDir.equals(g.packDir) && Game.renamed(c, g)) moveName(c, g, n, GameNames.original(Prefs.gameNames(c), g.orderId(), g.name));
        if (mended.add(n.packDir) && pack(new File(n.packDir)) != null && Pack.libraryProblem(new File(n.packDir), n.titleId) != null) Pack.restamp(new File(n.packDir), n.titleId);
        return n;
    }

    static Pack pack(File dir) {
        try { return Pack.read(dir); } catch (IOException e) { return null; }
    }

    /**
     * Whether there is a library the game can draw with from its first frame. Without one the shaders come a few dozen at a time while it runs, on a black screen for
     * minutes, so it is not called ready while all of them are being built anyway
     */
    static boolean draws(File pd, String id) {
        return Pack.libraryProblem(pd, id) == null || Pack.playableLibrary(pd, id) != null || Pack.legacyLibrary(pd, id) != null;
    }

    /** The library of an earlier version that holds every shader of the game, made from the same tables; null when there is none, or one of this version */
    static File wholeOlder(File pd, String id) {
        Profile p = Profile.of(id);
        return p == null ? null : ShaderLibs.completeOlder(pd, id, BuildConfig.NX_DMSH_VK_CHAIN, BuildConfig.NX_DMSH_VK_ABI, p.shaderInputs, p.shaderTotal);
    }

    /** Whether the game draws something with this pack: its own shader library, an older one, or shaders made while it runs */
    static boolean hasShaders(Context c, File pd, String id) {
        return draws(pd, id) || Pack.shadersOnDemand(pd, id, Prefs.layerEnv(c, id));
    }

    /** Whether it can be started as it is, a preparation of its shaders aside */
    static boolean plays(Context c, Game g) {
        Pack p = pack(new File(g.packDir));
        return p != null && !p.simulated && p.unfinishedModule() == null && lost(c, g) == null && BuildCheck.build(p, new File(g.gameDir)).ok() && hasShaders(c, p.dir, g.titleId);
    }

    /** What is gone of the game's own files, for the log; null while they are there or nothing can be told */
    static String lost(Context c, Game g) {
        File f = new File(g.gameDir);
        if (PickedNup.is(c, g.gameDir)) return PickedNup.problem(c, f);
        return GameFile.gone(f.exists(), Environment.isExternalStorageManager() || CopyPlan.inApp(AppStorage.root(c), g.gameDir)) ? f + " is not there" : null;
    }

    // ---- Work on one game that must not meet a start, or other work ----

    private static final Set<String> busy = new HashSet<>();

    static synchronized boolean take(String titleId) { return busy.add(titleId); }

    static synchronized void give(String titleId) { busy.remove(titleId); }

    static synchronized boolean isBusy(String titleId) { return busy.contains(titleId) || SaveUi.busy(titleId) || PackUi.busy(titleId); }

    /** Whether a game of this engine is open now */
    static boolean gameOpen(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> l = am == null ? null : am.getRunningAppProcesses();
        if (l != null) for (ActivityManager.RunningAppProcessInfo p : l) if (p.processName != null && p.processName.endsWith(GameActivity.PROCESS)) return true;
        return false;
    }

    /** The app's name and version, as Android shows them */
    static String app(Context c) {
        PackageManager pm = c.getPackageManager();
        String name = c.getApplicationInfo().loadLabel(pm).toString();
        try { return name + " " + pm.getPackageInfo(c.getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException e) { return name; }
    }

    /**
     * Whether a game of any platform is on the screen now. One that waits behind another app does not count. The processes games run in are named
     * for their engine and end the same way (docs/ALLULATOR_PLAN.md, "Architecture")
     */
    static boolean playing(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> l = am == null ? null : am.getRunningAppProcesses();
        if (l != null) for (ActivityManager.RunningAppProcessInfo p : l) {
            boolean seen = p.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND || p.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE;
            if (seen && p.processName != null && p.processName.startsWith(c.getPackageName() + ":") && p.processName.endsWith("_game")) return true;
        }
        return false;
    }

    /** Why the app's own files must be left alone now, or null */
    static String hold(Context c) {
        if (gameOpen(c)) return "A game is running. Stop it first.";
        if (NxPrepare.running(c) != null || NxPrepare.alive(c)) return "A game is being prepared. Wait until it is done, or pause it.";
        String why = StorageUi.busy(c, Game.load(c));
        return why == null ? null : why.endsWith(".") ? why : why + ".";
    }

    // ---- Removing ----

    private static final class Files {
        final List<StorageScan.Item> items;
        final File copy, work, own;   // own: its prepared data in the game's own folder (NxHome)
        Files(List<StorageScan.Item> items, File copy, File work, File own) { this.items = items; this.copy = copy; this.work = work; this.own = own; }
        boolean none() { return items.isEmpty() && copy == null && work == null && own == null; }
    }

    /** Only what the app made for this one game. Its saves and the person's own game files are never in it */
    private static Files filesOf(Context c, Game g, List<Game> all) {
        StorageScan.Roots r = StorageUi.roots(c, all);
        List<StorageScan.Item> items = new ArrayList<>();
        boolean twin = false;   // the same game from another folder shares the title's own folders
        for (Game x : all) if (!x.gameDir.equals(g.gameDir) && x.titleId.equalsIgnoreCase(g.titleId)) twin = true;
        if (!twin) items = StorageScan.distinct(StorageScan.gameData(r, new StorageScan.Listed(g.titleId, g.gameDir, g.packDir), StorageUi.listed(all)));
        File copy = null;
        if (CopyPlan.isCopy(AppStorage.root(c), g.gameDir) && new File(g.gameDir).exists()) {
            copy = new File(g.gameDir);
            for (File s : r.saves) if (inside(s, copy)) { copy = null; break; }
        }
        File own = twin ? null : NxHome.shaders(c, g.titleId);
        return new Files(items, copy, NxPrepare.workFiles(c, g), own != null && own.isDirectory() && GameList.samePath(own.getPath(), g.packDir) ? own : null);
    }

    static String removable(Context c, Game g) {
        List<Game> all = Game.load(c);
        Files f = filesOf(c, g, all);
        if (f.none()) return null;
        File packs = AppStorage.packs(c), temp = new File(AppStorage.root(c), "temp");
        Map<String, Long> parts = new LinkedHashMap<>();
        for (StorageScan.Item i : f.items) {
            String what = inside(i.file, packs) ? "Its prepared data" : inside(i.file, temp) ? "Its shader cache and temporary files" : "Its logs and links";
            parts.merge(what, i.bytes, Long::sum);
        }
        if (f.own != null) parts.merge("Its prepared data", StorageScan.size(f.own), Long::sum);
        if (f.work != null) parts.merge("Files left by preparing it", StorageScan.size(f.work), Long::sum);
        if (f.copy != null) parts.put("Allulator's own copy of the game", StorageScan.size(f.copy));
        StringBuilder s = new StringBuilder();
        for (Map.Entry<String, Long> e : parts.entrySet()) s.append(e.getKey()).append(" (").append(StorageScan.bytes(e.getValue())).append(")\n");
        return s.append(f.copy != null ? "Your saves stay." : "The game's own files and your saves stay.").toString();
    }

    /** @return why it did not work, or null */
    static String remove(Context c, Game g, boolean files) {
        File dump = new File(g.gameDir);
        if (NxPrepare.isFor(NxPrepare.running(c), g)) return g.name + " is being prepared. Pause that in its settings first, then remove it.";
        if (isBusy(g.titleId)) return "A backup or an export of " + g.name + " is running. Wait until it is done.";
        if (SaveUi.gameRunning(c, g)) return g.name + " is running. Stop it first.";
        if (files) {
            String why = hold(c);
            if (why != null) return why;
        }
        List<Game> before = Game.load(c);   // with this game, so that its save folders stay protected
        Files f = files ? filesOf(c, g, before) : null;
        NxPrepare.dequeue(c, dump);
        synchronized (Game.class) {
            List<Game> list = Game.load(c);
            list.removeIf(x -> x.gameDir.equals(g.gameDir) && x.titleId.equals(g.titleId));
            Game.save(c, list);
        }
        forget(g);
        Job j = NxPrepare.current(c);
        if (NxPrepare.isFor(j, g)) Job.remember(c, null);
        Covers.delete(c, g.orderId());
        PickedNup.forget(c, dump);
        NxIcons.forget(c, g);
        NxHome.set(c, g.titleId, null);   // the save folder in there stays the game's
        if (f == null) return null;

        List<String> left = new ArrayList<>(StorageScan.delete(StorageUi.roots(c, before), f.items).problems);
        if (f.work != null) {
            NxPrepare.deleteWorkFiles(c, g);
            if (f.work.exists()) left.add(f.work.getPath());
            else f.work.getParentFile().delete();   // only when nothing else is in it
        }
        if (f.copy != null && !GameCopy.deleteCopy(c, f.copy)) left.add(f.copy.getPath());
        if (f.own != null && !com.allulator.core.GameFolders.INSTANCE.wipe(f.own)) left.add(f.own.getPath());
        if (left.isEmpty()) return null;
        Log.w(TAG, "remove " + g.titleId + ": " + left);
        return g.name + " left the library, but some of its files could not be deleted.";
    }
}
