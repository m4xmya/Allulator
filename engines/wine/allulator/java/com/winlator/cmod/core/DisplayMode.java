package com.winlator.cmod.core;

import android.app.Activity;
import android.app.GameManager;
import android.app.GameState;
import android.content.Context;
import android.os.Build;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

/**
 * High-refresh LTPO display mode (e.g. OnePlus 15 120/165 Hz) and Android Game Mode helper.
 * Selects the highest refresh rate Display.Mode matching the display's native physical resolution
 * (preferredDisplayModeId + preferredRefreshRate) and notifies Android GameManager (API 33+)
 * of active uninterruptible gameplay so OEM schedulers unlock full performance legitimately
 * without package-name spoofing.
 */
public final class DisplayMode {
    private DisplayMode() {}

    /** Requests the highest refresh rate mode matching the current display's native resolution. */
    public static float requestMaxRefresh(Activity activity) {
        if (activity == null) return 0f;
        Window window = activity.getWindow();
        if (window == null) return 0f;
        Display display = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? activity.getDisplay()
                : activity.getWindowManager().getDefaultDisplay();
        if (display == null) return 0f;
        Display.Mode current = display.getMode();
        Display.Mode[] modes = display.getSupportedModes();
        if (current == null || modes == null || modes.length == 0) return 0f;
        int natW = current.getPhysicalWidth();
        int natH = current.getPhysicalHeight();
        Display.Mode best = current;
        for (Display.Mode m : modes) {
            if (m.getPhysicalWidth() == natW && m.getPhysicalHeight() == natH
                    && m.getRefreshRate() > best.getRefreshRate() + 0.1f) {
                best = m;
            }
        }
        WindowManager.LayoutParams lp = window.getAttributes();
        boolean changed = false;
        if (lp.preferredDisplayModeId != best.getModeId()) {
            lp.preferredDisplayModeId = best.getModeId();
            changed = true;
        }
        if (Math.abs(lp.preferredRefreshRate - best.getRefreshRate()) > 0.1f) {
            lp.preferredRefreshRate = best.getRefreshRate();
            changed = true;
        }
        if (changed) window.setAttributes(lp);
        return best.getRefreshRate();
    }

    /** Notifies Android GameManager (API 33+) of active gameplay vs paused/idle state. */
    public static void setGameState(Context context, boolean active, boolean loading) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        try {
            GameManager gm = context.getSystemService(GameManager.class);
            if (gm == null) return;
            int mode = active ? GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE : GameState.MODE_NONE;
            gm.setGameState(new GameState(loading, mode));
        } catch (Throwable ignored) {
            // Optional platform hint; never interrupt gameplay if unavailable
        }
    }
}
