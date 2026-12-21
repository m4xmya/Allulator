package dev.nxnative.android;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.HapticFeedbackConstants;
import android.view.View;

import java.util.Locale;

/**
 * Draws the empty pillarbox/letterbox space around the fitted game picture in four selectable modes:
 * <ul>
 *   <li>{@link #MODE_BLACK}: classic pure black bars (centered).</li>
 *   <li>{@link #MODE_PATTERN}: centered picture framed by an Elden Ring obsidian-and-gold ornamental tapestry.</li>
 *   <li>{@link #MODE_RIGHT_GUIDE}: picture shifted flush right ({@code placeX = 1.0f}), merging both empty strips into
 *       one wide left panel holding interactive quick-action buttons, a settings guide, and an Elden Ring controls legend.</li>
 *   <li>{@link #MODE_RIGHT_STATS}: picture shifted flush right ({@code placeX = 1.0f}), turning the wide left dock into a
 *       live FPS, sparkline, GPU, CPU clocks, thermal, battery, and RAM telemetry dashboard.</li>
 * </ul>
 * Static chrome is rendered into a cached offscreen bitmap; live telemetry in Mode 2/3 draws lightweight overlays at 2 Hz.
 */
final class AspectFrameView extends View {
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

    private int mode = MODE_BLACK;
    private float picLeft, picTop, picRight, picBottom;
    private boolean hasRect;
    private Actions actions;

    // Offscreen cache for static background/artwork/chrome
    private Bitmap cache;
    private int cacheW, cacheH, cacheMode;
    private float cacheL, cacheT, cacheR, cacheB;
    private boolean cachePaused, cacheClean;

    // Live telemetry state (updated twice a second by GameActivity.fpsTick)
    private Overlay.Snapshot snap;
    private static final int HIST_LEN = 36;
    private final float[] fpsHist = new float[HIST_LEN];
    private int histCount, histHead;
    private float statsBodyTop;   // Y coordinate where live stats cards begin in MODE_RIGHT_STATS
    private float dockX0, dockX1; // content left/right bounds inside the left dock

    // Interactive quick-action button hit boxes (active in MODE_RIGHT_GUIDE & MODE_RIGHT_STATS)
    private static final int ACT_SETTINGS = 0, ACT_PAUSE = 1, ACT_HUD = 2, ACT_MODE = 3, ACT_COUNT = 4;
    private final RectF[] btnRects = new RectF[ACT_COUNT];
    private int flashBtn = -1;
    private final Runnable clearFlash = () -> { flashBtn = -1; invalidate(); };

    // Reusable drawing objects
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path sparkPath = new Path();
    private final Path sparkFill = new Path();
    private final RectF tmp = new RectF();
    private final Rect srcR = new Rect();
    private final Rect dstR = new Rect();
    private Bitmap rimBmp;

    // Guide icon entries (real bundled Elden Ring touch drawables)
    private static final int[] GUIDE_ICONS = {
        R.drawable.er_touch_attack, R.drawable.er_touch_heavy,
        R.drawable.er_touch_shield, R.drawable.er_touch_grace,
        R.drawable.er_touch_dodge,  R.drawable.er_touch_jump,
        R.drawable.er_touch_hand,   R.drawable.er_touch_potion,
        R.drawable.er_touch_target, R.drawable.er_touch_crouch,
        R.drawable.er_touch_map,    R.drawable.er_touch_menu,
    };
    private static final String[] GUIDE_KEYS = {
        "R", "ZR", "L", "ZL", "A", "B", "X", "Y", "R3", "L3", "−", "+"
    };
    private static final String[] GUIDE_LABELS = {
        "Attack", "Heavy", "Guard", "Skill", "Dodge", "Jump",
        "Use", "Flask", "Lock", "Crouch", "Map", "Menu"
    };
    private final Drawable[] guideDrawables = new Drawable[GUIDE_ICONS.length];

    // Palette matching Elden Native's gold-and-obsidian aesthetic
    private static final int COL_BG_DARK = 0xFF0B0907;
    private static final int COL_BG_MID  = 0xFF15110C;
    private static final int COL_BG_EDGE = 0xFF1B150E;
    private static final int COL_GOLD    = 0xFFD2AC62;
    private static final int COL_GOLD_HI = 0xFFF2D694;
    private static final int COL_GOLD_LO = 0xFF6B5327;
    private static final int COL_GOLD_DM = 0x44C8A252;
    private static final int COL_LATTICE = 0x1CC8A252;
    private static final int COL_CARD_BG = 0xCC18130D;
    private static final int COL_TEXT_HI = 0xFFF1E5CA;
    private static final int COL_TEXT_LO = 0xFFB8A887;
    private static final int COL_GREEN   = 0xFF66BB6A;
    private static final int COL_AMBER   = 0xFFFFCA28;
    private static final int COL_RED     = 0xFFEF5350;
    private static final int COL_BAR_BG  = 0x553A3022;

    AspectFrameView(Context c) {
        super(c);
        for (int i = 0; i < ACT_COUNT; i++) btnRects[i] = new RectF();
        for (int i = 0; i < GUIDE_ICONS.length; i++) {
            Drawable d = c.getDrawable(GUIDE_ICONS[i]);
            if (d != null) { d = d.mutate(); d.setFilterBitmap(true); }
            guideDrawables[i] = d;
        }
        try {
            rimBmp = BitmapFactory.decodeResource(c.getResources(), R.drawable.er_touch_rim);
        } catch (Throwable ignored) {}
        setWillNotDraw(false);
    }

    static int clampMode(int m) { return m < MODE_BLACK || m >= MODE_COUNT ? MODE_BLACK : m; }
    static boolean isRightDocked(int m) { return m == MODE_RIGHT_GUIDE || m == MODE_RIGHT_STATS; }

    void setActions(Actions a) { actions = a; invalidateCache(); }

    void setMode(int m) {
        int cm = clampMode(m);
        if (mode == cm) return;
        mode = cm;
        invalidateCache();
        setVisibility(mode == MODE_BLACK ? GONE : VISIBLE);
        invalidate();
    }

    int mode() { return mode; }

    /** A left dock is on screen: a docked mode, and a picture that leaves room for it (a full-width one does not). */
    boolean hasDock() { return isRightDocked(mode) && hasRect && picLeft >= 80 * getResources().getDisplayMetrics().density; }

    void setPictureRect(float x, float y, float w, float h) {
        float l = x, t = y, r = x + w, b = y + h;
        if (hasRect && Math.abs(l - picLeft) < 0.5f && Math.abs(t - picTop) < 0.5f
                && Math.abs(r - picRight) < 0.5f && Math.abs(b - picBottom) < 0.5f) return;
        picLeft = l; picTop = t; picRight = r; picBottom = b;
        hasRect = true;
        invalidateCache();
        invalidate();
    }

    void updateStats(Overlay.Snapshot s) {
        if (s == null) return;
        snap = s;
        if (s.fresh) {
            float shown = (s.fgState == 1 || s.fgState == 2) && s.dispFps > 0 ? s.dispFps : s.fps;
            fpsHist[histHead] = shown;
            histHead = (histHead + 1) % HIST_LEN;
            if (histCount < HIST_LEN) histCount++;
        }
        if (isRightDocked(mode)) invalidate();
    }

    void refreshState() {
        if (!isRightDocked(mode)) return;
        boolean paused = actions != null && actions.isPaused();
        boolean clean = actions != null && actions.isClean();
        if (paused != cachePaused || clean != cacheClean) {
            invalidateCache();
            invalidate();
        }
    }

    /** Called by TouchControls when a tap lands on a quick-action pill in the left dock without hitting a virtual control. */
    boolean handleGuideTap(float x, float y) {
        if (!isRightDocked(mode) || actions == null || !hasRect || x >= picLeft) return false;
        for (int i = 0; i < ACT_COUNT; i++) {
            if (btnRects[i].contains(x, y)) {
                flashBtn = i;
                removeCallbacks(clearFlash);
                postDelayed(clearFlash, 180);
                invalidate();
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                switch (i) {
                    case ACT_SETTINGS: actions.openSettings(); break;
                    case ACT_PAUSE:    actions.togglePause();  break;
                    case ACT_HUD:      actions.toggleClean();  break;
                    case ACT_MODE:     actions.cycleMode();    break;
                }
                return true;
            }
        }
        return false;
    }

    /** Whether (x, y) lies on one of the interactive quick-action pills in Mode 2 or Mode 3. */
    boolean isGuideButton(float x, float y) {
        if (!isRightDocked(mode) || !hasRect || x >= picLeft) return false;
        for (int i = 0; i < ACT_COUNT; i++) if (btnRects[i].contains(x, y)) return true;
        return false;
    }

    private void invalidateCache() { cacheMode = -1; }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(clearFlash);
        if (cache != null) { cache.recycle(); cache = null; }
    }

    @Override protected void onDraw(Canvas canvas) {
        if (mode == MODE_BLACK || !hasRect) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        boolean paused = actions != null && actions.isPaused();
        boolean clean = actions != null && actions.isClean();
        if (cache == null || cacheW != w || cacheH != h || cacheMode != mode
                || Math.abs(cacheL - picLeft) >= 0.5f || Math.abs(cacheT - picTop) >= 0.5f
                || Math.abs(cacheR - picRight) >= 0.5f || Math.abs(cacheB - picBottom) >= 0.5f
                || cachePaused != paused || cacheClean != clean) {
            rebuildCache(w, h, paused, clean);
        }
        if (cache != null) {
            p.reset();
            p.setFilterBitmap(false);
            canvas.drawBitmap(cache, 0, 0, p);
        }

        float dp = getResources().getDisplayMetrics().density;
        if (mode == MODE_RIGHT_GUIDE && snap != null && dockX1 > dockX0) {
            drawGuideMiniFooter(canvas, h, dp);
        } else if (mode == MODE_RIGHT_STATS && dockX1 > dockX0) {
            drawLiveStatsCards(canvas, h, dp);
        }

        // Subtle gold press highlight when a dock quick-button is tapped
        if (isRightDocked(mode) && flashBtn >= 0 && flashBtn < ACT_COUNT) {
            p.reset();
            p.setAntiAlias(true);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x55F2D694);
            canvas.drawRoundRect(btnRects[flashBtn], 7 * dp, 7 * dp, p);
        }
    }

    private void rebuildCache(int w, int h, boolean paused, boolean clean) {
        if (cache == null || cache.getWidth() != w || cache.getHeight() != h) {
            if (cache != null) cache.recycle();
            try {
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            } catch (OutOfMemoryError e) {
                cache = null;
                return;
            }
        } else {
            cache.eraseColor(Color.TRANSPARENT);
        }
        cacheW = w; cacheH = h; cacheMode = mode;
        cacheL = picLeft; cacheT = picTop; cacheR = picRight; cacheB = picBottom;
        cachePaused = paused; cacheClean = clean;
        for (int i = 0; i < ACT_COUNT; i++) btnRects[i].setEmpty();
        dockX0 = 0; dockX1 = 0; statsBodyTop = 0;

        Canvas c = new Canvas(cache);
        float dp = getResources().getDisplayMetrics().density;

        if (mode == MODE_PATTERN) {
            drawPatternMode(c, w, h, dp);
        } else if (mode == MODE_RIGHT_GUIDE) {
            drawRightGuideMode(c, w, h, dp, paused, clean);
        } else if (mode == MODE_RIGHT_STATS) {
            drawRightStatsChrome(c, w, h, dp, paused, clean);
        }
    }

    // ---- Shared Elden Ring background tapestry & gold frame primitives ----

    private void drawTapestryFill(Canvas c, float x0, float y0, float x1, float y1, float dp, boolean edgeOnRight) {
        if (x1 - x0 < 2 || y1 - y0 < 2) return;
        c.save();
        c.clipRect(x0, y0, x1, y1);

        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        int[] cols = edgeOnRight ? new int[]{COL_BG_DARK, COL_BG_MID, COL_BG_EDGE}
                                 : new int[]{COL_BG_EDGE, COL_BG_MID, COL_BG_DARK};
        p.setShader(new LinearGradient(x0, y0, x1, y0, cols, new float[]{0f, 0.65f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        float cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f;
        float rad = Math.max(x1 - x0, (y1 - y0) * 0.45f);
        p.setShader(new RadialGradient(cx, cy, Math.max(1f, rad),
                new int[]{0x22D2AC62, 0x0AD2AC62, 0x00000000}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        float step = 22f * dp;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.8f * dp));
        p.setColor(COL_LATTICE);
        float span = (x1 - x0) + (y1 - y0);
        for (float d = -y1 + y0; d < span; d += step) {
            c.drawLine(x0 + d, y0, x0 + d + (y1 - y0), y1, p);
            c.drawLine(x0 + d, y1, x0 + d + (y1 - y0), y0, p);
        }

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x28D2AC62);
        float knotStep = step * 2f;
        float kr = 1.6f * dp;
        for (float gy = y0 + step; gy < y1; gy += knotStep) {
            for (float gx = x0 + step; gx < x1; gx += knotStep) {
                drawDiamond(c, gx, gy, kr, p);
            }
        }

        p.setShader(new LinearGradient(x0, y0, x0, y1,
                new int[]{0x55000000, 0x00000000, 0x00000000, 0x66000000},
                new float[]{0f, 0.14f, 0.86f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x0, y0, x1, y1, p);
        p.setShader(null);

        c.restore();
    }

    private void drawGoldBorderEdge(Canvas c, float edgeX, float y0, float y1, float dp, boolean insideIsLeft) {
        float dir = insideIsLeft ? -1f : 1f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        float gw = 10f * dp;
        float gx0 = insideIsLeft ? edgeX - gw : edgeX;
        float gx1 = insideIsLeft ? edgeX : edgeX + gw;
        p.setShader(new LinearGradient(gx0, y0, gx1, y0,
                insideIsLeft ? new int[]{0x00D2AC62, 0x3AD2AC62} : new int[]{0x3AD2AC62, 0x00D2AC62},
                null, Shader.TileMode.CLAMP));
        c.drawRect(gx0, y0, gx1, y1, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.5f, 1.4f * dp));
        p.setColor(COL_GOLD);
        c.drawLine(edgeX + dir * 0.8f * dp, y0, edgeX + dir * 0.8f * dp, y1, p);

        p.setStrokeWidth(Math.max(1f, 0.8f * dp));
        p.setColor(COL_GOLD_LO);
        float innerX = edgeX + dir * 4.5f * dp;
        c.drawLine(innerX, y0 + 12 * dp, innerX, y1 - 12 * dp, p);

        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_GOLD_HI);
        drawDiamond(c, innerX, y0 + 12 * dp, 2.8f * dp, p);
        drawDiamond(c, innerX, (y0 + y1) * 0.5f, 3.4f * dp, p);
        drawDiamond(c, innerX, y1 - 12 * dp, 2.8f * dp, p);
    }

    private void drawDiamond(Canvas c, float cx, float cy, float r, Paint paint) {
        Path path = new Path();
        path.moveTo(cx, cy - r);
        path.lineTo(cx + r, cy);
        path.lineTo(cx, cy + r);
        path.lineTo(cx - r, cy);
        path.close();
        c.drawPath(path, paint);
    }

    private void drawFiligreeDivider(Canvas c, float x0, float x1, float y, float dp) {
        float cx = (x0 + x1) * 0.5f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.9f * dp));
        p.setShader(new LinearGradient(x0, y, x1, y,
                new int[]{0x00D2AC62, COL_GOLD, 0x00D2AC62}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(x0, y, x1, y, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_GOLD_HI);
        drawDiamond(c, cx, y, 2.6f * dp, p);
    }

    private void drawCardBox(Canvas c, float x0, float y0, float x1, float y1, float dp, boolean accent) {
        tmp.set(x0, y0, x1, y1);
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(accent ? 0xD81B150D : COL_CARD_BG);
        c.drawRoundRect(tmp, 7 * dp, 7 * dp, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.9f, (accent ? 1.0f : 0.75f) * dp));
        p.setColor(accent ? 0x88D2AC62 : COL_GOLD_DM);
        c.drawRoundRect(tmp, 7 * dp, 7 * dp, p);
    }

    private void drawProgressBar(Canvas c, float x0, float y, float w, float h, float frac, int fillCol, float dp) {
        float f = Math.max(0f, Math.min(1f, frac));
        float rad = h * 0.5f;
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(COL_BAR_BG);
        tmp.set(x0, y, x0 + w, y + h);
        c.drawRoundRect(tmp, rad, rad, p);
        if (f > 0.01f) {
            p.setColor(fillCol);
            tmp.set(x0, y, x0 + Math.max(h, w * f), y + h);
            c.drawRoundRect(tmp, rad, rad, p);
        }
    }

    // ---- MODE 1: Centered + Elden Ring Ornamental Borders ----

    private void drawPatternMode(Canvas c, int w, int h, float dp) {
        if (picLeft > 2) {
            drawTapestryFill(c, 0, 0, picLeft, h, dp, true);
            drawSideEmblem(c, 0, 0, picLeft, h, dp, R.drawable.er_touch_grace);
            drawGoldBorderEdge(c, picLeft, 0, h, dp, true);
        }
        if (w - picRight > 2) {
            drawTapestryFill(c, picRight, 0, w, h, dp, false);
            drawSideEmblem(c, picRight, 0, w, h, dp, R.drawable.er_touch_attack);
            drawGoldBorderEdge(c, picRight, 0, h, dp, false);
        }
        if (picTop > 2) {
            drawTapestryFill(c, picLeft, 0, picRight, picTop, dp, true);
            p.reset(); p.setColor(COL_GOLD); p.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
            c.drawLine(picLeft, picTop - 0.8f * dp, picRight, picTop - 0.8f * dp, p);
        }
        if (h - picBottom > 2) {
            drawTapestryFill(c, picLeft, picBottom, picRight, h, dp, true);
            p.reset(); p.setColor(COL_GOLD); p.setStrokeWidth(Math.max(1.2f, 1.2f * dp));
            c.drawLine(picLeft, picBottom + 0.8f * dp, picRight, picBottom + 0.8f * dp, p);
        }
    }

    private void drawSideEmblem(Canvas c, float x0, float y0, float x1, float y1, float dp, int emblemRes) {
        float sw = x1 - x0, sh = y1 - y0;
        if (sw < 28 * dp) return;
        float cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f;

        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 0.9f * dp));
        p.setShader(new LinearGradient(cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f,
                new int[]{0x00D2AC62, 0x55D2AC62, 0x88D2AC62, 0x55D2AC62, 0x00D2AC62},
                new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}, Shader.TileMode.CLAMP));
        c.drawLine(cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f, p);
        p.setShader(null);

        p.setStyle(Paint.Style.FILL);
        p.setColor(0x66D2AC62);
        drawDiamond(c, cx, y0 + sh * 0.22f, 3.2f * dp, p);
        drawDiamond(c, cx, y1 - sh * 0.22f, 3.2f * dp, p);

        float ringR = Math.min(sw * 0.36f, 38f * dp);
        if (rimBmp != null) {
            p.reset();
            p.setAntiAlias(true);
            p.setFilterBitmap(true);
            p.setAlpha(115);
            srcR.set(0, 0, rimBmp.getWidth(), rimBmp.getHeight());
            dstR.set(Math.round(cx - ringR), Math.round(cy - ringR), Math.round(cx + ringR), Math.round(cy + ringR));
            c.drawBitmap(rimBmp, srcR, dstR, p);
        } else {
            p.reset();
            p.setAntiAlias(true);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * dp);
            p.setColor(0x66D2AC62);
            c.drawCircle(cx, cy, ringR * 0.85f, p);
        }

        Drawable d = getContext().getDrawable(emblemRes);
        if (d != null) {
            d = d.mutate();
            d.setAlpha(110);
            int er = Math.round(ringR * 0.52f);
            d.setBounds(Math.round(cx - er), Math.round(cy - er), Math.round(cx + er), Math.round(cy + er));
            d.draw(c);
        }
    }

    // ---- Shared Left Dock Header + 2x2 Quick Action Buttons (used by Mode 2 & Mode 3) ----

    private float drawDockHeaderAndButtons(Canvas c, int h, float dp, String title, String subtitle, boolean paused, boolean clean) {
        if (picTop > 2) drawTapestryFill(c, picLeft, 0, picRight, picTop, dp, true);
        if (h - picBottom > 2) drawTapestryFill(c, picLeft, picBottom, picRight, h, dp, true);

        float dw = picLeft;
        if (dw < 24 * dp) return -1f;

        drawTapestryFill(c, 0, 0, dw, h, dp, true);
        drawGoldBorderEdge(c, dw, 0, h, dp, true);

        float padX = Math.max(8f * dp, Math.min(13f * dp, dw * 0.075f));
        dockX0 = padX;
        dockX1 = dw - padX - 4f * dp;
        float uw = dockX1 - dockX0;
        if (uw < 36 * dp) return -1f;

        float y = 8f * dp;
        float availH = h - 16f * dp;

        // Header
        float hdrH = Math.min(30f * dp, availH * 0.095f);
        Drawable grace = guideDrawables[3];
        float iconSz = Math.min(17f * dp, hdrH * 0.72f);
        if (grace != null) {
            int ix = Math.round(dockX0 + 1f * dp), iy = Math.round(y + (hdrH - iconSz) * 0.5f);
            grace.setAlpha(235);
            grace.setBounds(ix, iy, Math.round(ix + iconSz), Math.round(iy + iconSz));
            grace.draw(c);
        }
        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD_HI);
        float titleSp = Math.min(11f * dp, Math.max(8.2f * dp, uw * 0.092f));
        tp.setTextSize(titleSp);
        float tx = dockX0 + iconSz + 5f * dp;
        c.drawText(title, tx, y + hdrH * 0.46f, tp);

        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_LO);
        tp.setTextSize(titleSp * 0.65f);
        c.drawText(subtitle, tx, y + hdrH * 0.86f, tp);

        y += hdrH + 4f * dp;
        drawFiligreeDivider(c, dockX0, dockX1, y, dp);
        y += 6f * dp;

        // 2x2 Quick-Action Buttons
        float gap = 5f * dp;
        float btnW = (uw - gap) * 0.5f;
        float btnH = Math.min(26f * dp, Math.max(20f * dp, availH * 0.078f));
        String[] bLabels = {
            "⚙ Settings",
            paused ? "▶ Resume" : "⏸ Pause",
            clean ? "👁 Show" : "👁 Clean",
            "🖼 Mode"
        };
        for (int i = 0; i < ACT_COUNT; i++) {
            int col = i % 2, row = i / 2;
            float bx = dockX0 + col * (btnW + gap);
            float by = y + row * (btnH + gap);
            btnRects[i].set(bx, by, bx + btnW, by + btnH);
            drawQuickButton(c, btnRects[i], bLabels[i], i == ACT_SETTINGS, dp);
        }
        y += btnH * 2 + gap + 7f * dp;
        return y;
    }

    // ---- MODE 2: Flush-Right Game + Merged Left Interactive Guide Dock ----

    private void drawRightGuideMode(Canvas c, int w, int h, float dp, boolean paused, boolean clean) {
        float y = drawDockHeaderAndButtons(c, h, dp, "ELDEN GUIDE", "SHORTCUTS & CONTROLS", paused, clean);
        if (y < 0) return;
        float x0 = dockX0, x1 = dockX1, uw = x1 - x0;
        float botFooter = 24f * dp;
        float availH = h - 16f * dp;

        // Settings & Menu How-To Hint Card (explicitly LEFT aligned!)
        float hintH = Math.min(48f * dp, Math.max(38f * dp, availH * 0.14f));
        drawCardBox(c, x0, y, x1, y + hintH, dp, true);

        float hx = x0 + 6f * dp;
        float hs = Math.min(7.8f * dp, Math.max(6.5f * dp, uw * 0.064f));
        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD_HI);
        tp.setTextSize(hs);
        c.drawText("SETTINGS & MENU GUIDE", hx, y + hintH * 0.29f, tp);

        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(hs * 0.90f);
        c.drawText("• Tap ⚙ Settings or Back", hx, y + hintH * 0.59f, tp);
        tp.setColor(COL_TEXT_LO);
        c.drawText("• Swipe right edge / Home", hx, y + hintH * 0.85f, tp);

        y += hintH + 7f * dp;
        drawFiligreeDivider(c, x0, x1, y, dp);
        y += 5f * dp;

        // Controls Reference Grid (6 rows x 2 columns)
        float remH = (h - botFooter) - y;
        if (remH < 48 * dp) return;

        float secH = 11f * dp;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(Math.min(8.2f * dp, Math.max(6.8f * dp, uw * 0.066f)));
        c.drawText("CONTROLS", x0 + 2f * dp, y + secH * 0.78f, tp);
        y += secH + 3f * dp;

        remH = (h - botFooter) - y;
        int rows = 6;
        float gap = 4.5f * dp;
        float rowGap = 3.2f * dp;
        float rowH = Math.min(24f * dp, (remH - rowGap * (rows - 1)) / rows);
        if (rowH < 12 * dp) return;

        float colW = (uw - gap) * 0.5f;
        float ic = Math.min(rowH * 0.72f, 14f * dp);
        float keySz = Math.min(8.0f * dp, Math.max(6.2f * dp, rowH * 0.41f));
        float lblSz = Math.min(7.6f * dp, Math.max(6.0f * dp, colW * 0.135f));

        for (int i = 0; i < GUIDE_KEYS.length; i++) {
            int col = i % 2, row = i / 2;
            float rx = x0 + col * (colW + gap);
            float ry = y + row * (rowH + rowGap);

            drawCardBox(c, rx, ry, rx + colW, ry + rowH, dp, false);

            Drawable d = guideDrawables[i];
            float ix = rx + 3.5f * dp;
            float iy = ry + (rowH - ic) * 0.5f;
            if (d != null) {
                d.setAlpha(225);
                d.setBounds(Math.round(ix), Math.round(iy), Math.round(ix + ic), Math.round(iy + ic));
                d.draw(c);
            }

            float textX = ix + ic + 4f * dp;
            float baseY = ry + rowH * 0.5f;
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setTextSize(keySz);
            tp.setColor(COL_GOLD_HI);
            c.drawText(GUIDE_KEYS[i], textX, baseY - 0.5f * dp, tp);

            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            tp.setTextSize(lblSz);
            tp.setColor(COL_TEXT_HI);
            c.drawText(GUIDE_LABELS[i], textX, baseY + lblSz * 0.92f, tp);
        }
    }

    /** Clean live 1-line status strip at the bottom of Mode 2 (replaces clipped Vulkan bottom-left bar). */
    private void drawGuideMiniFooter(Canvas c, int h, float dp) {
        Overlay.Snapshot s = snap;
        float y = h - 18f * dp;
        float x0 = dockX0, x1 = dockX1;
        drawFiligreeDivider(c, x0, x1, y - 3f * dp, dp);

        int dotCol = throttleColor(s.throttleLevel);
        p.reset(); p.setAntiAlias(true); p.setStyle(Paint.Style.FILL); p.setColor(dotCol);
        float dr = 3.2f * dp;
        c.drawCircle(x0 + dr + 1f * dp, y + 7f * dp, dr, p);

        StringBuilder sb = new StringBuilder();
        if (s.fresh) {
            if ((s.fgState == 1 || s.fgState == 2) && s.dispFps > 0)
                sb.append(String.format(Locale.ROOT, "%.0f→%.0f fps", s.fps, s.dispFps));
            else
                sb.append(String.format(Locale.ROOT, "%.0f fps", s.fps));
            if (s.gpuMs >= 0) sb.append(String.format(Locale.ROOT, " · GPU %.0fms", s.gpuMs));
        } else {
            sb.append("-- fps");
        }
        if (!Float.isNaN(s.batTemp)) sb.append(String.format(Locale.ROOT, " · %.0f°C", s.batTemp));

        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(Math.min(7.8f * dp, (x1 - x0) * 0.066f));
        c.drawText(sb.toString(), x0 + dr * 2 + 5f * dp, y + 9.5f * dp, tp);
    }

    // ---- MODE 3: Flush-Right Game + Merged Left Live Telemetry Dashboard ----

    private void drawRightStatsChrome(Canvas c, int w, int h, float dp, boolean paused, boolean clean) {
        float y = drawDockHeaderAndButtons(c, h, dp, "ELDEN STATS", "LIVE TELEMETRY", paused, clean);
        if (y < 0) return;
        statsBodyTop = y;
    }

    private void drawLiveStatsCards(Canvas c, int h, float dp) {
        if (statsBodyTop <= 0) return;
        float x0 = dockX0, x1 = dockX1;
        float y = statsBodyTop;
        float botPad = 7f * dp;
        float rem = (h - botPad) - y;
        if (rem < 110 * dp) return;

        Overlay.Snapshot s = snap;
        float gap = 5f * dp;
        // 4 pro telemetry cards:
        // 1. FPS + Frame Time + Live Sparkline (29%)
        // 2. Multi-Sensor Thermals: CPU / GPU / SKIN / BATT + DDR (27%)
        // 3. GPU & CPU Clocks (24%)
        // 4. Battery Power (%, W, V) & Memory (App, RAM) (20%)
        float avail = rem - gap * 3;
        float hFps  = avail * 0.29f;
        float hThm  = avail * 0.27f;
        float hClk  = avail * 0.24f;
        float hPwr  = avail * 0.20f;
        float px = x0 + 6.5f * dp, pr = x1 - 6.5f * dp, innerW = pr - px;

        // ---- CARD 1: HERO FPS + LIVE SPARKLINE ----
        drawCardBox(c, x0, y, x1, y + hFps, dp, true);
        tp.reset();
        tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        c.drawText("PERFORMANCE", px, y + 10f * dp, tp);

        int thCol = s != null ? throttleColor(s.throttleLevel) : Color.GRAY;
        String thLbl = s == null ? "..." : s.throttleLevel == 0 ? "COOL" : s.throttleLevel == 1 ? "WARM" : s.throttleLevel == 2 ? "THROTTLED" : "LIVE";
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(thCol);
        tp.setTextSize(6.6f * dp);
        c.drawText("● " + thLbl, pr, y + 10f * dp, tp);

        String fpsMain = "--";
        String fpsSub = "waiting...";
        int fpsCol = COL_GOLD_HI;
        if (s != null && s.fresh) {
            boolean fg = (s.fgState == 1 || s.fgState == 2) && s.dispFps > 0;
            fpsMain = fg ? String.format(Locale.ROOT, "%.0f→%.0f", s.fps, s.dispFps)
                         : String.format(Locale.ROOT, "%.0f", s.fps);
            fpsSub = String.format(Locale.ROOT, "%.1f ms%s", s.frameMs, fg ? " · " + s.fgName : "");
            fpsCol = s.fps >= 28.5f ? COL_GREEN : s.fps >= 22f ? COL_AMBER : COL_RED;
        }
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(fpsCol);
        float heroSz = Math.min(18f * dp, hFps * 0.28f);
        tp.setTextSize(heroSz);
        float heroBaseY = y + 11.5f * dp + heroSz;
        c.drawText(fpsMain, px, heroBaseY, tp);

        float numW = tp.measureText(fpsMain);
        tp.setTextSize(7.6f * dp);
        tp.setColor(COL_TEXT_LO);
        c.drawText(" FPS", px + numW, heroBaseY - 0.8f * dp, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(7.4f * dp);
        c.drawText(fpsSub, pr, heroBaseY - 0.8f * dp, tp);

        float gTop = heroBaseY + 4f * dp;
        float gBot = y + hFps - 5f * dp;
        if (gBot - gTop >= 10f * dp) drawSparkline(c, px, gTop, pr, gBot, dp);
        y += hFps + gap;

        // ---- CARD 2: PRO MULTI-SENSOR THERMAL MATRIX (CPU / GPU / SKIN / BATT + DDR) ----
        drawCardBox(c, x0, y, x1, y + hThm, dp, true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        c.drawText("THERMALS", px, y + 10f * dp, tp);

        if (s != null && !Float.isNaN(s.ddrTempC)) {
            tp.setTextAlign(Paint.Align.RIGHT);
            tp.setColor(tempColor(s.ddrTempC, 75f, 88f));
            tp.setTextSize(6.6f * dp);
            c.drawText(String.format(Locale.ROOT, "DDR %.0f°C", s.ddrTempC), pr, y + 10f * dp, tp);
        }

        float tTop = y + 13.5f * dp;
        float tBot = y + hThm - 5f * dp;
        float tGapX = 4.5f * dp, tGapY = 4f * dp;
        float tCellW = (innerW - tGapX) * 0.5f;
        float tCellH = (tBot - tTop - tGapY) * 0.5f;
        drawTempCell(c, px,                tTop,                tCellW, tCellH, "CPU",  s != null ? s.cpuTempC  : Float.NaN, 75f, 88f, 100f, dp);
        drawTempCell(c, px + tCellW + tGapX, tTop,              tCellW, tCellH, "GPU",  s != null ? s.gpuTempC  : Float.NaN, 75f, 90f, 105f, dp);
        drawTempCell(c, px,                tTop + tCellH + tGapY, tCellW, tCellH, "BODY", s != null ? s.skinTempC : Float.NaN, 38f, 42f, 50f,  dp);
        drawTempCell(c, px + tCellW + tGapX, tTop + tCellH + tGapY, tCellW, tCellH, "BATT", s != null ? s.batTemp : Float.NaN, 37f, 41f, 50f,  dp);
        y += hThm + gap;

        // ---- CARD 3: GPU TIME & CPU CLOCK CAPS ----
        drawCardBox(c, x0, y, x1, y + hClk, dp, false);
        float cRowH = (hClk - 8f * dp) / 3f;
        float cy = y + 4.5f * dp;

        // Row 1: GPU Frame Time
        float gpuMs = (s != null && s.fresh && s.gpuMs >= 0) ? s.gpuMs : -1f;
        int gpuCol = gpuMs < 0 ? COL_TEXT_LO : gpuMs <= 22f ? COL_GREEN : gpuMs <= 30f ? COL_AMBER : COL_RED;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        c.drawText("GPU", px, cy + 7.5f * dp, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(gpuCol);
        tp.setTextSize(7.4f * dp);
        c.drawText(gpuMs >= 0 ? String.format(Locale.ROOT, "%.1f ms", gpuMs) : "-- ms", pr, cy + 7.5f * dp, tp);
        drawProgressBar(c, px, cy + 10.5f * dp, innerW, 3.2f * dp, gpuMs >= 0 ? gpuMs / 33.3f : 0f, gpuCol, dp);

        // Row 2 & 3: CPU Mid & Prime Clusters
        for (int i = 0; i < 2; i++) {
            float ry = cy + (i + 1) * cRowH;
            boolean ok = s != null && i < s.cpuCapGHz.length;
            float cap = ok ? s.cpuCapGHz[i] : 0f;
            float max = ok ? Math.max(0.1f, s.cpuMaxGHz[i]) : 1f;
            float ratio = ok ? cap / max : 0f;
            int cCol = !ok ? COL_TEXT_LO : ratio >= 0.85f ? COL_GREEN : ratio >= 0.65f ? COL_AMBER : COL_RED;
            tp.setTextAlign(Paint.Align.LEFT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
            tp.setColor(COL_TEXT_HI);
            tp.setTextSize(6.8f * dp);
            c.drawText(i == 0 ? "CPU Mid" : "CPU Prime", px, ry + 7.5f * dp, tp);
            tp.setTextAlign(Paint.Align.RIGHT);
            tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
            tp.setColor(cCol);
            c.drawText(ok ? String.format(Locale.ROOT, "%.1f/%.1f GHz", cap, max) : "-- GHz", pr, ry + 7.5f * dp, tp);
            drawProgressBar(c, px, ry + 10.5f * dp, innerW, 3.2f * dp, ratio, cCol, dp);
        }
        y += hClk + gap;

        // ---- CARD 4: BATTERY LEVEL/POWER & MEMORY ----
        drawCardBox(c, x0, y, x1, y + hPwr, dp, false);
        float pRowH = (hPwr - 8f * dp) * 0.5f;
        float py = y + 4.5f * dp;

        // Row 1: Battery % + Watts/Volts
        int bLvl = s != null ? s.batLevel : -1;
        int bCol = bLvl < 0 ? COL_TEXT_LO : bLvl > 30 ? COL_GREEN : bLvl > 15 ? COL_AMBER : COL_RED;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_GOLD);
        tp.setTextSize(6.8f * dp);
        String batLeft = bLvl >= 0 ? ("BAT " + bLvl + (s.charging ? "% ⚡" : "%")) : "BAT --";
        c.drawText(batLeft, px, py + 7.5f * dp, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(6.8f * dp);
        String pwrRight = "";
        if (s != null && !Float.isNaN(s.batWatts)) pwrRight = String.format(Locale.ROOT, "%.1f W", s.batWatts);
        else if (s != null && !Float.isNaN(s.batVolts)) pwrRight = String.format(Locale.ROOT, "%.2f V", s.batVolts);
        else if (s != null && s.driverName != null) pwrRight = ellipsize(s.driverName, tp, innerW * 0.58f);
        c.drawText(pwrRight, pr, py + 7.5f * dp, tp);
        drawProgressBar(c, px, py + 10.5f * dp, innerW, 3.2f * dp, bLvl >= 0 ? bLvl / 100f : 0f, bCol, dp);

        // Row 2: Memory (App + System RAM)
        float my = py + pRowH;
        float memFrac = 0f;
        String appStr = "App --", ramStr = "RAM --";
        if (s != null && s.memTotal > 0) {
            long used = Math.max(0, s.memTotal - s.memAvail);
            memFrac = (float) used / (float) s.memTotal;
            appStr = MemText.app(s.rss);
            ramStr = MemText.system(s.memTotal, s.memAvail);
        }
        int ramCol = (s != null && s.memLow) ? COL_RED : memFrac > 0.85f ? COL_AMBER : COL_GOLD;
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL));
        tp.setColor(COL_TEXT_HI);
        tp.setTextSize(6.7f * dp);
        c.drawText(appStr, px, my + 7.5f * dp, tp);
        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(COL_TEXT_LO);
        c.drawText(ramStr, pr, my + 7.5f * dp, tp);
        drawProgressBar(c, px, my + 10.5f * dp, innerW, 3.2f * dp, memFrac, ramCol, dp);
    }

    private void drawTempCell(Canvas c, float x, float y, float w, float h, String name, float tempC, float warnC, float hotC, float maxC, float dp) {
        tmp.set(x, y, x + w, y + h);
        p.reset(); p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x88100C08);
        c.drawRoundRect(tmp, 5 * dp, 5 * dp, p);
        int col = Float.isNaN(tempC) ? COL_TEXT_LO : tempColor(tempC, warnC, hotC);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.75f, 0.7f * dp));
        p.setColor((col & 0x00FFFFFF) | 0x55000000);
        c.drawRoundRect(tmp, 5 * dp, 5 * dp, p);

        tp.reset(); tp.setAntiAlias(true);
        tp.setTextAlign(Paint.Align.LEFT);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setColor(COL_TEXT_LO);
        tp.setTextSize(Math.min(6.8f * dp, h * 0.34f));
        c.drawText(name, x + 4.5f * dp, y + h * 0.44f, tp);

        tp.setTextAlign(Paint.Align.RIGHT);
        tp.setColor(col);
        tp.setTextSize(Math.min(9.2f * dp, h * 0.46f));
        String val = Float.isNaN(tempC) ? "--" : String.format(Locale.ROOT, "%.0f°", tempC);
        c.drawText(val, x + w - 4f * dp, y + h * 0.50f, tp);

        float frac = Float.isNaN(tempC) ? 0f : (tempC - 20f) / Math.max(10f, maxC - 20f);
        drawProgressBar(c, x + 4f * dp, y + h - 5.5f * dp, w - 8f * dp, 2.8f * dp, frac, col, dp);
    }

    private static int tempColor(float t, float warn, float hot) {
        return t < warn ? COL_GREEN : t < hot ? COL_AMBER : COL_RED;
    }

    private void drawSparkline(Canvas c, float x0, float y0, float x1, float y1, float dp) {
        float w = x1 - x0, h = y1 - y0;
        // Subtle chart frame
        p.reset(); p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x55080604);
        tmp.set(x0, y0, x1, y1);
        c.drawRoundRect(tmp, 4 * dp, 4 * dp, p);

        // Reference line at 30 FPS (scale 0..60 FPS if max > 35 else 0..40 FPS)
        float maxFps = 40f;
        for (int i = 0; i < histCount; i++) if (fpsHist[i] > 35f) { maxFps = 65f; break; }
        float refY = y1 - (30f / maxFps) * h;
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(0.8f, 0.7f * dp));
        p.setColor(0x44D2AC62);
        c.drawLine(x0 + 2 * dp, refY, x1 - 2 * dp, refY, p);

        if (histCount < 2) return;
        sparkPath.reset();
        sparkFill.reset();
        int start = (histHead - histCount + HIST_LEN) % HIST_LEN;
        float stepX = w / (float) (HIST_LEN - 1);
        float offsetX = x0 + (HIST_LEN - histCount) * stepX;

        for (int i = 0; i < histCount; i++) {
            float v = Math.max(0f, Math.min(maxFps, fpsHist[(start + i) % HIST_LEN]));
            float px = offsetX + i * stepX;
            float py = y1 - (v / maxFps) * (h - 3 * dp) - 1.5f * dp;
            if (i == 0) {
                sparkPath.moveTo(px, py);
                sparkFill.moveTo(px, y1);
                sparkFill.lineTo(px, py);
            } else {
                sparkPath.lineTo(px, py);
                sparkFill.lineTo(px, py);
            }
            if (i == histCount - 1) {
                sparkFill.lineTo(px, y1);
                sparkFill.close();
            }
        }

        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(x0, y0, x0, y1,
                new int[]{0x55D2AC62, 0x05D2AC62}, null, Shader.TileMode.CLAMP));
        c.drawPath(sparkFill, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1.3f, 1.3f * dp));
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(COL_GOLD_HI);
        c.drawPath(sparkPath, p);
    }

    private static int throttleColor(int lv) {
        return lv == 0 ? COL_GREEN : lv == 1 ? COL_AMBER : lv == 2 ? COL_RED : Color.GRAY;
    }

    private static String ellipsize(String s, Paint paint, float maxW) {
        if (s == null || paint.measureText(s) <= maxW) return s == null ? "" : s;
        int n = paint.breakText(s, true, Math.max(1f, maxW - paint.measureText("…")), null);
        return n <= 0 ? "" : s.substring(0, n) + "…";
    }

    private void drawQuickButton(Canvas c, RectF box, String label, boolean accent, float dp) {
        p.reset();
        p.setAntiAlias(true);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(box.left, box.top, box.left, box.bottom,
                accent ? new int[]{0xEE342815, 0xEE221A0E} : new int[]{0xDD221C14, 0xDD15110C},
                null, Shader.TileMode.CLAMP));
        c.drawRoundRect(box, 7 * dp, 7 * dp, p);
        p.setShader(null);

        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, (accent ? 1.25f : 0.85f) * dp));
        p.setColor(accent ? COL_GOLD_HI : COL_GOLD);
        c.drawRoundRect(box, 7 * dp, 7 * dp, p);

        tp.reset();
        tp.setAntiAlias(true);
        tp.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        tp.setTextAlign(Paint.Align.CENTER);
        tp.setColor(accent ? COL_GOLD_HI : COL_TEXT_HI);
        float ts = Math.min(9.0f * dp, Math.max(7.0f * dp, box.width() * 0.145f));
        tp.setTextSize(ts);
        Paint.FontMetrics fm = tp.getFontMetrics();
        float cy = box.centerY() - (fm.ascent + fm.descent) * 0.5f;
        c.drawText(label, box.centerX(), cy, tp);
    }
}
