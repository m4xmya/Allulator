package dev.nxnative.android;

import android.content.Context;
import android.util.Log;

import com.allulator.core.AddResult;
import com.allulator.core.Found;
import com.allulator.core.GameFolders;
import com.allulator.core.GameStatus;
import com.allulator.core.Progress;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Puts a found game into the list and starts what it still needs. A game that fails here leaves nothing behind. */
final class NxAdd {
    private NxAdd() {}

    static AddResult add(Context c, Found found, Progress progress) { return add(c, found, progress, true); }

    /** Only into the list (a games folder, NxFolders): the person starts the preparation, which takes long and warms the phone */
    static AddResult card(Context c, Found found) { return add(c, found, Progress.None.INSTANCE, false); }

    private static AddResult add(Context c, Found found, Progress progress, boolean prepare) {
        File home = GameFolders.INSTANCE.around(new File(found.getPath()));
        String[] entered = new String[1];
        AddResult r = add(c, found, progress, prepare, entered);
        if (r.getGame() == null) { if (entered[0] != null) NxHome.set(c, entered[0], null); }
        else if (home != null && !prepare) GameFolders.INSTANCE.settle(c, NxBridge.INSTANCE, r.getGame(), home, Progress.None.INSTANCE);   // found in a folder: nobody else does it
        return r;
    }

    private static AddResult add(Context c, Found found, Progress progress, boolean prepare, String[] entered) {
        File f = new File(found.getPath());
        if (!NxLibrary.mayRead(c, f)) return AddResult.failed(NxLibrary.NO_ACCESS);
        if (!f.exists()) return AddResult.failed("The game's files are not there any more.");
        progress.step("Checking the game", -1);
        List<Found> now = NxFind.find(c, f);
        if (now.size() != 1) return AddResult.failed("This is not a game Allulator can run.");
        if (now.get(0).getProblem() != null) return AddResult.failed(now.get(0).getProblem());
        f = new File(now.get(0).getPath());
        String id;
        boolean own;   // the phone prepares a dump's own game; another program in it (an edition) only plays with a pack that is there
        try {
            id = Pack.playableIdOf(f);
            own = id.equals(Pack.titleIdOf(f));
        } catch (IOException e) {
            return AddResult.failed(NxFind.INCOMPLETE);
        }
        String title = Profile.of(id).name;

        Game there = NxLibrary.at(c, f);
        if (there != null) {
            NxLibrary.Status s = NxLibrary.status(c, there);
            if (s.status != GameStatus.NEEDS_SETUP) return AddResult.added(NxLibrary.ref(c, there));
        }
        List<String> replace = new ArrayList<>();   // packs and saves are kept by title: two entries of one title would share them
        for (Game x : Game.load(c)) {
            if (!x.titleId.equalsIgnoreCase(id) || GameList.samePath(x.gameDir, f.getPath())) continue;
            if (!NxLibrary.mayRead(c, new File(x.gameDir)) || NxLibrary.lost(c, x) == null)
                return AddResult.failed(title + " is already in your library, from " + NxLibrary.place(x.gameDir) + ". To use this copy, remove that one first. Your saves stay.");
            replace.add(x.gameDir);
        }
        if (progress.cancelled()) return AddResult.cancelled();
        if (NxHome.enter(c, id, f)) entered[0] = id;

        File pack;
        if (own && Pack.isDump(f) && !prepare) {
            File have = Folders.packFor(c, f, id);
            pack = have != null ? have : AppStorage.pack(c, id);
        } else if (own && Pack.isDump(f)) {
            NxPrepare.Outcome o = NxPrepare.begin(c, new NxPrepare.Wish(f, false, false, false));
            if (o.how == NxPrepare.How.FAILED && o.pack == null) return AddResult.failed(o.text);
            pack = o.pack != null ? o.pack : AppStorage.pack(c, id);
        } else {
            PackFind.Found have = Folders.find(c, null, f, id);
            if (have == null) return AddResult.failed("This game's prepared data is missing, and the phone cannot make it from these files.");
            pack = have.dir;
        }
        Game g = NxLibrary.put(c, new Game(id, there != null ? there.name : title, f.getPath(), pack.getPath(), there != null ? there.used : 0), replace);
        Log.i("nxnative", "added " + id + " from " + f + " with pack " + pack);
        return AddResult.added(NxLibrary.ref(c, g));
    }
}
