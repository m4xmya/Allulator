package dev.nxnative.android;

import android.content.Context;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.CRC32;

/**
 * Each game's own picture, copied once from its control data (or a package's meta block) to the cache. A list never waits long for one: what is not ready in
 * time is there on the next look.
 */
final class NxIcons {
    /** How long one list may wait for all its new pictures together */
    private static final long WAIT_MS = 1200;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "nx-icons"); t.setDaemon(true); return t; });
    private static final Map<String, Future<?>> making = new HashMap<>();   // guarded by itself

    private NxIcons() {}

    private static File dir(Context c) { return new File(NxDirs.cache(c), "icons"); }

    private static String hash(String s) {
        CRC32 z = new CRC32();
        z.update(s.getBytes(StandardCharsets.UTF_8));
        return String.format(Locale.ROOT, "%08x", z.getValue());
    }

    /** One name for one state of the game's files: a dump that changed, or the other edition, gives another picture */
    private static String name(Context c, Game g) {
        File f = new File(g.gameDir);
        return g.titleId + "-" + hash(g.gameDir) + "-" + hash(f.lastModified() + ":" + f.length() + ":" + Edition.on(c, g.titleId) + ":" + Nacp.phoneLanguage());
    }

    /** The pictures that are ready, by NxLibrary.key */
    static Map<String, File> of(Context c, List<Game> games) {
        Map<String, File> out = new HashMap<>();
        Map<String, Future<?>> wait = new HashMap<>();
        for (Game g : games) {
            File f = new File(dir(c), name(c, g));
            if (f.isFile()) { if (f.length() > 0) out.put(NxLibrary.key(g), f); continue; }   // an empty file: this game has no picture
            if (!NxLibrary.mayRead(c, new File(g.gameDir)) || !PickedNup.is(c, g.gameDir) && !new File(g.gameDir).exists()) continue;
            synchronized (making) {
                Future<?> t = making.get(f.getPath());
                if (t == null) making.put(f.getPath(), t = worker.submit(() -> make(c.getApplicationContext(), g, f)));
                wait.put(NxLibrary.key(g), t);
            }
        }
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        for (Game g : games) {
            Future<?> t = wait.get(NxLibrary.key(g));
            if (t == null) continue;
            try {
                t.get(Math.max(0, end - System.nanoTime()), TimeUnit.NANOSECONDS);
                File f = new File(dir(c), name(c, g));
                if (f.length() > 0) out.put(NxLibrary.key(g), f);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                // not ready in time: the next look has it
            }
        }
        return out;
    }

    private static void make(Context c, Game g, File to) {
        try {
            byte[] b = null;
            try {
                b = read(c, g);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Log.w("nxnative", "picture of " + g.titleId + ": " + e);
            }
            if (b != null) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(b, 0, b.length, o);
                if (o.outWidth <= 0) b = null;
            }
            forget(c, g);
            File dir = to.getParentFile(), tmp = new File(dir, to.getName() + ".tmp");
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            Files.write(tmp.toPath(), b == null ? new byte[0] : b);
            Files.move(tmp.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Log.w("nxnative", "picture of " + g.titleId + ": " + e);
        } finally {
            synchronized (making) { making.remove(to.getPath()); }
        }
    }

    private static byte[] read(Context c, Game g) throws IOException {
        File dump = new File(g.gameDir);
        int program = Edition.metadataTitle(g, Edition.on(c, g.titleId)) != null ? 1 : 0;
        String language = Nacp.phoneLanguage();
        if (Nup.isNup(dump)) {   // as GameMeta: a .nup, an .nsp or an .nx
            Nup archive = Nup.peek(dump);
            return archive.nx == null ? archive.gameMeta().icon : NxGameMeta.read(archive, program, language).icon;
        }
        File control = Edition.controlDir(dump, program);
        Nacp.Control k = control == null ? null : Nacp.read(control, language);
        return k == null ? null : k.icon;
    }

    static void forget(Context c, Game g) {
        String start = g.titleId + "-" + hash(g.gameDir) + "-";
        File[] l = dir(c).listFiles((d, n) -> n.startsWith(start));
        if (l != null) for (File f : new ArrayList<>(List.of(l))) f.delete();
    }
}
