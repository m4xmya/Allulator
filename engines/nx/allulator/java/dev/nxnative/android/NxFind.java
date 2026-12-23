package dev.nxnative.android;

import android.content.Context;
import android.util.Log;

import com.allulator.core.EngineId;
import com.allulator.core.Found;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Which Switch 2 games a picked file or folder holds, and in plain words why one cannot be played. Never throws. */
final class NxFind {
    static final String INCOMPLETE = "Some of this game's files are missing. Copy the whole game to the phone again.";
    private static final String KINDS = "Allulator reads unencrypted .nsp, .nup and .nx files, and unpacked game folders.";
    /** find is one of several engines looking at the same pick: it stops looking further after this long */
    private static final long LIMIT_MS = 1500;
    private static final int MAX_GAMES = 60, MAX_FOLDERS = 200;

    private NxFind() {}

    static List<Found> find(Context c, File picked) {
        List<Found> out = new ArrayList<>();
        try {
            if (picked.isFile()) {
                File game = inDump(picked);
                Found f = game != null ? look(c, game, true, 0) : isPackage(picked) ? look(c, picked, true, 0) : otherKind(picked);
                if (f != null) out.add(f);
            } else if (picked.isDirectory()) folder(c, picked, out);
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w("nxnative", "find in " + picked, e);
        }
        return out;
    }

    private static void folder(Context c, File picked, List<Found> out) {
        File game = inDump(picked);
        if (game == null && Pack.npdmOf(picked) != null) game = picked;
        if (game != null) {
            Found f = look(c, game, true, 0);
            if (f != null) out.add(f);
            return;
        }
        long end = System.currentTimeMillis() + LIMIT_MS;
        List<File> games = new ArrayList<>(PackFind.gamesIn(picked));
        int own = games.size();
        File[] l = picked.listFiles(File::isDirectory);
        if (l != null && l.length <= MAX_FOLDERS) {   // a folder for each game, with its file inside
            Arrays.sort(l);
            for (File d : l) {
                if (System.currentTimeMillis() > end) break;
                if (d.getName().startsWith(".") || games.contains(d) || d.getName().equals("Android")) continue;
                games.addAll(PackFind.gamesIn(d));
            }
        }
        boolean one = games.size() == 1;
        for (int i = 0; i < games.size() && out.size() < MAX_GAMES; i++) {
            if (i > 0 && System.currentTimeMillis() > end + LIMIT_MS) break;
            Found f = look(c, games.get(i), one, i < own ? 0 : 1);
            if (f != null) out.add(f);
        }
    }

    /** The game folder a file or folder deep inside one belongs to, null when it is in none */
    private static File inDump(File f) {
        if (f.isFile() && isPackage(f)) return null;
        File up = f;
        for (int i = 0; i < 5 && up != null && up.getParentFile() != null; i++, up = up.getParentFile()) {
            if (up.isDirectory() && !new File(up, "pack.tsv").isFile() && looksLikeDump(up) && Pack.isDump(up)) return up;
        }
        return null;
    }

    private static boolean looksLikeDump(File d) { return new File(d, "base").isDirectory() || new File(d, "updates").isDirectory(); }

    private static boolean isPackage(File f) { return Nup.isNup(f) || Nup.wrongCase(f); }

    /** @param all check the build too: slower, for a single game */
    private static Found look(Context c, File f, boolean all, int rank) {
        String path = f.getPath(), name = fileTitle(f);
        if (Nup.wrongCase(f)) return bad(path, name, "Rename the file so that its name ends in " + f.getName().substring(f.getName().lastIndexOf('.')).toLowerCase(Locale.ROOT) + " in small letters, then add it again.");
        String id;
        try {
            id = Pack.playableIdOf(f);
        } catch (Nsp.Refused e) {
            Log.i("nxnative", "find: " + e.getMessage());
            return bad(path, name, plain(e.plain));
        } catch (IOException | RuntimeException e) {
            Log.i("nxnative", "find: " + e.getMessage());
            return bad(path, name, Nup.isNup(f) ? "This file is damaged, or its copy did not finish. Copy it to the phone again." : INCOMPLETE);
        }
        Profile p = Profile.of(id);
        String title = p != null ? p.name : ownTitle(f, name);
        if (p == null) {
            if (!Profile.otherPrograms(id).isEmpty()) return bad(path, title, "Only the first Switch's version of this game is in it. Allulator runs its Switch 2 Edition, and those files are missing.");
            return bad(path, title, id.startsWith("01") ? "This is a game for the first Switch. Allulator cannot run it." : "Allulator cannot run this game yet.");
        }
        if (NxLibrary.at(c, f) != null) return new Found(EngineId.SWITCH2, path, title, "Already in your library", rank, null);
        if (!Pack.isDump(f)) return Folders.find(c, null, f, id) != null ? new Found(EngineId.SWITCH2, path, title, "", rank, null) : bad(path, title, INCOMPLETE);
        if (!all) return new Found(EngineId.SWITCH2, path, title, "", rank, null);
        DumpLayout.Found d = DumpLayout.find(f);
        if (d.error != null && !d.otherBuild) {
            Log.i("nxnative", "find: " + d.error);
            if (id.equals(d.titleId) || Folders.find(c, null, f, id) == null) return bad(path, title, INCOMPLETE);
        }
        if (d.otherBuild) return new Found(EngineId.SWITCH2, path, title, "Untested version. Allulator knows " + p.supportedShort(), rank, null);
        String v = d.build >= 0 ? p.display(d.build) : null;
        return new Found(EngineId.SWITCH2, path, title, v != null ? "Version " + v : d.version == 0 ? "The base game" : "", rank, null);
    }

    private static Found bad(String path, String title, String why) { return new Found(EngineId.SWITCH2, path, title, "", 9, why); }

    private static String plain(String refused) {
        switch (refused) {
            case Nsp.ENCRYPTED: return "This file is encrypted, so it cannot be read. " + KINDS;
            case Nsp.CUT_OFF: return "This file is damaged, or its copy did not finish. Copy it to the phone again.";
            case Nsp.DLC_ONLY: return "This file holds only extra content, not the game. Add the game itself. Extra content in the same folder is found by itself.";
            case Nsp.PATCH: return "This file is only an update, not the whole game. Add a file that has the game and its update together.";
            case Nsp.NOT_NSP: return "This is not a game file, or its copy did not finish. Copy it to the phone again.";
            default: return "This file cannot be read. " + KINDS;
        }
    }

    /** Cartridge images and compressed packages: known by their first bytes, not only by name */
    private static Found otherKind(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        if (!n.endsWith(".xci") && !n.endsWith(".xcz") && !n.endsWith(".nsz")) return null;
        boolean card = !n.endsWith(".nsz");
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[4];
            r.seek(card ? 0x100 : 0);
            r.readFully(b);
            if (!Arrays.equals(b, (card ? "HEAD" : "PFS0").getBytes(java.nio.charset.StandardCharsets.US_ASCII))) return null;
        } catch (IOException e) {
            return null;
        }
        return bad(f.getPath(), fileTitle(f), (card ? "Cartridge images cannot be read. " : "Compressed game files cannot be read. ") + KINDS);
    }

    /** The name in the game's own data, else the file's */
    private static String ownTitle(File f, String name) {
        try {
            String t;
            if (Nup.isNup(f)) {
                Nup n = Nup.peek(f);
                t = n.nx == null ? n.gameMeta().title : NxGameMeta.read(n, 0, Nacp.phoneLanguage()).title;
            } else {
                File control = DumpLayout.controlDir(f);
                Nacp.Control k = control == null ? null : Nacp.read(control, Nacp.phoneLanguage());
                t = k == null ? null : k.title;
            }
            return t == null || t.isEmpty() ? name : t;
        } catch (IOException | RuntimeException e) {
            return name;
        }
    }

    /** "Some Game" for "Some_Game [0400F5802371E000][v65536].nsp" */
    static String fileTitle(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        if (f.isFile() && dot > 0) n = n.substring(0, dot);
        String t = n.replaceAll("\\[[^\\]]*\\]", " ").replaceAll("\\((?i:v?[0-9.]+|nsp|nup|update|base)\\)", " ").replace('_', ' ').replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? n : t;
    }
}
