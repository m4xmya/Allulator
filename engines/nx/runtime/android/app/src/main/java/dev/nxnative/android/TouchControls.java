package dev.nxnative.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Arrays;

/**
 * The on-screen controls over the game's SurfaceView: a virtual Pro Controller drawn by the launcher and driven by the host. The view lays the controls out in dp around
 * the letterboxed 16:9 picture, hands the layout to the host (nxhost_touch_controls_set) and passes every touch on (nxhost_input_touch); the host decides what each touch
 * drives, a control (its buttons and sticks go to the game as the handheld controller, dm_input_set) or the game's touchscreen, so a touch on a control never reaches the
 * touchscreen. The view reads back what each control holds to draw it and to give a haptic tick on each press.
 * The small button at the top centre (faint, its touch area larger than its drawing) shows or hides the controls; holding it opens the in-game panel. Settings ›
 * Show / hide button (and the panel's controls rows) turns it off: the controls then always show (in Auto, while no gamepad is connected). They hide by themselves
 * while a gamepad is connected and come back when the last one goes.
 * The "On-screen controls" setting (Settings, the in-game panel; for every game): Auto (the default) draws nothing while a gamepad is connected, not even the show /
 * hide button or the panel's handle (Back or the gamepad's Home button opens the panel), and everything comes back when the last one goes; On keeps them with a gamepad
 * too; Off never draws them, and every touch is the game's touchscreen.
 * The "Touch input" setting (Game settings and the in-game panel; only for a game whose profile reads a mouse, game.tsv touch_mouse): Virtual gamepad keeps the above;
 * Mouse draws nothing, whatever On-screen controls says, and every touch in the picture drives the host's emulated mouse (Native.touchMouse); Off draws nothing and every touch
 * is the game's touchscreen. DM_TOUCH_MOUSE=1 in the game's environment forces Mouse (forceMouse).
 * The Mouse settings (the same games; Game settings and the in-game panel, shown there only while Touch input is Mouse): Mouse position (Snap to touch / Keep last position),
 * Drag and drop action (Double tap then drag / Tap and hold) and Drag and drop window (100..500 ms by 50, 150 by default), each the game's own, sent to the host's mouse at
 * start and on each change (Native.touchMouseConfig).
 */
final class TouchControls extends View {
    // DM_BTN_* (dm/host/dm_input.h, nn::hid::NpadButton order)
    private static final long A = 1, B = 1 << 1, X = 1 << 2, Y = 1 << 3, LS = 1 << 4, RS = 1 << 5, L = 1 << 6, R = 1 << 7, ZL = 1 << 8, ZR = 1 << 9,
            PLUS = 1 << 10, MINUS = 1 << 11, LEFT = 1 << 12, UP = 1 << 13, RIGHT = 1 << 14, DOWN = 1 << 15;
    private static final int BUTTON = 0, STICK = 1, DPAD = 2, MAX = 24;   // input_map.h NXT_*, NXT_MAX
    private static final int SHAPE_ROUND = 0, SHAPE_SHOULDER = 1;

    interface MobilePad {
        int layout(float[] controls, int width, int height, float gain);
        void event(int action, int id, float x, float y);
        void state(long[] pressed, float[] sticks);
        String badge(long button);
        boolean passThrough(float x, float y);
    }
    private final MobilePad pad;
    private final boolean input;   // the host takes touches (nxhost_input_touch)
    private SharedPreferences prefs() { return Prefs.open(getContext(), "touch_controls"); }   // read again when the other process wrote it (Prefs.open)
    private boolean available;     // the host takes a layout (nxhost_touch_controls_set): the controls can be drawn
    private boolean shown = true, gamepad;
    private boolean button;   // the show / hide button is there (toggleButton): without it the controls are never hidden by it
    private boolean clean;         // the clean picture: nothing drawn, every touch is the game's
    private int mode = MODE_AUTO;   // the "On-screen controls" setting (setMode)
    private int touchInput = INPUT_PAD;   // the "Touch input" setting (setTouchInput): Mouse and Off draw no controls whatever mode says
    private boolean forcedMouse;   // DM_TOUCH_MOUSE=1 in the game's environment: Mouse whatever the setting says
    private float opacity, scale;
    private boolean haptics;
    private boolean mobile;
    private int sensitivity;
    private MobileArtwork artwork;
    // Private actions shared with input_map.h. Hit testing stays with the native controls.
    private static final int LOOK_DOWN = 100, LOOK_IDLE = 101, LOOK_CONFIG = 102;
    private final Runnable stopLook = () -> {
        idleLook();
        poll();
    };
    private final boolean elden;   // Allulator: the phone-game buttons with Elden Ring's pictures and places (MobileArtwork, mobileLayout) are for that game alone (and the PS4 pad, as before)
    private final String game;   // the running game (Prefs.gameOf; null in the self-test): its own look (opacity, size, the tick, the log, the show / hide button), else the main screen's

    // The layout in pixels, as the host has it
    private int n;
    private final int[] kind = new int[MAX], stick = new int[MAX], shape = new int[MAX];
    private final long[] buttons = new long[MAX];
    private final float[] cx = new float[MAX], cy = new float[MAX], r = new float[MAX];
    private final String[] label = new String[MAX];
    private final boolean[] hid = new boolean[MAX];   // the control is hidden by the player (TouchHidden): drawn dimmed in the editor, left out of the layout otherwise
    private java.util.Set<String> hidden = new java.util.LinkedHashSet<>();   // the keys of the hidden controls on this screen shape (controlKey)
    private float tx, ty, tr;      // the show / hide button
    private float picX, picY, picW = 1, picH = 1;   // the game's picture in the view, normalized

    // The user's layout, one per screen shape (prof: the view's size in steps of 40 units, so a foldable's two screens keep one each): each group (the left stick with L3,
    // the D-pad, the face buttons, the right stick with R3, the left and the right shoulders with − / +) moved by (gdx, gdy) units and scaled by gsc around its centre,
    // and where the picture sits in the free space (placeX, placeY: 0 left / top, 0.5 centred, 1 right / bottom; nxhost_picture_place)
    private static final int GROUPS = 14; // Mobile has one group per control, Classic uses the first six.
    private static final String[] GROUP_NAME = {"left stick", "D-pad", "A B X Y", "right stick", "ZL L −", "ZR R +"};
    private String prof;
    private final float[] gdx = new float[GROUPS], gdy = new float[GROUPS], gsc = new float[GROUPS];
    private float placeX = 0.5f, placeY = 0.5f;
    private int aspectFrame = AspectFrameView.MODE_BLACK;
    interface PictureRectListener { void onPictureRect(float x, float y, float w, float h); }
    interface GuideTapHandler { boolean isTarget(float x, float y); boolean onTap(float x, float y); }
    private PictureRectListener picRectListener;
    private GuideTapHandler guideHandler;
    private int guideId = -1;
    void setPictureRectListener(PictureRectListener l) {
        picRectListener = l;
        if (l != null && getWidth() > 0 && getHeight() > 0) l.onPictureRect(picX * getWidth(), picY * getHeight(), picW * getWidth(), picH * getHeight());
    }
    void setGuideTapHandler(GuideTapHandler h) { guideHandler = h; }
    void setAspectFrame(int mode) {
        int m = AspectFrameView.clampMode(mode);
        boolean changed = aspectFrame != m;
        aspectFrame = m;
        if (getWidth() > 0 && getHeight() > 0) {
            layout(getWidth(), getHeight());
            if (changed) invalidate();
        } else if (input) {
            Native.picturePlace(effectivePlaceX(), placeY);
        }
    }
    private float effectivePlaceX() { return AspectFrameView.isRightDocked(aspectFrame) ? 1.0f : placeX; }
    private boolean hitsControl(float x, float y) {
        if (!active() || clean) return false;
        for (int i = 0; i < n; i++) {
            if (hid[i]) continue;
            float dx = x - cx[i], dy = y - cy[i], rad = r[i] * 1.12f;
            if (dx * dx + dy * dy <= rad * rad) return true;
        }
        return false;
    }
    private boolean stretch;   // the replay stretches the picture over the whole view (DM_VK_STRETCH)
    private int pictureSize = PictureFit.SIZE_MAX;   // the picture's share of its fitted or stretched size (DM_VK_PICTURE_SIZE), %
    /** Stretch to screen and the picture size (GameActivity: from the game's environment at start, and the in-game panel's Picture rows while it runs, which send the
     *  host the same values): touches map to the rectangle the present draws (PictureFit.rect) */
    private float aspect = 16f / 9f;   // the picture's shape when fitted (DM_VK_PICTURE_ASPECT: 4:3 with Game settings › Aspect ratio 4:3)
    void setAspect(float a) { if (a > 0 && a != aspect) { aspect = a; layout(getWidth(), getHeight()); invalidate(); } }
    void setPicture(boolean on, int sizePct) {
        int sz = PictureFit.size(sizePct);
        if (stretch == on && pictureSize == sz) return;
        stretch = on; pictureSize = sz;
        layout(getWidth(), getHeight()); invalidate();
    }
    private final RectF[] gbox = new RectF[GROUPS];
    // The layout editor (startEditLayout): touches move the controls and the picture instead of going to the host
    private boolean editing;
    private int dragG = -1, dragId = -1, pinchId = -1;   // dragG: a group, GROUPS for the picture, ONE + i for a control
    private float lastX, lastY, pinchD0, pinchS0, downX, downY;
    private boolean moved;         // the touch moved past the tap slop: it drags the group, no tap
    final RectF[] tool = new RectF[9];   // the editor's buttons: Top, Centre, Bottom, Reset, Done, then OWN_TOOL
    private static final String[] TOOL = {"Top", "Centre", "Bottom", "Reset", "Done"};
    // Allulator: every control is moved and sized by itself, in the controller layout too, whose groups moved as one ("Groups" still does that). What is held (dragG) or chosen
    // (sel) is a group, GROUPS for the picture, or ONE + i for control i of the controller layout. own: the controls changed by themselves, "dx dy size alone" by their key:
    // with alone set, (dx, dy) units from where the automatic layout puts the control, and its group no longer takes it along
    private static final int ONE = 100, SMALLER = 5, BIGGER = 6, HIDE = 7, TOGETHER = 8;
    private static final String[] OWN_TOOL = {"Smaller", "Bigger", "Hide", "Groups"};
    private final java.util.Map<String, float[]> own = new java.util.TreeMap<>();
    private final float[] autoX = new float[MAX], autoY = new float[MAX], pushX = new float[GROUPS], pushY = new float[GROUPS];
    private int sel = -1, toolI = -1;   // toolI: the editor's button under the first touch; it answers at the release, so a control below it can still be dragged away
    private boolean together;

    private final long[] pressed = new long[MAX], prev = new long[MAX];
    private final float[] sticks = new float[4];
    private int toggleId = -1;
    private boolean toggleLong;
    private final Runnable longPress = () -> { toggleLong = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); settings(); };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private void idleLook() {
        if (pad != null) pad.event(LOOK_IDLE, 0, 0, 0);
        else Native.touch(LOOK_IDLE, 0, 0, 0);
    }

    void cancelMobile() {
        removeCallbacks(stopLook);
        if (pad != null) {
            pad.event(MotionEvent.ACTION_CANCEL, 0, 0, 0);
            poll();
        }
    }

    TouchControls(Context c, boolean input) { this(c, input, null); }

    TouchControls(Context c, boolean input, MobilePad pad) {
        super(c);
        this.input = input;
        this.pad = pad;
        game = pad != null ? null : Prefs.gameOf(c);
        elden = pad != null || EldenResolution.supports(game);
        mobile = pad != null || mobile(c, game);
        readStyle();
        sensitivity = Math.max(25, Math.min(250, prefs().getInt("look_speed", 100)));
        haptics = haptics(c, game);
        shown = prefs().getBoolean("shown", true);
        line.setStyle(Paint.Style.STROKE);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
        setHapticFeedbackEnabled(true);
    }


    /** A gamepad connected (the controls hide) or the last one gone (they come back, unless the user hid them) */
    void setGamepad(boolean connected) {
        if (gamepad == connected) return;
        gamepad = connected;
        Native.note("on-screen controls " + (active() ? "shown" : "hidden") + (connected ? ": a gamepad is connected" : ": no gamepad"));
        tell();
        apply();
    }

    /** The clean picture: draw no controls and give every touch to the game. The view stays present so its touch path still runs; the user's
     *  shown / mode / gamepad state is untouched, so showing everything returns to it. */
    void setClean(boolean hidden) {
        if (clean == hidden) return;
        clean = hidden;
        apply();
        invalidate();
    }

    /** The On-screen controls mode in effect: Off while Touch input is Mouse or Off */
    private int shownMode() { return touchInput == INPUT_PAD ? mode : MODE_OFF; }

    boolean normalVisible() { int m = shownMode(); return m == MODE_ON || m == MODE_AUTO && !gamepad; }

    private boolean active() { return visible() && (shown || !button) && !clean && (shownMode() == MODE_ON || !gamepad); }

    static final int MODE_AUTO = 0, MODE_ON = 1, MODE_OFF = 2;
    static final String[] MODE_NAMES = {"Auto", "On", "Off"};
    /** The "On-screen controls" setting, kept for every game: Auto (hidden while a gamepad is connected), On or Off */
    static int mode(Context c) { int m = Prefs.open(c, "touch_controls").getInt("mode", MODE_AUTO); return m >= 0 && m < MODE_NAMES.length ? m : MODE_AUTO; }
    static void mode(Context c, int m) { Prefs.open(c, "touch_controls").edit().putInt("mode", m).commit(); }
    /** A game's own mode if it has one, else the main screen's (key mode@<title ID>, same file) */
    static int mode(Context c, String titleId) {
        int m = Prefs.open(c, "touch_controls").getInt(Prefs.gameKey("mode", titleId), mode(c));
        return m >= 0 && m < MODE_NAMES.length ? m : mode(c);
    }
    static boolean ownMode(Context c, String titleId) { return Prefs.open(c, "touch_controls").contains(Prefs.gameKey("mode", titleId)); }
    /** null: back to the default */
    static void mode(Context c, String titleId, Integer m) {
        android.content.SharedPreferences.Editor e = Prefs.open(c, "touch_controls").edit();
        if (m == null) e.remove(Prefs.gameKey("mode", titleId)); else e.putInt(Prefs.gameKey("mode", titleId), m);
        e.commit();
    }
    static final int INPUT_PAD = 0, INPUT_MOUSE = 1, INPUT_OFF = 2;
    static final String[] INPUT_NAMES = {"Virtual gamepad", "Mouse", "Off"};   // the log's names (the UI's are arr_touch_input)
    /** The game's profile reads a mouse (game.tsv touch_mouse): the Touch input setting is offered, else it is always Virtual gamepad */
    static boolean touchMouseGame(String titleId) { Profile p = titleId == null ? null : Profile.of(titleId); return p != null && p.touchMouse; }
    /** The "Touch input" default (key input, same file): Virtual gamepad unless changed */
    static int touchInput(Context c) { int m = Prefs.open(c, "touch_controls").getInt("input", INPUT_PAD); return m >= 0 && m < INPUT_NAMES.length ? m : INPUT_PAD; }
    /** A game's own Touch input if it has one, else the default (key input@<title ID>); Virtual gamepad for a game that does not offer it */
    static int touchInput(Context c, String titleId) {
        if (!touchMouseGame(titleId)) return INPUT_PAD;
        int m = Prefs.open(c, "touch_controls").getInt(Prefs.gameKey("input", titleId), touchInput(c));
        return m >= 0 && m < INPUT_NAMES.length ? m : touchInput(c);
    }
    static boolean ownTouchInput(Context c, String titleId) { return Prefs.open(c, "touch_controls").contains(Prefs.gameKey("input", titleId)); }
    /** null: back to the default */
    static void touchInput(Context c, String titleId, Integer m) {
        android.content.SharedPreferences.Editor e = Prefs.open(c, "touch_controls").edit();
        if (m == null) e.remove(Prefs.gameKey("input", titleId)); else e.putInt(Prefs.gameKey("input", titleId), m);
        e.commit();
    }
    // ---- The Mouse settings: the game's own values only ("mouse_pos@<title ID>" 0 snap / 1 keep, "mouse_drag@…" 0 double tap / 1 hold, "mouse_window@…" ms), no default
    // of their own in Settings ----
    static final String MOUSE_POS = "mouse_pos", MOUSE_DRAG = "mouse_drag", MOUSE_WINDOW = "mouse_window";
    static final int MOUSE_WINDOW_DEFAULT = 150, MOUSE_WINDOW_MIN = 100, MOUSE_WINDOW_MAX = 500, MOUSE_WINDOW_STEP = 50;
    /** 100..500 by 50 */
    static int mouseWindowClamp(int ms) { ms = Math.max(MOUSE_WINDOW_MIN, Math.min(MOUSE_WINDOW_MAX, ms)); return (ms + MOUSE_WINDOW_STEP / 2) / MOUSE_WINDOW_STEP * MOUSE_WINDOW_STEP; }
    /** One Mouse setting of the game: MOUSE_POS / MOUSE_DRAG 0 or 1 (0 by default), MOUSE_WINDOW in ms (150 by default) */
    static int mouseSetting(Context c, String titleId, String key) {
        boolean w = key.equals(MOUSE_WINDOW);
        int v = titleId == null ? (w ? MOUSE_WINDOW_DEFAULT : 0) : Prefs.open(c, "touch_controls").getInt(Prefs.gameKey(key, titleId), w ? MOUSE_WINDOW_DEFAULT : 0);
        return w ? mouseWindowClamp(v) : v == 1 ? 1 : 0;
    }
    static boolean ownMouseSetting(Context c, String titleId, String key) { return Prefs.open(c, "touch_controls").contains(Prefs.gameKey(key, titleId)); }
    /** null: back to the default */
    static void mouseSetting(Context c, String titleId, String key, Integer v) {
        android.content.SharedPreferences.Editor e = Prefs.open(c, "touch_controls").edit();
        if (v == null) e.remove(Prefs.gameKey(key, titleId)); else e.putInt(Prefs.gameKey(key, titleId), v);
        e.commit();
    }
    /** The running game's Mouse settings to the host's mouse (GameActivity at start, the in-game panel on each change) */
    void sendMouseSettings() {
        Context c = getContext();
        int pos = mouseSetting(c, game, MOUSE_POS), drag = mouseSetting(c, game, MOUSE_DRAG), win = mouseSetting(c, game, MOUSE_WINDOW);
        if (input) Native.touchMouseConfig(pos == 1, drag == 1, win);
        Native.note("touch mouse settings: keep=" + (pos == 1) + " hold=" + (drag == 1) + " window=" + win + "ms");   // the host logs them in words
    }

    /** Settings › Show / hide button: the small button at the top centre that shows or hides the controls (off by default), the default of every game */
    static boolean toggleButton(Context c) { return Prefs.open(c, "touch_controls").getBoolean("button", false); }
    // Allulator: until the player chooses, the kind fits the game. Upstream's default is the phone-game kind in every game, which was made for Elden Ring: its swipe also
    // takes every touch beside the buttons, so a game with a touchscreen got none, and there is no right stick
    static final int KIND_AUTO = 0, KIND_PAD = 1, KIND_PHONE = 2;
    static int kind(Context c) { return !file(c).contains("mobile") ? KIND_AUTO : file(c).getBoolean("mobile", true) ? KIND_PHONE : KIND_PAD; }
    static void kind(Context c, int kind) {
        if (kind == KIND_AUTO) file(c).edit().remove("mobile").commit(); else mobile(c, kind == KIND_PHONE);
    }
    static boolean mobile(Context c, String titleId) { int k = kind(c); return k == KIND_AUTO ? EldenResolution.supports(titleId) : k == KIND_PHONE; }
    static boolean mobile(Context c) { return mobile(c, (String) null); }
    static void mobile(Context c, boolean on) { Prefs.open(c, "touch_controls").edit().putBoolean("mobile", on).commit(); }
    // The two layouts (like a phone game, like a controller) keep their opacity and size apart
    private static String styleKey(boolean mobile, String name) { return mobile ? "mobile_" + name : name; }
    private static float opacity(Context c, String titleId, boolean mobile) { return OwnSetting.real(store(c), styleKey(mobile, "opacity"), titleId, mobile ? .9f : .6f); }
    private static float scale(Context c, String titleId, boolean mobile) { return OwnSetting.real(store(c), styleKey(mobile, "scale"), titleId, 1f); }
    private void readStyle() {
        opacity = opacity(getContext(), game, mobile);
        scale = scale(getContext(), game, mobile);
    }
    static void toggleButton(Context c, boolean on) { Prefs.open(c, "touch_controls").edit().putBoolean("button", on).commit(); }

    // ---- The controls' look: the main screen's defaults (Settings › On-screen controls look, and the Show / hide button row), then each game's own values (its Game
    // settings › On-screen controls look, the in-game panel's Controls rows), "<key>@<title ID>" in this file. titleId null: the defaults ----
    static final String[] LOOK_KEYS = {"opacity", "scale", "mobile_opacity", "mobile_scale", "haptics", "log", "button"};
    private static String lookKey(String key, String titleId) { return OwnSetting.key(key, titleId); }
    private static SharedPreferences file(Context c) { return Prefs.open(c, "touch_controls"); }
    private static OwnSetting.Store store(Context c) { return Prefs.store(file(c)); }
    /** Opacity 0.1..1 (default 0.6, 0.9 for the phone-game layout) */
    static float opacity(Context c, String titleId) { return opacity(c, titleId, mobile(c, titleId)); }
    /** Size 0.6..1.5 (default 1) */
    static float scale(Context c, String titleId) { return scale(c, titleId, mobile(c, titleId)); }
    /** A short vibration on each press (on by default) */
    static boolean haptics(Context c, String titleId) { return OwnSetting.bool(store(c), "haptics", titleId, true); }
    static boolean toggleButton(Context c, String titleId) { return OwnSetting.bool(store(c), "button", titleId, false); }
    /** Writes one look value: the default (titleId null) or the game's own */
    static void look(Context c, String titleId, float opacity, float scale, boolean haptics) { look(c, titleId, mobile(c, titleId), opacity, scale, haptics); }
    private static void look(Context c, String titleId, boolean mobile, float opacity, float scale, boolean haptics) {
        file(c).edit().putFloat(lookKey(styleKey(mobile, "opacity"), titleId), opacity).putFloat(lookKey(styleKey(mobile, "scale"), titleId), scale).putBoolean(lookKey("haptics", titleId), haptics).commit();
    }
    static void lookBool(Context c, String titleId, String key, boolean on) { file(c).edit().putBoolean(lookKey(key, titleId), on).commit(); }
    static boolean ownLook(Context c, String titleId) { return OwnSetting.own(store(c), LOOK_KEYS, titleId); }
    /** The game follows the main screen's look again */
    static void lookDefault(Context c, String titleId) { Prefs.remove(file(c), OwnSetting.ownKeys(LOOK_KEYS, titleId)); }
    /** Reset to defaults (Prefs.resetGame): the game's own On-screen controls, Touch input and Mouse settings go with its look; the layouts are not a game's */
    static void gameDefault(Context c, String titleId) {
        lookDefault(c, titleId);
        Prefs.remove(file(c), OwnSetting.ownKeys(new String[] {"mode", "input", MOUSE_POS, MOUSE_DRAG, MOUSE_WINDOW}, titleId));
    }

    /** The in-game panel's switch: kept (the running game's own value), and applied at once */
    void setToggleButton(boolean on) {
        lookBool(getContext(), game, "button", on);
        button = on;
        Native.note("on-screen controls: show / hide button " + (on ? "on" : "off"));
        apply();
    }

    /** Whether anything is drawn, the show / hide button included; onSwitch gets each change (GameActivity: the panel's handle) */
    private boolean visible() { int m = shownMode(); return available && (m == MODE_ON || m == MODE_AUTO && !gamepad); }
    java.util.function.Consumer<Boolean> onSwitch;
    private boolean told = true;
    private void tell() { boolean v = normalVisible(); if (v != told) { told = v; if (onSwitch != null) onSwitch.accept(v); } }

    void setMode(int m) {
        mode = m;
        Native.note("on-screen controls: " + MODE_NAMES[m] + " (" + (active() ? "shown" : "hidden") + ")");
        tell();
        apply();
    }

    /** Touch input (GameActivity at start, for a game that offers it; the in-game panel while it runs): the host learns Mouse or not at once, the controls follow */
    void setTouchInput(int t) {
        touchInput = forcedMouse ? INPUT_MOUSE : t;
        if (input) Native.touchMouse(touchInput == INPUT_MOUSE);
        Native.note("touch input: " + INPUT_NAMES[touchInput] + (forcedMouse ? " (DM_TOUCH_MOUSE=1)" : "") + " (on-screen controls " + (active() ? "shown" : "hidden") + ")");
        tell();
        apply();
    }
    /** DM_TOUCH_MOUSE=1 in the game's environment: the host's mouse is on whatever the setting says, so the controls are not drawn either */
    void forceMouse() { forcedMouse = true; setTouchInput(INPUT_MOUSE); }

    private void apply() {
        if (!active() || editing) removeCallbacks(stopLook);
        if (input) Native.touchControlsEnable(active() && !editing);   // off: every touch in the picture is the game's touchscreen
        Arrays.fill(pressed, 0); Arrays.fill(prev, 0); Arrays.fill(sticks, 0);
        invalidate();
    }

    private void toggle() {
        shown = !shown;
        prefs().edit().putBoolean("shown", shown).commit();
        Native.note("on-screen controls " + (active() ? "shown" : "hidden") + " by the user");
        apply();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        layout(w, h);
    }

    // ---- Layout: in units of 1/135 inch, scaled by the user's size, anchored to the screen's sides and its bottom, so the controls sit in the letterbox bars as far as they fit ----
    private int add(int k, long b, int s, int sh, float x, float y, float rad, String lb) {
        if (n >= MAX) return -1;
        kind[n] = k; buttons[n] = b; stick[n] = s; shape[n] = sh; cx[n] = x; cy[n] = y; r[n] = rad; label[n] = lb;
        return n++;
    }

    /** Pixels per layout unit: 1/135 inch from the screen's physical dpi, which is a dp on the phone the layout was tuned on (Honor PNM-N49's outer screen, 405 dpi at
     *  density 3), so the controls keep their physical size whatever the display size setting; the dp when the screen reports a dpi far from its density */
    private float unit() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        float ppi = (dm.xdpi + dm.ydpi) / 2, u = ppi / 135f;
        return u > dm.density * 0.6f && u < dm.density * 1.6f ? u : dm.density;
    }

    /** Where the picture sits in the free space by default: the middle; in a portrait window (Settings › Screen rotation: Automatic) the top, so the controls have the free area below it */
    private float defY() { return getHeight() > getWidth() ? 0f : 0.5f; }

    private void layout(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float dp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 1, getResources().getDisplayMetrics()), u = unit();
        String shape = Math.round(w / u / 40) + "x" + Math.round(h / u / 40);
        String key = mobile && !elden ? "phone_" + shape : styleKey(mobile, shape);   // moves are kept from where a button stands by itself: the two phone layouts keep their own
        if (!key.equals(prof)) { prof = key; load(); }   // a new screen shape (a fold, an unfold): its own layout
        float effX = effectivePlaceX();
        float[] p = PictureFit.rect(w, h, effX, placeY, stretch, pictureSize, aspect);
        picX = p[0]; picY = p[1]; picW = p[2]; picH = p[3];
        if (input) { Native.picturePlace(effX, placeY); Native.touchLayout(w, h, picX, picY, picW, picH); }
        if (picRectListener != null) picRectListener.onPictureRect(picX * w, picY * h, picW * w, picH * h);
        // On a short screen (under 340 units high) everything shrinks with it
        float fit = Math.min(1f, h / u / 340f), d = u * scale * fit, m = 14 * u;
        // The controls take a band along the bottom no taller than a phone held in landscape (380 units, 2.8 inches): on a taller screen (a foldable's inner screen,
        // a tablet) they stay where the thumbs are, in the bottom corners, instead of spreading over its height
        float y0 = Math.max(0, h - 380 * d), bh = h - y0;
        n = 0;
        if (mobile) {
            if (elden) mobileLayout(w, h, u); else phoneLayout(w, h, u);
            configureLook();
        } else classicLayout(w, h, d, m, y0, bh);
        groups(w, h, u);
        sendLayout(w, h, dp, u, m, y0);
    }

    private void configureLook() {
        if (input) Native.touch(LOOK_CONFIG, 0, sensitivity / 100f, 0);
    }

    // Right-hand arc measured from the right edge. Keep the joystick and actions
    // within thumb reach on tall displays and allow enough room for the badges.
    private void mobileLayout(int w, int h, float unit) {
        float u = Math.min(Math.min(w / 405f, h / 360f), unit * 1.2f);
        float bottom = h - 360 * u;
        float size = u * scale;
        add(STICK, 0, 0, SHAPE_ROUND, 72*u, h-94*u, 55*size, "");
        add(DPAD, UP | DOWN | LEFT | RIGHT, 0, SHAPE_ROUND, 63*u, h-211*u, 39*size, "");
        add(BUTTON, MINUS, 0, SHAPE_ROUND, 45*u, bottom+36*u, 25*size, "−");
        add(BUTTON, PLUS, 0, SHAPE_ROUND, w-42*u, bottom+34*u, 23*size, "+");
        add(BUTTON, X, 0, SHAPE_ROUND, w-133*u, bottom+48*u, 25*size, "X");
        add(BUTTON, RS, 0, SHAPE_ROUND, w-42*u, h-268*u, 23*size, "R3");
        add(BUTTON, ZR, 0, SHAPE_ROUND, w-58*u, h-207*u, 26*size, "ZR");
        add(BUTTON, L, 0, SHAPE_ROUND, w-124*u, h-210*u, 25*size, "L");
        add(BUTTON, ZL, 0, SHAPE_ROUND, w-184*u, h-185*u, 25*size, "ZL");
        add(BUTTON, B, 0, SHAPE_ROUND, w-219*u, h-131*u, 25*size, "B");
        add(BUTTON, A, 0, SHAPE_ROUND, w-212*u, h-70*u, 26*size, "A");
        add(BUTTON, Y, 0, SHAPE_ROUND, w-155*u, h-39*u, 25*size, "Y");
        add(BUTTON, LS, 0, SHAPE_ROUND, w-91*u, h-37*u, 24*size, "L3");
        add(BUTTON, R, 0, SHAPE_ROUND, w-88*u, h-122*u, 53*size, "R");
        // Larger global sizes need more than the original gaps in the arc.
        // Separate defaults before applying the player's individual edits.
        if (scale > 1f) spreadMobile(w, h, u);
    }

    /** Allulator: the phone-game kind for any game, with the buttons where a controller has them: A B X Y under the right thumb, R and ZR over them, L and ZL at the top
     *  left. The same controls in the same order as mobileLayout (allKeys, groupOf). Larger buttons stand further apart (k) and grow only as far as the width allows */
    private void phoneLayout(int w, int h, float unit) {
        float u = Math.min(Math.min(w / 405f, h / 360f), unit * 1.2f);
        float grown = Math.min(scale, Math.max(1, w / (405 * u))), k = Math.max(1, grown), size = u * grown;
        float top = h - 360 * u + Math.max(34, 31 * k) * u, over = h - (40 + 178 * k) * u;
        float lx = (19 + 55 * k + 140 * (k - 1)) * u, ly = h - (37 + 55 * k - 54 * (k - 1)) * u;   // the stick
        float c = 25 + 75 * k, ax = w - c * u, ay = h - c * u, o = 48 * k * u;   // the middle of A B X Y, and how far each is from it
        add(STICK, 0, 0, SHAPE_ROUND, lx, ly, 55*size, "");
        add(DPAD, UP | DOWN | LEFT | RIGHT, 0, SHAPE_ROUND, (21 + 42*k)*u, h-(211 + 30*(k-1))*u, 42*size, "");
        add(BUTTON, MINUS, 0, SHAPE_ROUND, (19 + 141*k)*u, top, 18*size, "−");
        add(BUTTON, PLUS, 0, SHAPE_ROUND, w-(42 + 420*(k-1))*u, top, 18*size, "+");
        add(BUTTON, X, 0, SHAPE_ROUND, ax, ay-o, 27*size, "X");
        add(BUTTON, RS, 0, SHAPE_ROUND, ax-80*k*u, ay-86*k*u, 19*size, "R3");
        add(BUTTON, ZR, 0, SHAPE_SHOULDER, w-(20 + 28*k)*u, over, 28*size, "ZR");
        add(BUTTON, L, 0, SHAPE_SHOULDER, (19 + 89*k)*u, top, 27*size, "L");
        add(BUTTON, ZL, 0, SHAPE_SHOULDER, (19 + 27*k)*u, top, 27*size, "ZL");
        add(BUTTON, B, 0, SHAPE_ROUND, ax, ay+o, 27*size, "B");
        add(BUTTON, A, 0, SHAPE_ROUND, ax+o, ay, 27*size, "A");
        add(BUTTON, Y, 0, SHAPE_ROUND, ax-o, ay, 27*size, "Y");
        add(BUTTON, LS, 0, SHAPE_ROUND, lx+78*k*u, ly-64*k*u, 19*size, "L3");
        add(BUTTON, R, 0, SHAPE_SHOULDER, w-(20 + 95*k)*u, over, 28*size, "R");
        if (grown > 1f) spreadMobile(w, h, u);
    }

    private void spreadMobile(int w, int h, float u) {
        for (int pass = 0; pass < 24; pass++) {
            boolean moved = false;
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    float dx = cx[j] - cx[i], dy = cy[j] - cy[i];
                    float distance = (float) Math.hypot(dx, dy);
                    float gap = r[i] + r[j] + 5*u - distance;
                    if (gap < .5f || distance == 0) continue;
                    float shift = gap / (2 * distance);
                    cx[i] -= dx * shift; cy[i] -= dy * shift;
                    cx[j] += dx * shift; cy[j] += dy * shift;
                    moved = true;
                }
            }
            for (int i = 0; i < n; i++) {
                float inset = r[i] * 1.12f;
                cx[i] = Math.max(inset, Math.min(w - inset, cx[i]));
                cy[i] = Math.max(inset, Math.min(h - inset, cy[i]));
            }
            if (!moved) break;
        }
    }

    private void classicLayout(int w, int h, float d, float m, float y0, float bh) {
        float bar = picX * w;   // the width of each letterbox bar
        float rStick = 60 * d, rRight = 54 * d, rPad = 50 * d, rFace = 25 * d, rSh = 25 * d, rSmall = 17 * d, rClick = 17 * d, off = 1.65f * rFace;
        // Shoulders in the band's top corners, ZL / ZR outside, L / R inside, minus / plus next to them
        float shY = y0 + m + 0.7f * rSh;
        add(BUTTON, ZL, 0, SHAPE_SHOULDER, m + rSh, shY, rSh, "ZL");
        add(BUTTON, L, 0, SHAPE_SHOULDER, m + 3 * rSh + 10 * d, shY, rSh, "L");
        add(BUTTON, ZR, 0, SHAPE_SHOULDER, w - m - rSh, shY, rSh, "ZR");
        add(BUTTON, R, 0, SHAPE_SHOULDER, w - m - 3 * rSh - 10 * d, shY, rSh, "R");
        add(BUTTON, MINUS, 0, SHAPE_ROUND, m + 4 * rSh + 22 * d + rSmall, shY, rSmall, "−");
        add(BUTTON, PLUS, 0, SHAPE_ROUND, w - m - 4 * rSh - 22 * d - rSmall, shY, rSmall, "+");
        // Left: the stick high, the D-pad low, centred in the bar when it is wide enough
        float top = shY + rSh + 10 * d;
        float lx = Math.max(m + rStick, bar / 2), ly = Math.max(y0 + bh * 0.45f, top + rStick);
        int ls = add(STICK, 0, 0, SHAPE_ROUND, lx, ly, rStick, "");
        add(DPAD, UP | DOWN | LEFT | RIGHT, 0, SHAPE_ROUND, Math.max(m + rPad, bar / 2), h - m - rPad, rPad, "");
        float diag = (rStick + rClick + 6 * d) * 0.7071f;
        add(BUTTON, LS, 0, SHAPE_ROUND, lx + diag, ly + diag, rClick, "L3");
        // Right: the face buttons high (A right, B bottom, X top, Y left, as on a Switch), the right stick low
        float fx = Math.min(w - m - rFace - off, w - bar / 2), fy = ly;
        add(BUTTON, A, 0, SHAPE_ROUND, fx + off, fy, rFace, "A");
        add(BUTTON, B, 0, SHAPE_ROUND, fx, fy + off, rFace, "B");
        add(BUTTON, X, 0, SHAPE_ROUND, fx, fy - off, rFace, "X");
        add(BUTTON, Y, 0, SHAPE_ROUND, fx - off, fy, rFace, "Y");
        float rx = Math.min(w - m - rRight, w - bar / 2), ry = h - m - rRight;
        add(STICK, 0, 1, SHAPE_ROUND, rx, ry, rRight, "");
        float diagR = (rRight + rClick + 6 * d) * 0.7071f;
        add(BUTTON, RS, 0, SHAPE_ROUND, rx - diagR, ry - diagR, rClick, "R3");
        // Push apart what still overlaps (a large size on a small screen): the later control moves towards the middle
        for (int pass = 0; pass < 4; pass++)
            for (int j = 0; j < n; j++)
                for (int i = 0; i < j; i++) {
                    float dx = cx[j] - cx[i], dy = cy[j] - cy[i], need = r[i] + r[j] + 2 * d;
                    if (dx * dx + dy * dy >= need * need) continue;
                    float move = (float) Math.sqrt(Math.max(0, need * need - dy * dy)) - Math.abs(dx);
                    cx[j] += cx[j] < w / 2f ? move : -move;
                }
    }

    private void sendLayout(int w, int h, float dp, float u, float m, float y0) {
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++) keys.add(controlKey(i));
        for (int i = 0; i < n; i++) hid[i] = hidden.contains(keys.get(i));
        if (!editing) hideFromLayout();   // the editor keeps them (dimmed) so a tap can show them again; play leaves them out of the picture and of the host's layout
        tr = 10 * u; tx = w / 2f; ty = m + 2 * tr;   // small and faint (onDraw); its touch area is larger (onToggle)
        // The host's units: centres normalized to the view, radii in units of its height; a stick's grab ring is its own (input_map.c)
        float[] f = new float[n * 6];
        for (int i = 0; i < n; i++) {
            f[6 * i] = kind[i]; f[6 * i + 1] = buttons[i]; f[6 * i + 2] = stick[i];
            f[6 * i + 3] = cx[i] / w; f[6 * i + 4] = cy[i] / h; f[6 * i + 5] = r[i] / h;
        }
        int kept = pad != null ? pad.layout(f, w, h, sensitivity / 100f) : input ? Native.touchControlsSet(f) : -1;
        boolean was = available;
        available = kept == n;
        if (pad == null && !available && was != available) Native.note("on-screen controls: this host takes no layout (" + kept + "): not drawn");
        if (pad == null && !editing) Native.note(String.format(java.util.Locale.ROOT, "on-screen controls: %d in a %dx%d view (%.1f dp high, %.2f px a unit, band from y %.0f, screen %s%s), picture x %.3f y %.3f, size %.2f, opacity %.2f, %s",
                n, w, h, h / dp, u, y0, prof, custom() ? ", the user's layout" : "", picX, picY, scale, opacity, active() ? "shown" : "hidden")
                + (stretch || pictureSize < PictureFit.SIZE_MAX ? ", picture " + (stretch ? "stretched" : "fitted") + " at " + pictureSize + " %" : ""));
        apply();
    }

    /** The key of control i in TouchHidden's set: a button's own name, "stick0" / "stick1", "dpad" */
    private String controlKey(int i) {
        if (kind[i] == STICK) return "stick" + stick[i];
        if (kind[i] == DPAD) return "dpad";
        return KEY_NAMES[Long.numberOfTrailingZeros(buttons[i])];
    }
    private static final String[] KEY_NAMES = {"a", "b", "x", "y", "l3", "r3", "l", "r", "zl", "zr", "plus", "minus", "left", "up", "right", "down"};   // DM_BTN_* bit order
    private java.util.List<String> allKeys() {
        if (mobile) return java.util.Arrays.asList("stick0", "dpad", "minus", "plus", "x", "r3", "zr", "l", "zl", "b", "a", "y", "l3", "r");
        return java.util.Arrays.asList("zl", "l", "zr", "r", "minus", "plus", "stick0", "dpad", "l3", "a", "b", "x", "y", "stick1", "r3");
    }

    /** Leaves the hidden controls out of the layout (the arrays shrink; the groups' bounds were taken with them, so nothing else moves) */
    private void hideFromLayout() {
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (hid[i]) continue;
            if (j != i) { kind[j] = kind[i]; buttons[j] = buttons[i]; stick[j] = stick[i]; shape[j] = shape[i]; cx[j] = cx[i]; cy[j] = cy[i]; r[j] = r[i]; label[j] = label[i]; }
            hid[j] = false; j++;
        }
        n = j;
    }

    // ---- The user's layout: groups moved and scaled, the picture placed, kept per screen shape ----
    private int groupOf(int i) {
        if (mobile) return i;
        long b = buttons[i];
        if (kind[i] == STICK) return stick[i] == 0 ? 0 : 3;
        if (kind[i] == DPAD) return 1;
        if (b == LS) return 0;
        if (b == RS) return 3;
        if ((b & (A | B | X | Y)) != 0) return 2;
        if ((b & (ZL | L | MINUS)) != 0) return 4;
        return 5;
    }

    /** Moves and scales each group as the user left it, around the centre of where the automatic layout put it, kept inside the view; gbox gets each group's bounds */
    private void groups(int w, int h, float u) {
        for (int i = 0; i < n; i++) { autoX[i] = cx[i]; autoY[i] = cy[i]; }
        for (int g = 0; g < GROUPS; g++) {
            float sx = 0, sy = 0; int k = 0;
            for (int i = 0; i < n; i++) if (groupOf(i) == g) { sx += cx[i]; sy += cy[i]; k++; }
            gbox[g] = null; pushX[g] = 0; pushY[g] = 0;
            if (k == 0) continue;
            float mx = sx / k, my = sy / k, sc = gsc[g];
            float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE;
            for (int i = 0; i < n; i++) {
                if (groupOf(i) != g) continue;
                float[] o = ownOf(i);
                if (alone(o)) {   // where the player put it, whatever its group does
                    r[i] *= o[2];
                    cx[i] = Math.max(r[i], Math.min(w - r[i], cx[i] + o[0] * u)); cy[i] = Math.max(r[i], Math.min(h - r[i], cy[i] + o[1] * u));
                    continue;
                }
                cx[i] = mx + (cx[i] - mx) * sc + gdx[g] * u; cy[i] = my + (cy[i] - my) * sc + gdy[g] * u; r[i] *= sc * (o == null ? 1 : o[2]);
                x0 = Math.min(x0, cx[i] - r[i]); y0 = Math.min(y0, cy[i] - r[i]); x1 = Math.max(x1, cx[i] + r[i]); y1 = Math.max(y1, cy[i] + r[i]);
            }
            if (x0 > x1) continue;   // each of its controls stands alone
            if (art() && kind[g] == BUTTON) {
                x1 += .13f * r[g]; y0 -= .13f * r[g]; // keep the top-right badge on screen
            }
            float ox = x0 < 0 ? -x0 : x1 > w ? w - x1 : 0, oy = y0 < 0 ? -y0 : y1 > h ? h - y1 : 0;   // off the view: back inside
            if (ox != 0 || oy != 0) for (int i = 0; i < n; i++) if (groupOf(i) == g && !alone(ownOf(i))) { cx[i] += ox; cy[i] += oy; }
            pushX[g] = ox; pushY[g] = oy;
            gbox[g] = new RectF(x0 + ox, y0 + oy, x1 + ox, y1 + oy);
        }
    }

    // ---- Allulator: one control by itself ----
    private float[] ownOf(int i) { return mobile ? null : own.get(controlKey(i)); }   // the phone-game layout has a group for each control
    private static boolean alone(float[] o) { return o != null && o[3] != 0; }

    private float sizeOf(int t) {
        if (t < ONE) return gsc[t];
        float[] o = ownOf(t - ONE);
        return (alone(o) ? 1 : gsc[groupOf(t - ONE)]) * (o == null ? 1 : o[2]);
    }

    private void size(int t, float to) {
        to = Math.max(0.5f, Math.min(2f, to));
        if (t < ONE) { gsc[t] = to; return; }
        float[] o = own.computeIfAbsent(controlKey(t - ONE), k -> new float[] {0, 0, 1, 0});
        o[2] = to / (alone(o) ? 1 : gsc[groupOf(t - ONE)]);
    }

    private void moveBy(int t, float dx, float dy) {
        if (t < ONE) { gdx[t] += dx; gdy[t] += dy; return; }
        int i = t - ONE; float u = unit();
        float[] o = own.computeIfAbsent(controlKey(i), k -> new float[] {0, 0, 1, 0});
        if (!alone(o)) { o[0] = (cx[i] - autoX[i]) / u; o[1] = (cy[i] - autoY[i]) / u; o[2] *= gsc[groupOf(i)]; o[3] = 1; }
        o[0] += dx; o[1] += dy;
    }

    /** The finger is up: what was dragged past the screen's edge is kept at the edge, where it is drawn, so the next drag starts at once */
    private void settle(int t) {
        float u = unit();
        if (t >= ONE) { float[] o = ownOf(t - ONE); if (alone(o)) { o[0] = (cx[t - ONE] - autoX[t - ONE]) / u; o[1] = (cy[t - ONE] - autoY[t - ONE]) / u; } }
        else if (t >= 0 && t < GROUPS) { gdx[t] += pushX[t] / u; gdy[t] += pushY[t] / u; pushX[t] = 0; pushY[t] = 0; }
    }

    private String ownText() {
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<String, float[]> e : own.entrySet()) {
            float[] o = e.getValue();
            b.append(b.length() > 0 ? ";" : "").append(e.getKey()).append('=').append(o[0]).append(' ').append(o[1]).append(' ').append(o[2]).append(' ').append(Math.round(o[3]));
        }
        return b.toString();
    }

    private void ownFrom(String stored) {
        own.clear();
        for (String e : stored.split(";")) {
            int q = e.indexOf('=');
            if (q < 0 || !allKeys().contains(e.substring(0, q))) continue;
            String[] v = e.substring(q + 1).split(" ");
            try {
                float[] o = {Float.parseFloat(v[0]), Float.parseFloat(v[1]), Math.max(0.25f, Math.min(4f, Float.parseFloat(v[2]))), Float.parseFloat(v[3])};
                if (!Float.isNaN(o[0] + o[1] + o[2] + o[3]) && !Float.isInfinite(o[0] + o[1])) own.put(e.substring(0, q), o);
            } catch (RuntimeException x) { /* not ours: the control stays where the layout puts it */ }
        }
    }

    /** What a touch of the editor takes: the control under it or the nearest one within 10 units, with "Groups" on its whole group; -1 for none */
    private int targetAt(float x, float y, float pad) {
        if (together && !mobile)
            for (int g = 0; g < GROUPS; g++)
                if (gbox[g] != null && x >= gbox[g].left - pad && x <= gbox[g].right + pad && y >= gbox[g].top - pad && y <= gbox[g].bottom + pad) return g;
        int at = -1; float best = pad;
        for (int i = n - 1; i >= 0; i--) {
            if (together && !mobile && !alone(ownOf(i))) continue;
            float dx = Math.abs(x - cx[i]), dy = Math.abs(y - cy[i]);
            float far = shape[i] == SHAPE_SHOULDER ? Math.max(dx - r[i], dy - r[i] * 0.62f) : (float) Math.hypot(dx, dy) - r[i];
            if (far <= 0) { at = i; break; }
            if (far < best) { best = far; at = i; }
        }
        return at < 0 || mobile ? at : ONE + at;
    }

    /** The control of a target, or -1 for a group of several and for the picture */
    private int controlOf(int t) { return t >= ONE ? t - ONE : mobile && t >= 0 && t < GROUPS ? t : -1; }
    private String nameOf(int t) {
        int i = controlOf(t);
        if (i < 0) return GROUP_NAME[t];
        return kind[i] == DPAD ? "D-pad" : kind[i] != STICK ? label[i] : mobile ? "Stick" : stick[i] == 0 ? "Left stick" : "Right stick";
    }
    private boolean can(int k) { return k < SMALLER || k == TOGETHER || (k == HIDE ? controlOf(sel) >= 0 : sel >= 0); }

    private boolean custom() {
        for (int g = 0; g < (mobile ? GROUPS : GROUP_NAME.length); g++)
            if (gdx[g] != 0 || gdy[g] != 0 || gsc[g] != 1) return true;
        return placeX != 0.5f || placeY != defY() || !hidden.isEmpty() || !own.isEmpty();
    }

    private void load() {
        button = pad == null && toggleButton(getContext(), game);
        for (int g = 0; g < (mobile ? GROUPS : GROUP_NAME.length); g++) {
            String[] v = prefs().getString("group" + g + "@" + prof, "0 0 1").split(" ");
            try { gdx[g] = Float.parseFloat(v[0]); gdy[g] = Float.parseFloat(v[1]); gsc[g] = Float.parseFloat(v[2]); }
            catch (RuntimeException e) { gdx[g] = 0; gdy[g] = 0; gsc[g] = 1; }
        }
        hidden = TouchHidden.parse(prefs().getString("hidden@" + prof, ""), allKeys());
        ownFrom(mobile ? "" : prefs().getString("own@" + prof, ""));
        String[] v = prefs().getString("picture@" + prof, "0.5 " + defY()).split(" ");
        try { placeX = Float.parseFloat(v[0]); placeY = Float.parseFloat(v[1]); } catch (RuntimeException e) { placeX = 0.5f; placeY = defY(); }
    }

    private void saveLayout() {
        SharedPreferences.Editor e = prefs().edit();
        for (int g = 0; g < (mobile ? GROUPS : GROUP_NAME.length); g++) e.putString("group" + g + "@" + prof, gdx[g] + " " + gdy[g] + " " + gsc[g]);
        e.putString("hidden@" + prof, TouchHidden.encode(hidden));
        if (!mobile) e.putString("own@" + prof, ownText());
        e.putString("picture@" + prof, placeX + " " + placeY).commit();   // commit: the game process may end right after (Stop)
    }

    private void relayout() { layout(getWidth(), getHeight()); }

    /** Where the picture sits vertically on this screen: 0 top, 0.5 centred, 1 bottom (the panel's Picture row); never scaled or cropped */
    float picturePosition() { return placeY; }
    void setPicturePosition(float y) {
        if (prof == null) return;   // not laid out yet
        placeY = Math.max(0, Math.min(1, y));
        relayout(); saveLayout();
        Native.note(String.format(java.util.Locale.ROOT, "picture placed at y %.2f of the free space on screen %s", placeY, prof));
    }

    /** Run when the editor opens, before it draws: closes what opened it (the in-game panel sets it to its close) and hides what lies over the controls (Paused) */
    Runnable onEditStart;
    /** Run when the editor closes (Done): shows again what onEditStart hid */
    Runnable onEditEnd;

    boolean editing() { return editing; }

    /** The layout editor: drag a control to move it, tap it and then Smaller, Bigger or Hide (or pinch it), drag the picture to move it into the black bars; Done keeps it for this
     *  screen shape */
    void startEditLayout() {
        if (editing || prof == null) return;
        if (onEditStart != null) onEditStart.run();
        editing = true; shown = true; gamepad = false; sel = -1; toolI = -1; together = false;
        Native.note("on-screen controls: the layout editor is open (screen " + prof + ")");
        relayout();   // every control, the hidden ones too, so a tap can show them
        apply();
    }

    private void endEditLayout() {
        editing = false; dragG = -1; dragId = -1; pinchId = -1;
        saveLayout(); relayout();
        if (onEditEnd != null) onEditEnd.run();
    }

    private void resetLayout() {
        own.clear(); sel = -1;
        Arrays.fill(gdx, 0); Arrays.fill(gdy, 0); Arrays.fill(gsc, 1); placeX = 0.5f; placeY = defY(); hidden = new java.util.LinkedHashSet<>();
        relayout(); saveLayout();
    }

    /** The picture's position on this screen (the in-game panel's Picture rows): Top / Centre / Bottom of the free space */
    void positionRows(Context ctx, LinearLayout box) {
        TextView t = new TextView(ctx);
        t.setText(Tx.s(dev.nxnative.android.R.string.game_position_this_screen));
        android.widget.RadioGroup rg = new Ui.RadioRow(ctx);
        String[] names = {Tx.s(dev.nxnative.android.R.string.game_top), Tx.s(dev.nxnative.android.R.string.game_centre), Tx.s(dev.nxnative.android.R.string.game_bottom)};
        float[] at = {0, 0.5f, 1};
        for (int i = 0; i < 3; i++) {
            android.widget.RadioButton b = new android.widget.RadioButton(ctx);
            b.setText(names[i]); b.setId(4100 + i);   // fixed: the panel is built again on each open and each look change (generateViewId would climb into the other rows' ids)
            rg.addView(b);
            if (Math.abs(placeY - at[i]) < 0.01f) b.setChecked(true);
            float y = at[i];
            b.setOnCheckedChangeListener((v, on) -> { if (on) setPicturePosition(y); });
        }
        box.addView(t); box.addView(rg);
    }

    // ---- The editor's touches ----
    private boolean editTouch(MotionEvent e) {
        int act = e.getActionMasked(), i = e.getActionIndex(), id = e.getPointerId(i);
        float x = e.getX(i), y = e.getY(i);
        switch (act) {
            case MotionEvent.ACTION_DOWN: {
                toolI = -1;
                for (int k = 0; k < tool.length; k++) if (tool[k] != null && tool[k].contains(x, y)) toolI = k;
                dragG = targetAt(x, y, toolI < 0 ? 10 * unit() : 0);
                if (dragG < 0 && toolI < 0 && x >= picX * getWidth() && x <= (picX + picW) * getWidth() && y >= picY * getHeight() && y <= (picY + picH) * getHeight()) dragG = GROUPS;
                dragId = id; lastX = x; lastY = y; downX = x; downY = y; moved = false;
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN:
                if (dragG >= 0 && dragG != GROUPS && toolI < 0 && pinchId < 0) {
                    int j = e.findPointerIndex(dragId);
                    if (j < 0) return true;
                    pinchId = id; pinchD0 = (float) Math.hypot(x - e.getX(j), y - e.getY(j)); pinchS0 = sizeOf(dragG); sel = dragG;
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                int j = e.findPointerIndex(dragId);
                if (dragG < 0 || j < 0) return true;
                float mx = e.getX(j), my = e.getY(j), u = unit();
                if (!moved && pinchId < 0) {   // a tap stays put: the drag starts only past a slop of 8 units, from there
                    if (Math.hypot(mx - downX, my - downY) < 8 * u) return true;
                    moved = true; toolI = -1; lastX = mx; lastY = my;
                    if (dragG != GROUPS) sel = dragG;
                }
                if (pinchId >= 0) {
                    int q = e.findPointerIndex(pinchId);
                    if (q >= 0 && pinchD0 > 0) size(dragG, pinchS0 * (float) Math.hypot(mx - e.getX(q), my - e.getY(q)) / pinchD0);
                } else if (dragG != GROUPS) {
                    moveBy(dragG, (mx - lastX) / u, (my - lastY) / u);
                } else {
                    float fx = getWidth() * (1 - picW), fy = getHeight() * (1 - picH);
                    if (fx > 1) placeX = snap(placeX + (mx - lastX) / fx);
                    if (fy > 1) placeY = snap(placeY + (my - lastY) / fy);
                }
                lastX = mx; lastY = my;
                relayout();
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (id == pinchId) { pinchId = -1; moved = true; }
                else if (id == dragId) { settle(dragG); dragG = -1; dragId = -1; pinchId = -1; }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (act == MotionEvent.ACTION_UP && !moved && toolI >= 0) { dragG = -1; dragId = -1; int k = toolI; toolI = -1; toolTap(k); return true; }
                if (act == MotionEvent.ACTION_UP && !moved && dragId >= 0) sel = dragG == GROUPS ? -1 : dragG;   // a tap chooses the control; beside them it chooses none
                settle(dragG);
                if (dragG == GROUPS) { placeX = snapEnd(placeX); placeY = snapEnd(placeY); relayout(); }
                dragG = -1; dragId = -1; pinchId = -1; toolI = -1;
                saveLayout(); invalidate();
                return true;
            default:
                return true;
        }
    }

    // The picture's position: free while dragged (clamped), pulled to the top, the centre and the bottom near them
    private static float snap(float v) { return Math.max(0, Math.min(1, v)); }
    private static float snapEnd(float v) {
        for (float t : new float[] {0, 0.5f, 1}) if (Math.abs(v - t) < 0.06f) return t;
        return v;
    }

    /** Hide in the editor: hide the chosen control, or show it again (the last visible one stays); kept with the layout of this screen shape at Done and at each tap */
    private void toggleHidden(int i) {
        java.util.Set<String> now = TouchHidden.toggle(hidden, controlKey(i), allKeys());
        if (now.equals(hidden)) return;
        hidden = now;
        if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        Native.note("on-screen controls: " + controlKey(i) + (hidden.contains(controlKey(i)) ? " hidden" : " shown") + " on screen " + prof);
        relayout(); saveLayout();
    }

    private void toolTap(int k) {
        if (!can(k)) return;
        if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (k == SMALLER || k == BIGGER) { size(sel, Math.round(sizeOf(sel) * 10 + (k == BIGGER ? 1 : -1)) / 10f); relayout(); settle(sel); saveLayout(); }
        else if (k == HIDE) toggleHidden(controlOf(sel));
        else if (k == TOGETHER) { together = !together; sel = -1; }
        else if (k <= 2) { placeY = k * 0.5f; relayout(); saveLayout(); }
        else if (k == 3) resetLayout();
        else { endEditLayout(); Native.note("on-screen controls: layout kept for screen " + prof + (custom() ? "" : " (the automatic one)")); }
        invalidate();
    }

    // ---- Touches: the show / hide button is the launcher's; every other pointer goes to the host ----
    private void send(int action, int id, float x, float y) {
        if (pad != null) pad.event(action, id, x / getWidth(), y / getHeight());
        else if (input) Native.touch(action, id, x / getWidth(), y / getHeight());
    }

    private boolean onToggle(float x, float y) { float dx = x - tx, dy = y - ty, g = tr * 2.4f; return button && visible() && dx * dx + dy * dy <= g * g; }   // 24 units: a 48 dp target

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (pad != null && e.getActionMasked() == MotionEvent.ACTION_DOWN
                && pad.passThrough(e.getX() / getWidth(), e.getY() / getHeight())) return false;
        if (editing) return editTouch(e);
        int act = e.getActionMasked();
        if (clean) {   // nothing is drawn; a dock's buttons still answer, every other touch is the game's touchscreen
            switch (act) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    int i = e.getActionIndex(), id = e.getPointerId(i);
                    float ex = e.getX(i), ey = e.getY(i);
                    if (guideId < 0 && guideHandler != null && guideHandler.isTarget(ex, ey)) { guideId = id; return true; }
                    send(act, id, ex, ey);
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP: {
                    int i = e.getActionIndex(), id = e.getPointerId(i);
                    if (id == guideId) { guideId = -1; if (guideHandler != null) guideHandler.onTap(e.getX(i), e.getY(i)); return true; }
                    send(act, id, e.getX(i), e.getY(i));
                    break;
                }
                case MotionEvent.ACTION_MOVE:
                    for (int i = 0; i < e.getPointerCount(); i++) if (e.getPointerId(i) != guideId) send(act, e.getPointerId(i), e.getX(i), e.getY(i));
                    break;
                case MotionEvent.ACTION_CANCEL:
                    guideId = -1;
                    send(act, 0, 0, 0);
                    break;
                default:
                    return true;
            }
            return true;
        }
        switch (act) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                float ex = e.getX(i), ey = e.getY(i);
                if (toggleId < 0 && onToggle(ex, ey)) {
                    toggleId = id; toggleLong = false;
                    postDelayed(longPress, 600);
                    if (haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                    return true;
                }
                if (guideId < 0 && guideHandler != null && guideHandler.isTarget(ex, ey) && !hitsControl(ex, ey)) {
                    guideId = id;
                    return true;
                }
                send(mobile && active() ? LOOK_DOWN : act, id, ex, ey);
                break;
            }
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) if (e.getPointerId(i) != toggleId && e.getPointerId(i) != guideId) send(act, e.getPointerId(i), e.getX(i), e.getY(i));
                if (mobile && (input || pad != null) && active()) {
                    removeCallbacks(stopLook);
                    postDelayed(stopLook, 55);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP: {
                int i = e.getActionIndex(), id = e.getPointerId(i);
                if (id == toggleId) {
                    toggleId = -1;
                    removeCallbacks(longPress);
                    if (!toggleLong && onToggle(e.getX(i), e.getY(i))) toggle();
                    return true;
                }
                if (id == guideId) {
                    guideId = -1;
                    if (guideHandler != null) guideHandler.onTap(e.getX(i), e.getY(i));
                    return true;
                }
                send(act, id, e.getX(i), e.getY(i));
                break;
            }
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(stopLook);
                toggleId = -1;
                guideId = -1;
                removeCallbacks(longPress);
                send(act, 0, 0, 0);
                break;
            default:
                return true;
        }
        poll();
        return true;
    }

    /** What the controls hold after a touch: a tick for each new press, a redraw when anything changed */
    private void poll() {
        if (!active()) return;
        float s0 = sticks[0], s1 = sticks[1], s2 = sticks[2], s3 = sticks[3];
        if (pad != null) pad.state(pressed, sticks);
        else Native.touchControlsState(pressed, sticks);
        boolean changed = s0 != sticks[0] || s1 != sticks[1] || s2 != sticks[2] || s3 != sticks[3], tick = false;
        for (int i = 0; i < n; i++) {
            if (pressed[i] != prev[i]) changed = true;
            if ((pressed[i] & ~prev[i]) != 0) tick = true;
            prev[i] = pressed[i];
        }
        if (tick && haptics) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        if (changed) invalidate();
    }

    // ---- Drawing ----
    private float dim = 1f;   // 0.3 while a hidden control is drawn in the editor
    private int alpha(float a) { return Math.max(0, Math.min(255, Math.round(255 * a * opacity * dim))); }

    @Override protected void onDraw(Canvas c) {
        if (!available || clean || !visible() && !editing) return;
        float dp = getResources().getDisplayMetrics().density;
        line.setStrokeWidth(Math.max(1.5f, 1.6f * dp));
        if (editing) { drawControls(c); drawEditor(c, dp); return; }
        // The show / hide button (when it is on): a small pad outline, mostly transparent over the game, fainter still while the controls are hidden
        boolean on = active();
        if (button) {
            float ta = on ? 1f : 0.7f;
            fill.setColor(Color.argb(Math.round(255 * 0.15f * ta), 0, 0, 0));
            c.drawCircle(tx, ty, tr, fill);
            line.setColor(Color.argb(Math.round(255 * 0.4f * ta), 255, 255, 255));
            c.drawCircle(tx, ty, tr, line);
            rect.set(tx - tr * 0.6f, ty - tr * 0.3f, tx + tr * 0.6f, ty + tr * 0.35f);
            c.drawRoundRect(rect, tr * 0.3f, tr * 0.3f, line);
            if (!on) c.drawLine(tx - tr * 0.65f, ty + tr * 0.65f, tx + tr * 0.65f, ty - tr * 0.65f, line);
        }
        if (!on) return;
        drawControls(c);
    }

    private void drawControls(Canvas c) {
        if (art() && opacity > 0) {
            if (artwork == null) artwork = new MobileArtwork(getContext());
            artwork.frame(android.os.SystemClock.uptimeMillis());
            if (isShown() && getWindowVisibility() == VISIBLE) postInvalidateDelayed(33);
        } else if (art()) return;
        for (int i = 0; i < n; i++) {
            boolean off = editing && hid[i];   // hidden by the player: faint with a stroke through it, in the editor only
            boolean held = pressed[i] != 0 && !off;
            dim = off ? 0.35f : 1f;
            fill.setColor(held ? Color.argb(alpha(0.55f), 255, 255, 255) : Color.argb(alpha(0.35f), 0, 0, 0));
            line.setColor(Color.argb(alpha(0.9f), 255, 255, 255));
            if (kind[i] == STICK) drawStick(c, i);
            else if (kind[i] == DPAD) drawDpad(c, i);
            else if (art()) {
                artwork.draw(c, cx[i], cy[i], r[i], buttons[i], pad != null ? pad.badge(buttons[i]) : label[i], alpha(1), held);
            }
            else {
                if (shape[i] == SHAPE_SHOULDER) {
                    rect.set(cx[i] - r[i], cy[i] - r[i] * 0.62f, cx[i] + r[i], cy[i] + r[i] * 0.62f);
                    c.drawRoundRect(rect, r[i] * 0.5f, r[i] * 0.5f, fill);
                    c.drawRoundRect(rect, r[i] * 0.5f, r[i] * 0.5f, line);
                } else {
                    c.drawCircle(cx[i], cy[i], r[i], fill);
                    c.drawCircle(cx[i], cy[i], r[i], line);
                }
                text.setColor(held ? Color.argb(alpha(1f), 0, 0, 0) : Color.argb(alpha(1f), 255, 255, 255));
                text.setTextSize(r[i] * (label[i].length() > 1 ? 0.72f : 0.95f));
                c.drawText(label[i], cx[i], cy[i] - (text.descent() + text.ascent()) / 2, text);
            }
            if (off) { line.setColor(Color.argb(Math.round(255 * 0.8f), 255, 120, 120)); c.drawLine(cx[i] - r[i] * 0.7f, cy[i] + r[i] * 0.7f, cx[i] + r[i] * 0.7f, cy[i] - r[i] * 0.7f, line); }
            dim = 1f;
        }
    }

    /** The editor: the picture's outline, a frame around everything that can be held (the one held or chosen filled), the buttons along the top and what to do */
    private void drawEditor(Canvas c, float dp) {
        int w = getWidth(), h = getHeight();
        float u = unit();
        line.setColor(Color.argb(200, 255, 210, 60));
        rect.set(picX * w, picY * h, (picX + picW) * w, (picY + picH) * h);
        if (dragG == GROUPS) { fill.setColor(Color.argb(50, 255, 210, 60)); c.drawRect(rect, fill); }
        c.drawRect(rect, line);
        if (mobile || together) for (int g = 0; g < GROUPS; g++) if (gbox[g] != null) { rect.set(gbox[g]); drawFrame(c, g, u); }
        if (!mobile) for (int i = 0; i < n; i++) {
            if (together && !alone(ownOf(i))) continue;
            float tall = shape[i] == SHAPE_SHOULDER ? r[i] * 0.62f : r[i];
            rect.set(cx[i] - r[i], cy[i] - tall, cx[i] + r[i], cy[i] + tall);
            drawFrame(c, ONE + i, u);
        }
        if (dragG >= 0 && moved) return;   // nothing in the way while something is dragged
        if (mobile) u = Math.min(u, w / 795f);
        u = Math.min(u, w / 420f);   // an upright screen
        float bw = 74 * u, bh = 34 * u, gap = 8 * u, x = (w - (TOOL.length * bw + (TOOL.length - 1) * gap)) / 2, y = 14 * u;
        text.setTextSize(15 * u);
        for (int k = 0; k < TOOL.length; k++, x += bw + gap)
            drawTool(c, k, x, y, bw, bh, u, Tx.arr(dev.nxnative.android.R.array.arr_touch_tool)[k], k == 4 ? 2 : k <= 2 && Math.abs(placeY - k * 0.5f) < 0.01f ? 1 : 0);
        int own = mobile ? OWN_TOOL.length - 1 : OWN_TOOL.length;   // the phone-game layout has no groups
        x = (w - (own * bw + (own - 1) * gap)) / 2; y += bh + gap;
        for (int k = 0; k < own; k++, x += bw + gap)
            drawTool(c, SMALLER + k, x, y, bw, bh, u, SMALLER + k == HIDE && controlOf(sel) >= 0 && hid[controlOf(sel)] ? "Show" : OWN_TOOL[k], SMALLER + k == TOGETHER && together ? 1 : 0);
        text.setTextSize(13 * u);
        text.setColor(Color.argb(230, 255, 255, 255));
        y += bh + 22 * u;
        if (sel < 0) {
            c.drawText(together && !mobile ? "Drag a group to move it, tap it to choose it" : "Drag a button to move it, tap it to choose it", w / 2f, y, text);
            c.drawText("The picture can be dragged too", w / 2f, y + 20 * u, text);
        } else c.drawText(nameOf(sel) + ": " + Math.round(sizeOf(sel) * 100) + " %", w / 2f, y, text);
    }

    private void drawFrame(Canvas c, int t, float u) {
        boolean on = t == dragG || t == sel;
        line.setColor(on ? Color.argb(255, 255, 210, 60) : Color.argb(160, 255, 255, 255));
        rect.inset(-4 * u, -4 * u);
        if (on) { fill.setColor(Color.argb(60, 255, 210, 60)); c.drawRoundRect(rect, 8 * u, 8 * u, fill); }
        c.drawRoundRect(rect, 8 * u, 8 * u, line);
    }

    /** look: 0 plain, 1 on (white), 2 the one that ends it (yellow); faint while it has nothing to act on */
    private void drawTool(Canvas c, int k, float x, float y, float bw, float bh, float u, String name, int look) {
        if (tool[k] == null) tool[k] = new RectF();
        tool[k].set(x, y, x + bw, y + bh);
        int a = can(k) ? 255 : 110;
        fill.setColor(look == 2 ? Color.argb(230, 255, 210, 60) : look == 1 ? Color.argb(230, 255, 255, 255) : Color.argb(200 * a / 255, 40, 40, 40));
        c.drawRoundRect(tool[k], 8 * u, 8 * u, fill);
        line.setColor(Color.argb(220 * a / 255, 255, 255, 255));
        c.drawRoundRect(tool[k], 8 * u, 8 * u, line);
        text.setColor(look > 0 ? Color.BLACK : Color.argb(a, 255, 255, 255));
        c.drawText(name, tool[k].centerX(), tool[k].centerY() - (text.descent() + text.ascent()) / 2, text);
    }

    private void drawStick(Canvas c, int i) {
        float sx = sticks[2 * stick[i]], sy = sticks[2 * stick[i] + 1];
        boolean held = sx != 0 || sy != 0;
        if (art()) {
            artwork.stick(c, cx[i], cy[i], r[i], sx, sy, alpha(1));
            return;
        }
        fill.setColor(Color.argb(alpha(0.25f), 0, 0, 0));
        c.drawCircle(cx[i], cy[i], r[i], fill);
        c.drawCircle(cx[i], cy[i], r[i], line);
        float k = r[i] * 0.55f, kx = cx[i] + sx * k, ky = cy[i] - sy * k;
        fill.setColor(held ? Color.argb(alpha(0.6f), 255, 255, 255) : Color.argb(alpha(0.4f), 90, 90, 90));
        c.drawCircle(kx, ky, r[i] * 0.45f, fill);
        c.drawCircle(kx, ky, r[i] * 0.45f, line);
    }

    private static final long[] DIRECTIONS = {UP, RIGHT, DOWN, LEFT};

    private void drawDpad(Canvas c, int i) {
        float x = cx[i], y = cy[i], rr = r[i], w = rr * .36f;
        if (art()) {
            artwork.dpad(c, x, y, rr, alpha(1), pressed[i], DIRECTIONS);
            return;
        }
        fill.setColor(Color.argb(alpha(0.25f), 0, 0, 0));
        c.drawCircle(x, y, rr, fill);
        c.drawCircle(x, y, rr, line);
        for (int k = 0; k < 4; k++) {
            boolean held = (pressed[i] & DIRECTIONS[k]) != 0;
            path.reset();
            // a triangle pointing away from the centre, rotated a quarter turn per direction
            float base = rr * .38f;
            float[] pts = {0, -rr * 0.82f, w, -base, -w, -base};
            for (int j = 0; j < 6; j += 2) {
                float px = pts[j], py = pts[j + 1];
                for (int t = 0; t < k; t++) { float q = px; px = -py; py = q; }
                if (j == 0) path.moveTo(x + px, y + py); else path.lineTo(x + px, y + py);
            }
            path.close();
            fill.setColor(held ? Color.argb(alpha(0.9f), 255, 255, 255) : Color.argb(alpha(0.35f), 255, 255, 255));
            c.drawPath(path, fill);
        }
    }

    // ---- Settings: opacity, size and the haptic tick, kept in the app's preferences ----
    /** What a long press on the show / hide button opens: GameActivity's in-game panel (SidePanel), which holds these rows (controlRows) */
    Runnable openSettings;
    private void settings() { if (openSettings != null) openSettings.run(); }

    // Allulator: what controlRows changes, for the shared menu (NxMenu): each is kept and shown at once. Its rows are "for every Switch 2 game", so they go to the defaults;
    // a game that has its own look (Game settings) keeps them as its own
    private String kept() { return ownLook(getContext(), game) ? game : null; }
    boolean mobile() { return mobile; }
    /** The buttons have Elden Ring's pictures and places */
    boolean art() { return mobile && elden; }
    /** The kind of buttons as it is set now (NxMenu's row has written it) */
    void readKind() { mobile = pad != null || mobile(getContext(), game); readStyle(); relayout(); invalidate(); }
    int lookSpeed() { return sensitivity; }
    void setLookSpeed(int percent) { sensitivity = percent; prefs().edit().putInt("look_speed", percent).apply(); configureLook(); }
    int opacityPercent() { return Math.round(opacity * 100); }
    int sizePercent() { return Math.round(scale * 100); }
    void setStyle(int opacityPercent, int sizePercent) { opacity = opacityPercent / 100f; scale = sizePercent / 100f; save(kept()); relayout(); invalidate(); }
    boolean haptics() { return haptics; }
    void setHaptics(boolean on) { haptics = on; save(kept()); }
    /** The show / hide button as it is set now (NxMenu's row has written it) */
    void readToggleButton() { button = pad == null && toggleButton(getContext(), game); apply(); }
    void resetStyle() { setStyle(mobile ? 90 : 60, 100); setHaptics(true); lookBool(getContext(), kept(), "button", false); readToggleButton(); if (mobile) setLookSpeed(100); }

    /** The on-screen controls' rows of the in-game panel: Auto / On / Off, opacity, size, the haptic tick, the log over the game, Reset and the layout editor; each applies at once,
     *  kept as the running game's own (Settings' stay the default of the others); the layout itself is kept per screen shape */
    void controlRows(Context ctx, LinearLayout box) {
        if (touchMouseGame(game)) {   // Touch input (game.tsv touch_mouse): Virtual gamepad / Mouse / Off, applied at once and kept as the game's own (the panel's section heading names it)
            RadioGroup ig = new Ui.RadioRow(ctx);
            for (int i = 0; i < INPUT_NAMES.length; i++) { RadioButton b = new RadioButton(ctx); b.setId(4100 + i); b.setText(Tx.arr(dev.nxnative.android.R.array.arr_touch_input)[i]); b.setEnabled(!forcedMouse); ig.addView(b); }
            ig.check(4100 + touchInput);
            box.addView(ig);
            // The Mouse rows, shown only while Touch input is Mouse (no help text): Mouse position, Drag and drop action (radios one under the other), Drag and drop window
            TextView pl = new TextView(ctx), dl = new TextView(ctx), wl = new TextView(ctx);
            pl.setText(Tx.s(dev.nxnative.android.R.string.game_mouse_position));
            dl.setText(Tx.s(dev.nxnative.android.R.string.game_mouse_drag));
            RadioGroup pg = new RadioGroup(ctx), dg = new RadioGroup(ctx);
            pg.setOrientation(RadioGroup.VERTICAL); dg.setOrientation(RadioGroup.VERTICAL);
            for (int i = 0; i < 2; i++) {
                RadioButton b = new RadioButton(ctx); b.setId(4200 + i); b.setText(Tx.arr(dev.nxnative.android.R.array.arr_mouse_position)[i]); pg.addView(b);
                RadioButton d = new RadioButton(ctx); d.setId(4210 + i); d.setText(Tx.arr(dev.nxnative.android.R.array.arr_mouse_drag)[i]); dg.addView(d);
            }
            pg.check(4200 + mouseSetting(ctx, game, MOUSE_POS));
            dg.check(4210 + mouseSetting(ctx, game, MOUSE_DRAG));
            pg.setOnCheckedChangeListener((g, id) -> { mouseSetting(ctx, game, MOUSE_POS, id - 4200); sendMouseSettings(); });
            dg.setOnCheckedChangeListener((g, id) -> { mouseSetting(ctx, game, MOUSE_DRAG, id - 4210); sendMouseSettings(); });
            SeekBar ws = new SeekBar(ctx);
            ws.setMax((MOUSE_WINDOW_MAX - MOUSE_WINDOW_MIN) / MOUSE_WINDOW_STEP);   // 100..500 ms by 50
            ws.setKeyProgressIncrement(1);
            ws.setProgress((mouseSetting(ctx, game, MOUSE_WINDOW) - MOUSE_WINDOW_MIN) / MOUSE_WINDOW_STEP);
            Runnable wlabel = () -> wl.setText(Tx.s(dev.nxnative.android.R.string.game_mouse_window_ms, MOUSE_WINDOW_MIN + ws.getProgress() * MOUSE_WINDOW_STEP));
            wlabel.run();
            ws.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar b, int v, boolean user) { wlabel.run(); if (user) { mouseSetting(ctx, game, MOUSE_WINDOW, MOUSE_WINDOW_MIN + v * MOUSE_WINDOW_STEP); sendMouseSettings(); } }
                @Override public void onStartTrackingTouch(SeekBar b) {}
                @Override public void onStopTrackingTouch(SeekBar b) {}
            });
            android.view.View[] mouseRows = {pl, pg, dl, dg, wl, ws};
            for (android.view.View v : mouseRows) box.addView(v);
            TextView ml = new TextView(ctx);   // the Auto / On / Off radios below are the on-screen controls' own
            ml.setText(Tx.s(dev.nxnative.android.R.string.common_on_screen_controls));
            box.addView(ml);
            padLabel = ml;
            this.mouseRows = mouseRows;
            ig.setOnCheckedChangeListener((g, id) -> { touchInput(ctx, game, id - 4100); setTouchInput(id - 4100); relayoutRows(); });
        } else { padLabel = null; this.mouseRows = null; }
        RadioGroup mg = new Ui.RadioRow(ctx);
        for (int i = 0; i < MODE_NAMES.length; i++) { RadioButton b = new RadioButton(ctx); b.setId(4000 + i); b.setText(Tx.arr(dev.nxnative.android.R.array.arr_touch_mode)[i]); mg.addView(b); }
        mg.check(4000 + mode);
        mg.setOnCheckedChangeListener((g, id) -> { if (game != null) mode(ctx, game, id - 4000); else mode(ctx, id - 4000); setMode(id - 4000); });
        box.addView(mg);
        TextView preset = new TextView(ctx);
        preset.setText(Tx.s(dev.nxnative.android.R.string.touch_preset));
        box.addView(preset);
        RadioGroup layouts = new RadioGroup(ctx);
        layouts.setOrientation(RadioGroup.HORIZONTAL);
        String[] names = Tx.arr(dev.nxnative.android.R.array.touch_presets);
        for (int i = 0; i < names.length; i++) {
            RadioButton option = new RadioButton(ctx);
            option.setId(4200 + i);
            option.setText(names[i]);
            layouts.addView(option);
        }
        layouts.check(mobile ? 4201 : 4200);
        box.addView(layouts);
        LinearLayout camera = new LinearLayout(ctx);
        camera.setOrientation(LinearLayout.VERTICAL);
        TextView hint = new TextView(ctx), speed = new TextView(ctx);
        hint.setText(Tx.s(dev.nxnative.android.R.string.touch_mobile_hint));
        SeekBar gain = new SeekBar(ctx);
        gain.setMax(225); // 25-250%
        gain.setKeyProgressIncrement(5);
        gain.setProgress(sensitivity - 25);
        speed.setText(Tx.s(dev.nxnative.android.R.string.touch_look_speed, sensitivity));
        gain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                sensitivity = value + 25;
                speed.setText(Tx.s(dev.nxnative.android.R.string.touch_look_speed, sensitivity));
                prefs().edit().putInt("look_speed", sensitivity).apply();
                configureLook();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        camera.addView(hint);
        camera.addView(speed); camera.addView(gain);
        camera.setVisibility(mobile ? VISIBLE : GONE);
        box.addView(camera);
        TextView ol = new TextView(ctx), sl = new TextView(ctx);
        SeekBar os = new SeekBar(ctx), ss = new SeekBar(ctx);
        CheckBox hb = new CheckBox(ctx), lb = new CheckBox(ctx), tb = new CheckBox(ctx);
        os.setMax(90); os.setProgress(Math.round(opacity * 100) - 10);   // 10..100 %
        ss.setMax(90); ss.setProgress(Math.round(scale * 100) - 60);     // 60..150 %
        os.setKeyProgressIncrement(5); ss.setKeyProgressIncrement(5);   // the D-pad's left / right: 5 % a press
        hb.setText(Tx.s(dev.nxnative.android.R.string.game_vibrate_on_press)); hb.setChecked(haptics);
        lb.setText(Tx.s(dev.nxnative.android.R.string.game_show_the_log_over_the)); lb.setChecked(showLog(ctx, game));
        tb.setText(Tx.s(dev.nxnative.android.R.string.game_show_hide_button_top_centre)); tb.setChecked(button);
        tb.setOnCheckedChangeListener((b, v) -> setToggleButton(v));
        Runnable labels = () -> { ol.setText(Tx.s(dev.nxnative.android.R.string.game_opacity_pct, os.getProgress() + 10)); sl.setText(Tx.s(dev.nxnative.android.R.string.game_size_percent, ss.getProgress() + 60)); };
        labels.run();
        SeekBar.OnSeekBarChangeListener live = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) {
                labels.run();
                opacity = (os.getProgress() + 10) / 100f;
                float ns = (ss.getProgress() + 60) / 100f;
                if (ns != scale) { scale = ns; layout(getWidth(), getHeight()); }
                invalidate();
                save();
            }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        };
        os.setOnSeekBarChangeListener(live);
        ss.setOnSeekBarChangeListener(live);
        layouts.setOnCheckedChangeListener((group, id) -> {
            if (id < 0 || mobile == (id == 4201)) return;
            mobile = id == 4201;
            mobile(ctx, mobile);
            readStyle();
            os.setOnSeekBarChangeListener(null);
            ss.setOnSeekBarChangeListener(null);
            os.setProgress(Math.round(opacity * 100) - 10);
            ss.setProgress(Math.round(scale * 100) - 60);
            os.setOnSeekBarChangeListener(live);
            ss.setOnSeekBarChangeListener(live);
            labels.run();
            camera.setVisibility(mobile ? VISIBLE : GONE);
            relayout();
        });
        hb.setOnCheckedChangeListener((b, v) -> { haptics = v; save(); });
        lb.setOnCheckedChangeListener((b, v) -> lookBool(ctx, game, "log", v));
        android.widget.Button reset = new android.widget.Button(ctx);
        reset.setText(Tx.s(dev.nxnative.android.R.string.game_reset_the_controls));
        reset.setOnClickListener(v -> {
            os.setProgress(mobile ? 80 : 50); ss.setProgress(40); hb.setChecked(true); tb.setChecked(false);
            if (mobile) gain.setProgress(75);
        });
        box.addView(ol); box.addView(os); box.addView(sl); box.addView(ss); box.addView(hb); box.addView(lb); box.addView(tb); box.addView(reset);
        android.widget.Button ed = new android.widget.Button(ctx);   // the layout editor (runs onEditStart); the picture's position is in the panel's Picture rows (positionRows)
        ed.setText(Tx.s(dev.nxnative.android.R.string.game_edit_the_controls_layout));
        ed.setOnClickListener(v -> startEditLayout());
        box.addView(ed);
        if (padLabel != null) { padRows = new android.view.View[] {padLabel, mg, ol, os, sl, ss, hb, tb, reset, ed}; relayoutRows(); }   // all but the log's box (lb)
    }

    // The panel's Controls rows of a game with Touch input (controlRows): Virtual gamepad shows the on-screen controls' rows, Mouse the Mouse rows, Off neither; the log's box stays
    private android.view.View padLabel;
    private android.view.View[] padRows, mouseRows;
    private void relayoutRows() {
        if (padRows == null || mouseRows == null) return;
        boolean pad = touchInput == INPUT_PAD, mouse = touchInput == INPUT_MOUSE;
        for (android.view.View v : padRows) v.setVisibility(pad ? android.view.View.VISIBLE : android.view.View.GONE);
        for (android.view.View v : mouseRows) v.setVisibility(mouse ? android.view.View.VISIBLE : android.view.View.GONE);
    }

    /**
     * The look's rows outside a game: Settings › On-screen controls look (titleId null: the defaults of every game; the show / hide button has its own Settings row) and a
     * game's Game settings › On-screen controls look (titleId: the game's own values, written at the first change)
     */
    static void lookRows(Context c, LinearLayout box, String titleId) {
        TextView ol = new TextView(c), sl = new TextView(c);
        SeekBar os = new SeekBar(c), ss = new SeekBar(c);
        CheckBox hb = new CheckBox(c), lb = new CheckBox(c), tb = new CheckBox(c);
        os.setMax(90); os.setProgress(Math.round(opacity(c, titleId) * 100) - 10);   // 10..100 %
        ss.setMax(90); ss.setProgress(Math.round(scale(c, titleId) * 100) - 60);     // 60..150 %
        os.setKeyProgressIncrement(5); ss.setKeyProgressIncrement(5);
        hb.setText(Tx.s(dev.nxnative.android.R.string.game_vibrate_on_press)); hb.setChecked(haptics(c, titleId));
        lb.setText(Tx.s(dev.nxnative.android.R.string.game_show_the_log_over_the)); lb.setChecked(showLog(c, titleId));
        tb.setText(Tx.s(dev.nxnative.android.R.string.game_show_hide_button_top_centre)); tb.setChecked(toggleButton(c, titleId));
        Runnable labels = () -> { ol.setText(Tx.s(dev.nxnative.android.R.string.game_opacity_pct, os.getProgress() + 10)); sl.setText(Tx.s(dev.nxnative.android.R.string.game_size_percent, ss.getProgress() + 60)); };
        labels.run();
        Runnable save = () -> look(c, titleId, (os.getProgress() + 10) / 100f, (ss.getProgress() + 60) / 100f, hb.isChecked());
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { labels.run(); if (user) save.run(); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        };
        os.setOnSeekBarChangeListener(l); ss.setOnSeekBarChangeListener(l);
        hb.setOnCheckedChangeListener((b, v) -> save.run());
        lb.setOnCheckedChangeListener((b, v) -> lookBool(c, titleId, "log", v));
        tb.setOnCheckedChangeListener((b, v) -> lookBool(c, titleId, "button", v));
        box.addView(ol); box.addView(os); box.addView(sl); box.addView(ss); box.addView(hb); box.addView(lb);
        if (titleId != null) box.addView(tb);
    }

    /** Whether GameActivity keeps the newest log lines over the picture once the game draws (off by default): the game's own, else the main screen's */
    static boolean showLog(Context c, String titleId) { return OwnSetting.bool(store(c), "log", titleId, false); }

    private void save() { save(game); }
    private void save(String titleId) { look(getContext(), titleId, mobile, opacity, scale, haptics); }
}
