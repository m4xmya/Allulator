package dev.nxnative.android;

import android.content.Context;
import android.graphics.drawable.Drawable;

import com.allulator.ui.Glyph;
import com.allulator.ui.PlatformLook;
import com.allulator.ui.SideButton;
import com.allulator.ui.SideKey;
import com.allulator.ui.SideReadings;
import com.allulator.ui.SideView;

import java.util.Arrays;
import java.util.List;

/**
 * What stands beside the picture (Game settings, Side bars): black, a pattern, or the picture at the right with the controls or the
 * readings beside it. How it looks is the same in all three engines and is in {@link SideView}; the readings are {@link Overlay}'s.
 */
final class AspectFrameView extends SideView {
    static final int MODE_BLACK = 0;
    static final int MODE_PATTERN = 1;
    static final int MODE_RIGHT_GUIDE = 2;
    static final int MODE_RIGHT_STATS = 3;
    static final int MODE_COUNT = 4;

    interface Actions {
        void openSettings();
        void togglePause();
        void toggleClean();
        void cycleMode();
        boolean isPaused();
        boolean isClean();
    }

    private static final SideButton CLEAN = new SideButton(Glyph.EYE_OFF, "Clean"), SHOW = new SideButton(Glyph.EYE, "Show");
    private static final String[] NAMES = {"R", "ZR", "L", "ZL", "A", "B", "X", "Y", "R3", "L3", "+", "\u2212"};
    private static final String[] LABELS = {"Shoulder", "Fire", "Shoulder", "Aim", "Confirm", "Back", "Action", "Action", "Look", "Move", "Menu", "Map"};

    // ELDEN RING has its own words, and pictures for them
    private static final String ELDEN_RING = "0400F5802371E000";
    private static final String[] ER_LABELS = {"Attack", "Heavy", "Guard", "Skill", "Dodge", "Jump", "Use", "Flask", "Lock", "Crouch", "Menu", "Map"};
    private static final int[] ER_PICTURES = {
        R.drawable.er_touch_attack, R.drawable.er_touch_heavy, R.drawable.er_touch_shield, R.drawable.er_touch_grace,
        R.drawable.er_touch_dodge, R.drawable.er_touch_jump, R.drawable.er_touch_hand, R.drawable.er_touch_potion,
        R.drawable.er_touch_target, R.drawable.er_touch_crouch, R.drawable.er_touch_menu, R.drawable.er_touch_map,
    };

    private Actions actions;

    AspectFrameView(Context c) {
        super(c, PlatformLook.SWITCH2);
        getArt().setHints(Arrays.asList("Menu, up here", "Back on the phone", "Swipe from the right"));
        setGame(null, null);
    }

    static int clampMode(int m) { return clamp(m); }
    static boolean isRightDocked(int m) { return beside(m); }

    void setActions(Actions a) { actions = a; }

    void setGame(String titleId, String name) {
        setGameTitle(name);
        boolean elden = ELDEN_RING.equalsIgnoreCase(titleId);
        SideKey[] keys = new SideKey[NAMES.length];
        for (int i = 0; i < keys.length; i++) {
            Drawable d = elden ? getContext().getDrawable(ER_PICTURES[i]) : null;
            if (d != null) { d = d.mutate(); d.setFilterBitmap(true); }
            keys[i] = new SideKey(NAMES[i], elden ? ER_LABELS[i] : LABELS[i], d);
        }
        getArt().setKeys(Arrays.asList(keys));
    }

    @Override protected List<SideButton> buttons() {
        return Arrays.asList(MENU, pause(actions != null && actions.isPaused()), actions != null && actions.isClean() ? SHOW : CLEAN, SIDE);
    }

    @Override protected void pressed(int button) {
        if (actions == null) return;
        switch (button) {
            case 0: actions.openSettings(); break;
            case 1: actions.togglePause(); break;
            case 2: actions.toggleClean(); break;
            default: actions.cycleMode();
        }
    }

    void updateStats(Overlay.Snapshot s) {
        if (s == null) return;
        SideReadings r = getArt().readings;
        r.fresh = s.fresh;
        r.fps = s.fps;
        r.shownFps = (s.fgState == 1 || s.fgState == 2) && s.dispFps > 0 ? s.dispFps : 0f;
        r.frameMs = s.frameMs;
        r.addedBy = s.fgName == null ? "" : s.fgName;
        r.gpuMs = s.gpuMs;
        r.cpuC = s.cpuTempC;
        r.gpuC = s.gpuTempC;
        r.memoryC = s.ddrTempC;
        r.bodyC = s.skinTempC;
        r.batteryC = s.batTemp;
        r.battery = s.batLevel;
        r.charging = s.charging;
        r.watts = s.batWatts;
        r.volts = s.batVolts;
        r.gameBytes = Math.max(0, s.rss);
        r.ramTotal = s.memTotal;
        r.ramFree = s.memAvail;
        r.ramLow = s.memLow;
        r.thermal = s.thermalStatus;
        r.headroom = s.headroom;
        r.coresNow = s.cpuCapGHz;
        r.coresMax = s.cpuMaxGHz;
        r.driver = s.driverName == null ? "" : s.driverName;
        getArt().advance();
        refreshState();
    }

    boolean isGuideButton(float x, float y) { return isButton(x, y); }
    boolean handleGuideTap(float x, float y) { return tap(x, y); }
}
