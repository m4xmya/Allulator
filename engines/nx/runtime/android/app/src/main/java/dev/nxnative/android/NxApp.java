package dev.nxnative.android;

import android.app.Activity;
import android.app.Application;

/** Runs first in every process of the app (the launcher, :game, :pack, :readiness, :selftest): a .nup picked in place opens there as any .nup (PickedNup); the shader layer's fallback folder is known (ShaderLibs.appFiles) */
public final class NxApp extends Application {
    /** The Application, for Tx (text from resources where no Context is at hand) */
    static Application app;

    @Override public void onCreate() {
        super.onCreate();
        init(this);
    }

    /** nx's start-up, for the app's Application (Allulator's AllulatorApp) in each process that runs nx code */
    public static void init(Application a) {
        app = a;
        Words.source = new Words.Source() {   // the pure classes' text (Words) reads the same resources as Tx
            @Override public String string(String key) {
                int id = a.getResources().getIdentifier(key, "string", a.getPackageName());
                return id == 0 ? null : a.getResources().getString(id);
            }
            @Override public String plural(String key, int count) {
                int id = a.getResources().getIdentifier(key, "plurals", a.getPackageName());
                return id == 0 ? null : a.getResources().getQuantityText(id, count).toString();
            }
        };
        PickedNup.install(a);
        // the tiles' icons and details, kept between runs by each file's identity, the phone's language and this build (MetaKeep): a start shows them at once
        GameMeta.keepDir = new java.io.File(NxDirs.cache(a), "game-meta");
        GameMeta.appVersion = BuildConfig.NX_COMMIT;
        ShaderLibs.appFiles = NxDirs.external(a, null);   // where the games' temporary folders are: the shader layer's fallback (ShaderLibs.layerWritable)
        Readiness.minSdk = BuildConfig.NX_MIN_SDK;
        UpdateCheck.android12 = BuildConfig.NX_MIN_SDK < 33;
    }

    /** The theme the user picked (Prefs.theme), for one of nx's own screens: each nx Activity calls this from attachBaseContext.
     *  Allulator holds other engines' screens too, so the app-wide night mode (UiModeManager.setApplicationNightMode) is not nx's to set. */
    static void applyTheme(Activity a) {
        int t = Prefs.theme(a);
        if (t != 1 && t != 2) return;   // 0 follows the system
        android.content.res.Configuration o = new android.content.res.Configuration();
        o.uiMode = t == 1 ? android.content.res.Configuration.UI_MODE_NIGHT_NO : android.content.res.Configuration.UI_MODE_NIGHT_YES;
        a.applyOverrideConfiguration(o);
    }
}
