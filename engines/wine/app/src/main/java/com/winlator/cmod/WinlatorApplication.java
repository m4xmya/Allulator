package com.winlator.cmod;

import android.app.Application;
import android.content.res.Configuration;
import android.os.LocaleList;
import com.winlator.cmod.ui.UiStrings;

public final class WinlatorApplication extends Application {
    private static LocaleList locales;
    @Override
    public void onCreate() {
        super.onCreate();
        init(this);
    }

    /** Winlator's start-up, for the app's Application (Allulator's AllulatorApp) in each process that runs Winlator code */
    public static void init(Application app) {
        com.winlator.cmod.core.GameProcess.use(app.getFilesDir());
        UiStrings.install(app);
        com.winlator.cmod.inputcontrols.ExternalController.initializeBlockedDevices(app);
        locales = app.getResources().getConfiguration().getLocales();
    }

    @Override
    public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        configurationChanged(configuration);
    }

    /** Forwarded from the app's Application.onConfigurationChanged */
    public static void configurationChanged(Configuration configuration) {
        if (locales != null && !configuration.getLocales().equals(locales)) {
            locales = configuration.getLocales();
            UiStrings.invalidate();
        }
    }
}
