package dev.nxnative.android;

import android.content.Context;
import java.io.File;

/**
 * Allulator (P14): nx's folders. The app holds three engines, so nx keeps to an "nx" folder inside each of the app's own folders, where its standalone app
 * used those folders themselves. Every getFilesDir / getCacheDir / getNoBackupFilesDir / getExternalFilesDir of nx goes through here (engines/PATCHES.md).
 */
final class NxDirs {
    private NxDirs() {}

    static final String SUB = "nx";

    /** The start of every nx SharedPreferences file's name: "nx_launcher", "nx_games", … (the app's prefs folder is shared by three engines) */
    static final String PREFS = "nx_";

    /** getFilesDir()/nx */
    static File files(Context c) { return sub(c.getFilesDir()); }

    /** getCacheDir()/nx */
    static File cache(Context c) { return sub(c.getCacheDir()); }

    /** getNoBackupFilesDir()/nx */
    static File noBackup(Context c) { return sub(c.getNoBackupFilesDir()); }

    /** getExternalFilesDir(null)/nx, or its type subfolder, made if missing as Android makes it; null when shared storage is not there (as Android's) */
    static File external(Context c, String type) {
        File r = c.getExternalFilesDir(null);
        if (r == null) return null;
        File d = new File(r, SUB);
        if (type != null) d = new File(d, type);
        d.mkdirs();
        return d.isDirectory() ? d : null;
    }

    private static File sub(File root) {
        File d = new File(root, SUB);
        d.mkdirs();
        return d;
    }
}
