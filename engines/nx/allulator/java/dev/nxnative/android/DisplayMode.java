package dev.nxnative.android;

import android.app.Activity;
import android.app.GameManager;
import android.app.GameState;
import android.content.Context;
import android.os.Build;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;
import com.allulator.core.SharedDefaults;

/** The game screen's refresh rate (up to 165 Hz on some phones) and the state Android's Game Mode is told (API 33+) */
final class DisplayMode {
    private DisplayMode() {}

    /** Asks for the highest refresh rate at the display's present resolution, unless the person turned it off in Allulator's settings */
    static void requestMaxRefresh(Activity a) {
        if (!SharedDefaults.maxRefresh(a)) return;
        Window w = a.getWindow();
        Display d = a.getDisplay();
        if (w == null || d == null) return;
        Display.Mode cur = d.getMode(), best = cur;
        for (Display.Mode m : d.getSupportedModes())
            if (m.getPhysicalWidth() == cur.getPhysicalWidth() && m.getPhysicalHeight() == cur.getPhysicalHeight() && m.getRefreshRate() > best.getRefreshRate() + 0.1f) best = m;
        WindowManager.LayoutParams lp = w.getAttributes();
        if (lp.preferredDisplayModeId == best.getModeId() && Math.abs(lp.preferredRefreshRate - best.getRefreshRate()) <= 0.1f) return;
        lp.preferredDisplayModeId = best.getModeId();
        lp.preferredRefreshRate = best.getRefreshRate();
        w.setAttributes(lp);
    }

    /** active: the game runs on the screen and should not be interrupted; false when it is paused or in the background */
    static void setGameState(Context c, boolean active) {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            GameManager gm = c.getSystemService(GameManager.class);
            if (gm != null) gm.setGameState(new GameState(false, active ? GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE : GameState.MODE_NONE));
        } catch (RuntimeException ignored) {
            // only a hint to the system: the game goes on without it
        }
    }
}
