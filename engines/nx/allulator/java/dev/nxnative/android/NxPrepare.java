package dev.nxnative.android;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Preparing a game for Allulator: what Ondevice.Panel decides behind its dialogs, with an answer instead of a dialog. PackService runs one job at a time, so
 * other games wait in a line on disk that {@link #pump} goes on with. Blocking; called on the engine's one worker thread.
 */
final class NxPrepare {
    private static final String TAG = "nxnative", QUEUE = "prepare-line.tsv";
    /** A service that was just asked for needs a moment before Android lists it */
    private static final long STARTING_MS = 20_000;

    private NxPrepare() {}

    enum How { RUNNING, WAITING, READY, OTHER_VERSION, FAILED }

    static final class Outcome {
        final How how;
        final String text;       // for the person; empty when there is nothing to add
        final File pack;         // the pack folder the game's entry should name, null when there is none
        Outcome(How how, String text, File pack) { this.how = how; this.text = text; this.pack = pack; }
    }

    /** What was asked for: any = an untested version was agreed to, again = check the code too, shaders = the whole shader set, own = nobody asked (NxAuto), whole = all of it again, what still fits too */
    static final class Wish {
        final File dump;
        final boolean any, again, shaders, own, whole;
        Wish(File dump, boolean any, boolean again, boolean shaders) { this(dump, any, again, shaders, false, false); }
        Wish(File dump, boolean any, boolean again, boolean shaders, boolean own, boolean whole) { this.dump = dump; this.any = any; this.again = again; this.shaders = shaders; this.own = own; this.whole = whole; }
    }

    // ---- What runs now ----

    private static final Map<String, Long> asked = new ConcurrentHashMap<>();      // job file → when its service was asked for
    private static final Map<String, String> refused = new ConcurrentHashMap<>();  // dump → why a game of the line was not started

    /** Whether PackService has a job in hand. Android lists the app's own services, in whichever process they run */
    @SuppressWarnings("deprecation")
    static boolean alive(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        List<ActivityManager.RunningServiceInfo> l = am == null ? null : am.getRunningServices(100);
        if (l != null) for (ActivityManager.RunningServiceInfo s : l) if (s.service != null && PackService.class.getName().equals(s.service.getClassName())) return true;
        return false;
    }

    private static boolean starting(File jobFile) {
        Long t = asked.get(jobFile.getPath());
        return t != null && System.currentTimeMillis() - t < STARTING_MS;
    }

    /** The job PackService has, or was last given; null when there is none that can be read */
    static Job current(Context c) {
        File f = Job.remembered(c);
        if (f == null || !f.isFile()) return null;
        try { return Job.read(f); } catch (IOException e) { return null; }
    }

    /** A job PackService works on now, or is about to */
    static Job running(Context c) {
        Job j = current(c);
        if (j == null || j.state().equals("done") || j.state().equals("failed")) return null;
        return alive(c) || starting(j.file) ? j : null;
    }

    static boolean isFor(Job j, Game g) { return j != null && GameList.samePath(j.dump().getPath(), g.gameDir); }

    /** The job beside a dump that is not finished, null when there is none */
    static Job unfinished(File dump, String titleId) {
        File f = Job.fileOf(DumpCheck.workOf(dump, titleId));
        if (!f.isFile()) return null;
        try {
            Job j = Job.read(f);
            return j.state().equals("done") || j.state().isEmpty() || !GameList.samePath(j.dump().getPath(), dump.getPath()) ? null : j;
        } catch (IOException e) {
            return null;
        }
    }

    static int percent(Job j) { return (int) Math.max(0, Math.min(99, Math.floor(j.overall() * 100))); }

    /** One line on a job PackService works on */
    static String workingText(Job j) {
        switch (j.state()) {
            case "running": return "Preparing " + percent(j) + "%";
            case "paused":
                if (j.reason().equals("battery")) return "Waiting for the charger";
                if (j.reason().equals("thermal")) return "Waiting for the phone to cool down";
                if (j.reason().equals("game")) return "Waiting while you play, at " + percent(j) + "%";
                return "Preparing " + percent(j) + "%";
            default: return "Starting to prepare";
        }
    }

    /** One line on a job that stopped before its end */
    static String stoppedText(Job j) {
        if (j.state().equals("failed")) return "Preparing did not work";
        if (j.state().equals("pending") || j.state().equals("queued")) return "Prepare it first";
        return "Preparing stopped at " + percent(j) + "%";
    }

    /** Why it stopped and what helps, in sentences */
    static String stoppedReason(Context c, Job j) {
        if (j.state().equals("failed")) {
            if (j.brokenApk(Job.installed(c))) return "This version of Allulator cannot prepare the game. An update of Allulator may fix it.";
            return "Preparing the game did not work: " + sentence(j.statusText(false).replace("tap Retry", "try again"));
        }
        String at = "Preparing the game stopped at " + percent(j) + "%";
        switch (j.state().equals("paused") ? j.reason() : "") {
            case "user": return at + " because it was paused. It goes on from there.";
            case "battery": return at + " because the battery was low. Plug in the charger. It goes on from there.";
            case "thermal": return at + " because the phone was too hot. Let it cool down first. It goes on from there.";
            case "timeout": return at + " because Android limits how long an app may work in the background. It goes on from there.";
            case "apk": return "Allulator was updated, so a part of the preparation is done again.";
            default: return at + ". It goes on from there.";
        }
    }

    private static String sentence(String s) {
        String t = s.trim();
        return t.isEmpty() || t.endsWith(".") || t.endsWith("!") ? t : t + ".";
    }

    // ---- The line ----

    private static File queueFile(Context c) { return new File(NxDirs.files(c), QUEUE); }

    static synchronized List<Wish> waiting(Context c) {
        List<Wish> out = new ArrayList<>();
        File f = queueFile(c);
        if (!f.isFile()) return out;
        try {
            for (String l : new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).split("\n")) {
                int t = l.indexOf('\t');
                if (t < 0 || t == l.length() - 1) continue;
                String flags = l.substring(0, t);
                out.add(new Wish(new File(l.substring(t + 1)), flags.contains("u"), flags.contains("a"), flags.contains("s"), flags.contains("i"), flags.contains("w")));
            }
        } catch (IOException e) {
            Log.w(TAG, "the line of games to prepare: " + e);
        }
        return out;
    }

    private static synchronized void write(Context c, List<Wish> l) {
        File f = queueFile(c), tmp = new File(f.getPath() + ".tmp");
        try {
            if (l.isEmpty()) { Files.deleteIfExists(f.toPath()); return; }
            StringBuilder s = new StringBuilder();
            for (Wish w : l) s.append('-').append(w.any ? "u" : "").append(w.again ? "a" : "").append(w.shaders ? "s" : "").append(w.own ? "i" : "").append(w.whole ? "w" : "").append('\t').append(w.dump.getPath()).append('\n');
            Files.write(tmp.toPath(), s.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.w(TAG, "the line of games to prepare: " + e);
        }
    }

    static boolean waits(Context c, File dump) { return wish(c, dump) != null; }

    /** What a game waits for in the line, null when it is not in it */
    static Wish wish(Context c, File dump) {
        for (Wish w : waiting(c)) if (GameList.samePath(w.dump.getPath(), dump.getPath())) return w;
        return null;
    }

    static void enqueue(Context c, Wish w) {
        List<Wish> l = waiting(c);
        l.removeIf(x -> GameList.samePath(x.dump.getPath(), w.dump.getPath()));
        l.add(w);
        write(c, l);
    }

    static void dequeue(Context c, File dump) {
        List<Wish> l = waiting(c);
        if (l.removeIf(x -> GameList.samePath(x.dump.getPath(), dump.getPath()))) write(c, l);
    }

    /** Takes out what nobody asked for */
    static void dequeueOwn(Context c) {
        List<Wish> l = waiting(c);
        if (l.removeIf(w -> w.own)) write(c, l);
    }

    /** True while the job in front was paused by the person or by Android: the line then waits for it, and does not start by itself */
    static boolean held(Context c) {
        Job j = current(c);
        return j != null && running(c) == null && (j.state().equals("paused") || j.state().equals("running") || j.state().equals("pending") || j.state().equals("queued"));
    }

    /** Why a game that waited was not started, null when nothing went wrong */
    static String problem(File dump) { return refused.get(GameList.canon(dump.getPath())); }

    /**
     * Takes over a finished job, goes on with one that was cut off, and starts the next game of the line: what the person asked for before what NxAuto adds.
     * Cheap when there is nothing to do
     */
    static void pump(Context c) {
        adopt(c);
        if (running(c) != null || alive(c) || !NxAuto.front()) return;
        if (NxAuto.goOn(c, current(c)) || held(c)) return;
        Wish w = next(c, false);
        if (w == null) {
            if (NxAuto.goOnOther(c)) return;
            NxAuto.renew(c);
            w = next(c, true);
            if (w == null || NxAuto.hold(c) != null) return;
            Game g = NxLibrary.at(c, w.dump);
            if (g != null) NxAuto.tried(c, g);
        }
        Outcome o;
        try {
            o = begin(c, w);
        } catch (RuntimeException e) {
            Log.w(TAG, "prepare " + w.dump, e);
            o = new Outcome(How.FAILED, "Preparing could not start.", null);
        }
        dequeue(c, w.dump);
        if (!w.own && (o.how == How.FAILED || o.how == How.OTHER_VERSION)) refused.put(GameList.canon(w.dump.getPath()), o.text);
        if (o.pack != null) NxLibrary.usePack(c, w.dump, o.pack);
    }

    private static Wish next(Context c, boolean own) {
        for (Wish w : waiting(c)) if (w.own == own) return w;
        return null;
    }

    // ---- A finished job ----

    private static String addedKey(Job j) { return j.file.getPath() + "@" + j.created(); }

    /** The last job when it is done and was not taken over yet: its game gets its pack, once (a game that was removed later does not come back) */
    static void adopt(Context c) {
        Job j = current(c);
        if (j == null || !j.state().equals("done")) return;
        String key = addedKey(j);
        if (key.equals(Prefs.open(c, "ondevice").getString("added", null)) || alive(c)) return;
        if (!ready(j)) return;
        taken(c, j);
        Pack p;
        try { p = Pack.read(j.pack()); } catch (IOException e) { return; }
        if (p.simulated) return;   // a test build's stand-in is never started
        NxLibrary.put(c, new Game(j.titleId(), p.name.isEmpty() ? j.name() : p.name, j.dump().getPath(), j.pack().getPath()), null);
        String picked = Folders.pickedPack(c, j.titleId());
        if (picked != null && !picked.equals(j.pack().getPath())) Folders.pickedPack(c, j.titleId(), j.pack().getPath());
    }

    private static void taken(Context c, Job j) { Prefs.open(c, "ondevice").edit().putString("added", addedKey(j)).commit(); }

    /** As Ondevice.Panel.ready */
    private static boolean ready(Job j) {
        if (!j.state().equals("done") || j.apkChanged()) return false;
        try {
            Pack p = Pack.read(j.pack());
            return (j.codeOnly() || Pack.libraryProblem(j.pack(), j.titleId()) == null) && p.unfinishedModule() == null && p.titleId.equals(j.titleId());
        } catch (IOException e) {
            return false;
        }
    }

    // ---- Starting ----

    /** Gives the job to PackService. @return why Android did not take it, or null */
    static String start(Context c, Job job) {
        Job j = named(c, job);
        Job.remember(c, j.file);
        if (!alive(c)) try {
            PackQueue.save(c, List.of());   // PackService keeps a line of its own: what a stopped one left in it would come first, wanted or not. The line here is the one that counts
        } catch (IOException e) {
            Log.w(TAG, "prepare: the old line: " + e);
        }
        asked.put(j.file.getPath(), System.currentTimeMillis());
        try {
            c.startForegroundService(new Intent(c, PackService.class).setAction(PackService.ACTION_START).putExtra(PackService.EXTRA_JOB, j.file.getPath()));
            return null;
        } catch (RuntimeException e) {   // Android starts such work only while the app is on the screen
            asked.remove(j.file.getPath());
            Log.w(TAG, "prepare: " + e);
            return "Android did not let the preparation start. Keep Allulator open and try again.";
        }
    }

    /** The job under the name the person gave the game: the notification shows the job's */
    private static Job named(Context c, Job j) {
        Game g = NxLibrary.at(c, j.dump());
        if (g == null || !Game.renamed(c, g) || g.name.equals(j.name())) return j;
        try {
            Job n = Job.of(j.file, new JSONObject(j.json()).put("name", g.name).toString());
            if (n == null) return j;
            n.save();
            return n;
        } catch (IOException | JSONException e) {
            Log.w(TAG, "name of " + j.titleId() + ": " + e);
            return j;
        }
    }

    static void pause(Context c) {
        try {
            c.startService(new Intent(c, PackService.class).setAction(PackService.ACTION_PAUSE).putExtra(PackService.EXTRA_FROM, "launcher"));
        } catch (RuntimeException e) {
            Log.w(TAG, "pause: " + e);
        }
    }

    static void goOnHot(Context c) {
        try {
            c.startService(new Intent(c, PackService.class).setAction(PackService.ACTION_GO_ON).putExtra(PackService.EXTRA_FROM, "launcher"));
        } catch (RuntimeException e) {
            Log.w(TAG, "go on: " + e);
        }
    }

    /** Prepares a game, or finds that nothing is left to do: the decisions of Ondevice.Panel.picked, checked and adopt */
    static Outcome begin(Context c, Wish w) {
        File dump = w.dump;
        refused.remove(GameList.canon(dump.getPath()));
        if (!NxLibrary.mayRead(c, dump)) return failed(NxLibrary.NO_ACCESS);
        Job now = running(c);
        if (now != null) {
            if (GameList.samePath(now.dump().getPath(), dump.getPath())) return new Outcome(How.RUNNING, "", now.pack());
            enqueue(c, w);
            return new Outcome(How.WAITING, "It is prepared after " + now.name() + ".", null);
        }
        dequeue(c, dump);

        File beside = null;
        boolean any = w.any;
        try {
            File f = Job.fileOf(DumpCheck.workOf(dump, Pack.titleIdOf(dump)));
            if (f.isFile()) {
                beside = f;
                try { any |= Job.read(f).tryAnyway(); } catch (IOException e) { /* another format: a new job replaces it */ }
            }
        } catch (IOException e) {
            // DumpCheck says what is wrong
        }
        DumpCheck.Result r = DumpCheck.check(dump, false, any);   // prepared data that fits needs no room: see fits
        if (!r.ok()) {
            Log.w(TAG, "prepare " + dump + ": " + r.error + " " + r.detail);
            return r.otherBuild ? new Outcome(How.OTHER_VERSION, otherVersion(r.titleId), null) : failed(plain(r));
        }

        try {
            if (beside != null) {
                Outcome o = goOn(c, r, beside, w);
                if (o != null) return o;
            }
            File pd = Folders.packFor(c, r.dump, r.titleId);
            Pack p = null;
            try { p = pd == null ? null : Pack.read(pd); } catch (IOException e) { /* no usable pack: the whole job */ }
            if (p != null && !p.simulated && p.titleId.equals(r.titleId)) return reuse(c, r, pd, p, w);

            if (!fits(r)) return noRoom(r);
            boolean covered = !ShaderLibs.requiresPreparation(r.titleId) && ShaderLibs.layerCovers(r.titleId, Prefs.layerEnv(c, r.titleId));
            Job j = Job.create(r, AppStorage.pack(c, r.titleId), covered && !w.shaders);
            j.shadersWanted(w.shaders);
            j.save();
            return started(c, j);
        } catch (Exception e) {
            Log.w(TAG, "prepare " + dump, e);
            return failed("Preparing could not start: " + e.getMessage());
        }
    }

    /** The job already beside the dump: goes on when it is the same work, null when a new one takes its place */
    private static Outcome goOn(Context c, DumpCheck.Result r, File beside, Wish w) {
        Job j;
        try { j = Job.read(beside); } catch (IOException e) { return null; }
        String s = j.state();
        if (s.equals("done") || s.isEmpty()) return null;
        if (j.dump().getPath().equals(r.dump.getPath()) && j.version() == r.version) {
            if (w.whole && j.codeOnly()) return null;
            try {
                if (w.shaders || w.whole) { j.shadersWanted(true); j.save(); } else trim(j);
            } catch (IOException e) {
                return failed("Preparing could not go on: " + e.getMessage());
            }
            return started(c, j);
        }
        return failed("Another version of this game next to it is only half prepared. Finish or remove that one first.");
    }

    /**
     * A job from before a complete older library was enough for a game that needs all its shaders: it makes the code alone, unless new shaders were asked for.
     * Without this it would keep a game that can be played waiting for thousands of shaders that it has
     */
    static void trim(Job j) throws IOException {
        if (j.codeOnly() || j.shadersWanted() || !ShaderLibs.requiresPreparation(j.titleId()) || Pack.playableLibrary(j.pack(), j.titleId()) == null) return;
        j.codeOnly(true);
        j.save();
    }

    /** A pack is there: what fits is kept, and only the rest is made again */
    private static Outcome reuse(Context c, DumpCheck.Result r, File pd, Pack p, Wish w) throws Exception {
        String id = r.titleId, env = Prefs.layerEnv(c, id);
        boolean code = PackCheck.blocking(c, p, r.dump) != null || w.again && !Boolean.TRUE.equals(PackCheck.code(c, p, r.dump));
        boolean shaders = PackCheck.shaders(pd, id) != null;
        boolean onLayer = Pack.shadersOnDemand(pd, id, env);
        boolean older = Pack.libraryOf(pd) == null && (Pack.playableLibrary(pd, id) != null || Pack.legacyLibrary(pd, id) != null);
        // All of it again: the shaders too, unless the game never had them and makes them while it runs
        if (w.whole) return adoptPack(c, r, pd, true, w.shaders || older || Pack.libraryOf(pd) != null || ShaderLibs.requiresPreparation(id));
        switch (ShaderState.need(onLayer, older, code, shaders)) {
            case NOTHING: return adoptPack(c, r, pd, false, false);
            case CODE_SHADERS_OPTIONAL: return adoptPack(c, r, pd, true, w.shaders);
            case SHADERS_OPTIONAL: return adoptPack(c, r, pd, false, w.shaders);
            default: return adoptPack(c, r, pd, code, shaders);
        }
    }

    private static Outcome adoptPack(Context c, DumpCheck.Result r, File pd, boolean code, boolean shaders) throws Exception {
        if ((code || shaders) && !fits(r)) return noRoom(r);
        Job j = Job.adopt(r, pd, code, shaders);
        j.shadersWanted(shaders);
        j.save();
        if (code || shaders) return started(c, j);
        Job.remember(c, j.file);
        taken(c, j);
        return new Outcome(How.READY, "", pd);
    }

    /** Room for a new job; one that goes on has written most of it already */
    private static boolean fits(DumpCheck.Result r) { return r.free >= DumpCheck.NEED_BYTES; }

    private static Outcome noRoom(DumpCheck.Result r) {
        if (new File(r.work, "ondevice").delete()) r.work.delete();   // DumpCheck made them; only empty folders go
        return failed(String.format(Locale.US, "Preparing needs %.0f GB of free space next to the game, and %.1f GB is free. Make some space and try again.",
                DumpCheck.NEED_BYTES / 1073741824.0, r.free / 1073741824.0));
    }

    private static Outcome started(Context c, Job j) {
        String why = start(c, j);
        return why == null ? new Outcome(How.RUNNING, "", j.pack()) : new Outcome(How.FAILED, why, j.pack());
    }

    private static Outcome failed(String text) { return new Outcome(How.FAILED, text, null); }

    // ---- A job that stopped ----

    /** Whether a stopped job may end without its shaders: the game then makes them while it is played (Ondevice.Panel.canSkip) */
    static boolean canSkipShaders(Context c, Job j) {
        if (j == null || !j.canSkipShaders() || running(c) != null) return false;
        String id = j.titleId(), env = Prefs.layerEnv(c, id);
        boolean older = Pack.playableLibrary(j.pack(), id) != null || Pack.legacyLibrary(j.pack(), id) != null, plays = false;
        try {
            Pack p = Pack.read(j.pack());
            plays = p.unfinishedModule() == null && p.titleId.equals(id) && (older || Pack.shadersOnDemand(j.pack(), id, env));
        } catch (IOException e) {
            // no pack yet: nothing plays
        }
        return ShaderState.canSkipShaders(ShaderLibs.layerCovers(id, env), older, j.redoesCode(), plays);
    }

    /** Goes on with a stopped job, changed first: without its shaders, or past the check that stopped it */
    static Outcome goOn(Context c, Job j, boolean skipShaders, boolean anyway) {
        if (running(c) != null) return failed("Another game is being prepared. Wait until it is done.");
        try {
            if (skipShaders) j.codeOnly(true); else trim(j);
            if (anyway) j.tryAnyway(true);
            j.save();
        } catch (IOException | RuntimeException e) {
            return failed("Preparing could not go on: " + e.getMessage());
        }
        return started(c, j);
    }

    /** Prepared data took the place of what a stopped job was making: the job is over. Its files stay until the person deletes them */
    static void replaced(Context c, Game g) {
        File dump = new File(g.gameDir);
        dequeue(c, dump);
        Job j = unfinished(dump, g.titleId);
        if (j == null) return;
        Job now = current(c);
        try {
            j.state("done", null, null);
            j.save();
        } catch (IOException e) {
            Log.w(TAG, "the job of " + g.titleId + ": " + e);
        }
        if (now != null && now.file.equals(j.file)) taken(c, j);   // its own folder is not the game's any more
    }

    /**
     * The files a job worked with, beside the game: only a folder this job owns, never one that holds the game or its save (Ondevice.Panel.deleteWork).
     * null when there are none, or it cannot be told
     */
    static File workFiles(Context c, Game g) {
        File f;
        try { f = Job.fileOf(DumpCheck.workOf(new File(g.gameDir), g.titleId)); } catch (RuntimeException e) { return null; }
        if (!f.isFile()) return null;
        File pack = new File(g.packDir);
        try {
            Job j = Job.read(f);
            if (!GameList.samePath(j.dump().getPath(), g.gameDir)) return null;
            if (j.ownsPack() && GameList.samePath(j.pack().getPath(), g.packDir)) pack = null;   // a test build's stand-in, in the job's own folder
        } catch (IOException e) {
            return null;
        }
        File dir = f.getParentFile();
        File save = Folders.save(c, g);
        for (File keep : new File[] {new File(g.gameDir), save, pack}) if (keep != null && (NxLibrary.inside(keep, dir) || NxLibrary.inside(dir, keep))) return null;
        return dir;
    }

    static void deleteWorkFiles(Context c, Game g) {
        File dir = workFiles(c, g);
        if (dir == null) return;
        try {
            Job j = Job.read(new File(dir, "job.json"));
            Job.deleteTree(j.splitScan(c));
            j.deleteResults(c);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "working files of " + g.titleId + ": " + e);
        }
        Job.deleteTree(dir);
    }

    // ---- Words ----

    static String otherVersion(String titleId) {
        Profile p = Profile.of(titleId);
        return "This version of " + (p == null ? "the game" : p.name) + " is untested. Allulator knows " + (p == null ? "another one" : p.supportedShort())
                + ". You can try this one, but parts of the picture may be missing, or it may not start.";
    }

    private static String plain(DumpCheck.Result r) {
        if (r.work != null) return "Allulator cannot write next to the game. Move the game to the phone's own storage and add it again.";
        return NxFind.INCOMPLETE;
    }
}
