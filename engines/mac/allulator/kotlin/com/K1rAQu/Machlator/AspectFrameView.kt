package com.K1rAQu.Machlator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.View
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Draws the empty pillarbox/letterbox space around the fitted game picture in four selectable modes:
 *  - [MODE_BLACK]: classic pure black bars (centered).
 *  - [MODE_PATTERN]: centered picture framed by a sleek Machlator obsidian-and-accent lattice with the game's icon emblem.
 *  - [MODE_RIGHT_GUIDE]: picture shifted flush right, merging both empty strips into one wide left dock holding
 *    interactive quick-action buttons, a settings guide, a gamepad controls legend, and a compact live status bar.
 *  - [MODE_RIGHT_STATS]: picture shifted flush right, turning the wide left dock into a live FPS + sparkline,
 *    multi-sensor thermal matrix (CPU/GPU/BODY/BATT/DDR), GPU load & CPU cluster clocks, battery power, and RAM dashboard.
 *
 * Static chrome is rendered into a cached offscreen bitmap; live telemetry in Mode 2/3 draws lightweight overlays at ~2 Hz.
 */
class AspectFrameView(ctx: Context) : View(ctx) {

    interface Actions {
        fun openSettings()
        fun togglePause()
        fun toggleClean()
        fun cycleMode()
        fun isPaused(): Boolean
        fun isClean(): Boolean
    }

    data class TelemetrySnapshot(
        val fresh: Boolean = false,
        val fps: Float = 0f,
        val dispFps: Float = 0f,
        val frameMs: Float = 0f,
        val fgActive: Boolean = false,
        val fgName: String = "",
        val gpuLoadPct: Int = -1,
        val cpuLoadPct: Int = -1,
        val topThreadPct: Int = -1,
        val cpuTempC: Float = Float.NaN,
        val gpuTempC: Float = Float.NaN,
        val ddrTempC: Float = Float.NaN,
        val skinTempC: Float = Float.NaN,
        val batTempC: Float = Float.NaN,
        val batLevel: Int = -1,
        val charging: Boolean = false,
        val batWatts: Float = Float.NaN,
        val batVolts: Float = Float.NaN,
        val rssBytes: Long = 0L,
        val memTotalBytes: Long = 0L,
        val memAvailBytes: Long = 0L,
        val memLow: Boolean = false,
        val throttleLevel: Int = -1,
        val cpuCapGHz: FloatArray = FloatArray(0),
        val cpuMaxGHz: FloatArray = FloatArray(0),
        val driverName: String = "",
    )

    private var mode = MODE_BLACK
    private var picLeft = 0f
    private var picTop = 0f
    private var picRight = 0f
    private var picBottom = 0f
    private var hasRect = false
    private var safeInsetLeft = 0f
    private var actions: Actions? = null
    private var gameTitle = "MACHLATOR"
    private var gameIcon: Bitmap? = null

    // Offscreen cache for static background/artwork/chrome
    private var cache: Bitmap? = null
    private var cacheW = 0
    private var cacheH = 0
    private var cacheMode = -1
    private var cacheL = 0f
    private var cacheT = 0f
    private var cacheR = 0f
    private var cacheB = 0f
    private var cacheSafeL = 0f
    private var cachePaused = false
    private var cacheClean = false

    // Live telemetry state (updated ~2 Hz from GameActivity)
    private var snap: TelemetrySnapshot? = null
    private val fpsHist = FloatArray(HIST_LEN)
    private var histCount = 0
    private var histHead = 0
    private var statsBodyTop = 0f
    private var dockX0 = 0f
    private var dockX1 = 0f

    // Interactive quick-action button hit boxes (active in MODE_RIGHT_GUIDE & MODE_RIGHT_STATS)
    private val btnRects = Array(ACT_COUNT) { RectF() }
    private var flashBtn = -1
    private val clearFlash = Runnable { flashBtn = -1; invalidate() }

    // Reusable drawing objects
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sparkPath = Path()
    private val sparkFill = Path()
    private val diamondPath = Path()
    private val tmp = RectF()
    private val srcR = Rect()
    private val dstR = Rect()

    init {
        setWillNotDraw(false)
        visibility = GONE
    }

    /** A left dock is on screen: a docked mode, and a picture that leaves room for it (a full-width one does not). */
    fun hasDock(): Boolean = isRightDocked(mode) && hasRect && picLeft >= 80f * resources.displayMetrics.density

    fun setActions(a: Actions?) {
        actions = a
        invalidateCache()
    }

    fun setGameBranding(name: String, icon: Bitmap?) {
        // Shorten verbose edition suffixes so the dock header stays crisp and untruncated.
        val shortName = name.trim()
            .replace(Regex("\\s*(Ultimate(\\s+Edition)?|Director's Cut|Definitive Edition|Complete Edition).*$", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { name.trim().ifEmpty { "MACHLATOR" } }
        if (shortName == gameTitle && icon === gameIcon) return
        gameTitle = shortName
        gameIcon = icon
        invalidateCache()
        invalidate()
    }

    fun setSafeInsetLeft(px: Float) {
        val v = px.coerceAtLeast(0f)
        if (abs(v - safeInsetLeft) < 0.5f) return
        safeInsetLeft = v
        invalidateCache()
        invalidate()
    }

    fun setMode(m: Int) {
        val cm = clampMode(m)
        if (mode == cm) return
        mode = cm
        invalidateCache()
        visibility = if (mode == MODE_BLACK) GONE else VISIBLE
        invalidate()
    }

    fun mode(): Int = mode

    fun setPictureRect(x: Float, y: Float, w: Float, h: Float) {
        val l = x
        val t = y
        val r = x + w
        val b = y + h
        if (hasRect && abs(l - picLeft) < 0.5f && abs(t - picTop) < 0.5f &&
            abs(r - picRight) < 0.5f && abs(b - picBottom) < 0.5f
        ) return
        picLeft = l
        picTop = t
        picRight = r
        picBottom = b
        hasRect = true
        invalidateCache()
        invalidate()
    }

    fun updateStats(s: TelemetrySnapshot) {
        snap = s
        if (s.fresh) {
            val shown = if (s.fgActive && s.dispFps > 0f) s.dispFps else s.fps
            fpsHist[histHead] = shown
            histHead = (histHead + 1) % HIST_LEN
            if (histCount < HIST_LEN) histCount++
        }
        if (isRightDocked(mode)) invalidate()
    }

    fun refreshState() {
        if (!isRightDocked(mode)) return
        val paused = actions?.isPaused() == true
        val clean = actions?.isClean() == true
        if (paused != cachePaused || clean != cacheClean) {
            invalidateCache()
            invalidate()
        }
    }

    /** Whether (x, y) lies on one of the interactive quick-action pills in Mode 2 or Mode 3. */
    fun isGuideButton(x: Float, y: Float): Boolean {
        if (!isRightDocked(mode) || !hasRect || x >= picLeft) return false
        for (i in 0 until ACT_COUNT) if (btnRects[i].contains(x, y)) return true
        return false
    }

    /** Handles a tap on one of the 4 quick-action buttons in the merged left dock. */
    fun handleGuideTap(x: Float, y: Float): Boolean {
        val a = actions ?: return false
        if (!isRightDocked(mode) || !hasRect || x >= picLeft) return false
        for (i in 0 until ACT_COUNT) {
            if (btnRects[i].contains(x, y)) {
                flashBtn = i
                removeCallbacks(clearFlash)
                postDelayed(clearFlash, 180L)
                invalidate()
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                when (i) {
                    ACT_SETTINGS -> a.openSettings()
                    ACT_PAUSE -> a.togglePause()
                    ACT_HUD -> a.toggleClean()
                    ACT_MODE -> a.cycleMode()
                }
                return true
            }
        }
        return false
    }

    private fun invalidateCache() {
        cacheMode = -1
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(clearFlash)
        cache?.recycle()
        cache = null
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == MODE_BLACK || !hasRect) return
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        val paused = actions?.isPaused() == true
        val clean = actions?.isClean() == true
        if (cache == null || cacheW != w || cacheH != h || cacheMode != mode ||
            abs(cacheL - picLeft) >= 0.5f || abs(cacheT - picTop) >= 0.5f ||
            abs(cacheR - picRight) >= 0.5f || abs(cacheB - picBottom) >= 0.5f ||
            abs(cacheSafeL - safeInsetLeft) >= 0.5f ||
            cachePaused != paused || cacheClean != clean
        ) {
            rebuildCache(w, h, paused, clean)
        }
        cache?.let { bmp ->
            p.reset()
            p.isFilterBitmap = false
            canvas.drawBitmap(bmp, 0f, 0f, p)
        }

        val dp = resources.displayMetrics.density
        if (mode == MODE_RIGHT_GUIDE && snap != null && dockX1 > dockX0) {
            drawGuideMiniFooter(canvas, h, dp)
        } else if (mode == MODE_RIGHT_STATS && dockX1 > dockX0) {
            drawLiveStatsCards(canvas, h, dp)
        }

        if (isRightDocked(mode) && flashBtn in 0 until ACT_COUNT) {
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.FILL
            p.color = 0x55E02432
            canvas.drawRoundRect(btnRects[flashBtn], 7f * dp, 7f * dp, p)
        }
    }

    private fun rebuildCache(w: Int, h: Int, paused: Boolean, clean: Boolean) {
        if (cache == null || cache!!.width != w || cache!!.height != h) {
            cache?.recycle()
            cache = try {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                null
            }
            if (cache == null) return
        } else {
            cache!!.eraseColor(Color.TRANSPARENT)
        }
        cacheW = w
        cacheH = h
        cacheMode = mode
        cacheL = picLeft
        cacheT = picTop
        cacheR = picRight
        cacheB = picBottom
        cacheSafeL = safeInsetLeft
        cachePaused = paused
        cacheClean = clean
        for (i in 0 until ACT_COUNT) btnRects[i].setEmpty()
        dockX0 = 0f
        dockX1 = 0f
        statsBodyTop = 0f

        val c = Canvas(cache!!)
        val dp = resources.displayMetrics.density
        when (mode) {
            MODE_PATTERN -> drawPatternMode(c, w, h, dp)
            MODE_RIGHT_GUIDE -> drawRightGuideMode(c, h, dp, paused, clean)
            MODE_RIGHT_STATS -> drawRightStatsChrome(c, h, dp, paused, clean)
        }
    }

    // ---- Shared obsidian-indigo tapestry & accent frame primitives ----

    private fun drawTapestryFill(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, dp: Float, edgeOnRight: Boolean) {
        if (x1 - x0 < 2f || y1 - y0 < 2f) return
        c.save()
        c.clipRect(x0, y0, x1, y1)

        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        val cols = if (edgeOnRight) intArrayOf(COL_BG_DARK, COL_BG_MID, COL_BG_EDGE)
        else intArrayOf(COL_BG_EDGE, COL_BG_MID, COL_BG_DARK)
        p.shader = LinearGradient(x0, y0, x1, y0, cols, floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(x0, y0, x1, y1, p)
        p.shader = null

        val cx = (x0 + x1) * 0.5f
        val cy = (y0 + y1) * 0.5f
        val rad = max(x1 - x0, (y1 - y0) * 0.48f)
        p.shader = RadialGradient(
            cx, cy, max(1f, rad),
            intArrayOf(0x28D92332, 0x0E8C1420, 0x00000000),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(x0, y0, x1, y1, p)
        p.shader = null

        val step = 22f * dp
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1f, 0.8f * dp)
        p.color = COL_LATTICE
        val span = (x1 - x0) + (y1 - y0)
        var d = -(y1 - y0)
        while (d < span) {
            c.drawLine(x0 + d, y0, x0 + d + (y1 - y0), y1, p)
            c.drawLine(x0 + d, y1, x0 + d + (y1 - y0), y0, p)
            d += step
        }

        p.style = Paint.Style.FILL
        p.color = 0x2AE02432
        val knotStep = step * 2f
        val kr = 1.6f * dp
        var gy = y0 + step
        while (gy < y1) {
            var gx = x0 + step
            while (gx < x1) {
                drawDiamond(c, gx, gy, kr, p)
                gx += knotStep
            }
            gy += knotStep
        }

        p.shader = LinearGradient(
            x0, y0, x0, y1,
            intArrayOf(0x66000000, 0x00000000, 0x00000000, 0x77000000),
            floatArrayOf(0f, 0.14f, 0.86f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(x0, y0, x1, y1, p)
        p.shader = null

        c.restore()
    }

    private fun drawAccentBorderEdge(c: Canvas, edgeX: Float, y0: Float, y1: Float, dp: Float, insideIsLeft: Boolean) {
        val dir = if (insideIsLeft) -1f else 1f
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        val gw = 10f * dp
        val gx0 = if (insideIsLeft) edgeX - gw else edgeX
        val gx1 = if (insideIsLeft) edgeX else edgeX + gw
        p.shader = LinearGradient(
            gx0, y0, gx1, y0,
            if (insideIsLeft) intArrayOf(0x00D92332, 0x42D92332) else intArrayOf(0x42D92332, 0x00D92332),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRect(gx0, y0, gx1, y1, p)
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1.5f, 1.4f * dp)
        p.color = COL_ACCENT
        c.drawLine(edgeX + dir * 0.8f * dp, y0, edgeX + dir * 0.8f * dp, y1, p)

        p.strokeWidth = max(1f, 0.8f * dp)
        p.color = COL_ACCENT_LO
        val innerX = edgeX + dir * 4.5f * dp
        c.drawLine(innerX, y0 + 12f * dp, innerX, y1 - 12f * dp, p)

        p.style = Paint.Style.FILL
        p.color = COL_ACCENT_HI
        drawDiamond(c, innerX, y0 + 12f * dp, 2.6f * dp, p)
        drawDiamond(c, innerX, (y0 + y1) * 0.5f, 3.2f * dp, p)
        drawDiamond(c, innerX, y1 - 12f * dp, 2.6f * dp, p)
    }

    private fun drawDiamond(c: Canvas, cx: Float, cy: Float, r: Float, paint: Paint) {
        diamondPath.reset()
        diamondPath.moveTo(cx, cy - r)
        diamondPath.lineTo(cx + r, cy)
        diamondPath.lineTo(cx, cy + r)
        diamondPath.lineTo(cx - r, cy)
        diamondPath.close()
        c.drawPath(diamondPath, paint)
    }

    private fun drawFiligreeDivider(c: Canvas, x0: Float, x1: Float, y: Float, dp: Float) {
        val cx = (x0 + x1) * 0.5f
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1f, 0.9f * dp)
        p.shader = LinearGradient(
            x0, y, x1, y,
            intArrayOf(0x00D92332, COL_ACCENT, 0x00D92332),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawLine(x0, y, x1, y, p)
        p.shader = null
        p.style = Paint.Style.FILL
        p.color = COL_ACCENT_HI
        drawDiamond(c, cx, y, 2.4f * dp, p)
    }

    private fun drawCardBox(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, dp: Float, accent: Boolean) {
        tmp.set(x0, y0, x1, y1)
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.color = if (accent) 0xE0140A0C.toInt() else COL_CARD_BG
        c.drawRoundRect(tmp, 7f * dp, 7f * dp, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(0.9f, (if (accent) 1.0f else 0.75f) * dp)
        p.color = if (accent) 0x8CD92332.toInt() else COL_ACCENT_DM
        c.drawRoundRect(tmp, 7f * dp, 7f * dp, p)
    }

    private fun drawProgressBar(c: Canvas, x0: Float, y: Float, w: Float, h: Float, frac: Float, fillCol: Int) {
        val f = frac.coerceIn(0f, 1f)
        val rad = h * 0.5f
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.color = COL_BAR_BG
        tmp.set(x0, y, x0 + w, y + h)
        c.drawRoundRect(tmp, rad, rad, p)
        if (f > 0.01f) {
            p.color = fillCol
            tmp.set(x0, y, x0 + max(h, w * f), y + h)
            c.drawRoundRect(tmp, rad, rad, p)
        }
    }

    // ---- MODE 1: Centered + Game-Themed Ornamental Borders ----

    private fun drawPatternMode(c: Canvas, w: Int, h: Int, dp: Float) {
        if (picLeft > 2f) {
            drawTapestryFill(c, 0f, 0f, picLeft, h.toFloat(), dp, true)
            drawSideEmblem(c, 0f, 0f, picLeft, h.toFloat(), dp)
            drawAccentBorderEdge(c, picLeft, 0f, h.toFloat(), dp, true)
        }
        if (w - picRight > 2f) {
            drawTapestryFill(c, picRight, 0f, w.toFloat(), h.toFloat(), dp, false)
            drawSideEmblem(c, picRight, 0f, w.toFloat(), h.toFloat(), dp)
            drawAccentBorderEdge(c, picRight, 0f, h.toFloat(), dp, false)
        }
        if (picTop > 2f) {
            drawTapestryFill(c, picLeft, 0f, picRight, picTop, dp, true)
            p.reset()
            p.color = COL_ACCENT
            p.strokeWidth = max(1.2f, 1.2f * dp)
            c.drawLine(picLeft, picTop - 0.8f * dp, picRight, picTop - 0.8f * dp, p)
        }
        if (h - picBottom > 2f) {
            drawTapestryFill(c, picLeft, picBottom, picRight, h.toFloat(), dp, true)
            p.reset()
            p.color = COL_ACCENT
            p.strokeWidth = max(1.2f, 1.2f * dp)
            c.drawLine(picLeft, picBottom + 0.8f * dp, picRight, picBottom + 0.8f * dp, p)
        }
    }

    private fun drawSideEmblem(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, dp: Float) {
        val sw = x1 - x0
        val sh = y1 - y0
        if (sw < 28f * dp) return
        val cx = (x0 + x1) * 0.5f
        val cy = (y0 + y1) * 0.5f

        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1f, 0.9f * dp)
        p.shader = LinearGradient(
            cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f,
            intArrayOf(0x00D92332, 0x55D92332, 0x99FF4D5A.toInt(), 0x55D92332, 0x00D92332),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawLine(cx, y0 + sh * 0.08f, cx, y1 - sh * 0.08f, p)
        p.shader = null

        p.style = Paint.Style.FILL
        p.color = 0x77FF4D5A
        drawDiamond(c, cx, y0 + sh * 0.22f, 3.0f * dp, p)
        drawDiamond(c, cx, y1 - sh * 0.22f, 3.0f * dp, p)

        val ringR = min(sw * 0.36f, 36f * dp)
        // Outer crimson glow halo
        p.shader = RadialGradient(
            cx, cy, ringR * 1.45f,
            intArrayOf(0x3AD92332, 0x128C1420, 0x00000000),
            floatArrayOf(0f, 0.6f, 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawCircle(cx, cy, ringR * 1.45f, p)
        p.shader = null

        // Double medallion rings
        p.style = Paint.Style.FILL
        p.color = 0xCC0D0708.toInt()
        c.drawCircle(cx, cy, ringR, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.4f * dp
        p.color = 0x99D92332.toInt()
        c.drawCircle(cx, cy, ringR, p)
        p.strokeWidth = 0.8f * dp
        p.color = 0x66FF4D5A
        c.drawCircle(cx, cy, ringR * 0.84f, p)

        val icon = gameIcon
        if (icon != null && !icon.isRecycled) {
            val ir = (ringR * 0.64f).roundToInt()
            c.save()
            val clip = Path().apply { addCircle(cx, cy, ir.toFloat(), Path.Direction.CW) }
            c.clipPath(clip)
            p.reset()
            p.isAntiAlias = true
            p.isFilterBitmap = true
            p.alpha = 180
            srcR.set(0, 0, icon.width, icon.height)
            dstR.set((cx - ir).roundToInt(), (cy - ir).roundToInt(), (cx + ir).roundToInt(), (cy + ir).roundToInt())
            c.drawBitmap(icon, srcR, dstR, p)
            c.restore()
        } else {
            tp.reset()
            tp.isAntiAlias = true
            tp.typeface = Ui.BOLD
            tp.textAlign = Paint.Align.CENTER
            tp.color = COL_ACCENT_HI
            tp.textSize = ringR * 0.85f
            val fm = tp.fontMetrics
            c.drawText(gameTitle.take(1).uppercase(Locale.ROOT), cx, cy - (fm.ascent + fm.descent) * 0.5f, tp)
        }
    }

    // ---- Shared Left Dock Header + 2x2 Quick Action Buttons (Mode 2 & Mode 3) ----

    private fun drawDockHeaderAndButtons(
        c: Canvas,
        h: Int,
        dp: Float,
        title: String,
        subtitle: String,
        paused: Boolean,
        clean: Boolean,
    ): Float {
        if (picTop > 2f) drawTapestryFill(c, picLeft, 0f, picRight, picTop, dp, true)
        if (h - picBottom > 2f) drawTapestryFill(c, picLeft, picBottom, picRight, h.toFloat(), dp, true)

        val dw = picLeft
        if (dw < 40f * dp) return -1f

        drawTapestryFill(c, 0f, 0f, dw, h.toFloat(), dp, true)
        drawAccentBorderEdge(c, dw, 0f, h.toFloat(), dp, true)

        val padL = max(max(8f * dp, min(13f * dp, dw * 0.075f)), safeInsetLeft + 4f * dp)
        val padR = max(8f * dp, min(12f * dp, dw * 0.065f))
        dockX0 = padL
        dockX1 = dw - padR - 4f * dp
        val uw = dockX1 - dockX0
        if (uw < 36f * dp) return -1f

        var y = 8f * dp
        val availH = h - 16f * dp

        // Header with game icon
        val hdrH = min(30f * dp, availH * 0.095f)
        val iconSz = min(20f * dp, hdrH * 0.78f)
        val icon = gameIcon
        val ix = dockX0 + 1f * dp
        val iy = y + (hdrH - iconSz) * 0.5f
        if (icon != null && !icon.isRecycled) {
            c.save()
            val clip = Path().apply { addRoundRect(RectF(ix, iy, ix + iconSz, iy + iconSz), 4.5f * dp, 4.5f * dp, Path.Direction.CW) }
            c.clipPath(clip)
            p.reset()
            p.isAntiAlias = true
            p.isFilterBitmap = true
            srcR.set(0, 0, icon.width, icon.height)
            dstR.set(ix.roundToInt(), iy.roundToInt(), (ix + iconSz).roundToInt(), (iy + iconSz).roundToInt())
            c.drawBitmap(icon, srcR, dstR, p)
            c.restore()
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.STROKE
            p.strokeWidth = 0.8f * dp
            p.color = 0x99D92332.toInt()
            tmp.set(ix, iy, ix + iconSz, iy + iconSz)
            c.drawRoundRect(tmp, 4.5f * dp, 4.5f * dp, p)
        } else {
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.FILL
            p.color = 0x33D92332
            tmp.set(ix, iy, ix + iconSz, iy + iconSz)
            c.drawRoundRect(tmp, 4.5f * dp, 4.5f * dp, p)
            drawDiamond(c, ix + iconSz * 0.5f, iy + iconSz * 0.5f, iconSz * 0.28f, p.apply { color = COL_ACCENT_HI })
        }

        val tx = dockX0 + iconSz + 6f * dp
        val maxTitleW = (dockX1 - tx).coerceAtLeast(10f * dp)
        tp.reset()
        tp.isAntiAlias = true
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_TEXT_HI
        val titleSp = min(10.5f * dp, max(7.8f * dp, uw * 0.088f))
        tp.textSize = titleSp
        c.drawText(ellipsize(title, tp, maxTitleW), tx, y + hdrH * 0.46f, tp)

        tp.typeface = Ui.REGULAR
        tp.color = COL_ACCENT_HI
        tp.textSize = titleSp * 0.66f
        c.drawText(ellipsize(subtitle, tp, maxTitleW), tx, y + hdrH * 0.86f, tp)

        y += hdrH + 4f * dp
        drawFiligreeDivider(c, dockX0, dockX1, y, dp)
        y += 6f * dp

        // 2x2 Quick-Action Buttons
        val gap = 5f * dp
        val btnW = (uw - gap) * 0.5f
        val btnH = min(26f * dp, max(20f * dp, availH * 0.078f))
        val bLabels = arrayOf(
            "⚙ Settings",
            if (paused) "▶ Resume" else "⏸ Pause",
            if (clean) "👁 Show" else "👁 Clean",
            "🖼 Mode",
        )
        for (i in 0 until ACT_COUNT) {
            val col = i % 2
            val row = i / 2
            val bx = dockX0 + col * (btnW + gap)
            val by = y + row * (btnH + gap)
            btnRects[i].set(bx, by, bx + btnW, by + btnH)
            drawQuickButton(c, btnRects[i], bLabels[i], i == ACT_SETTINGS, dp)
        }
        y += btnH * 2 + gap + 7f * dp
        return y
    }

    // ---- MODE 2: Flush-Right Game + Merged Left Interactive Guide Dock ----

    private fun drawRightGuideMode(c: Canvas, h: Int, dp: Float, paused: Boolean, clean: Boolean) {
        val headerName = gameTitle.uppercase(Locale.ROOT)
        var y = drawDockHeaderAndButtons(c, h, dp, headerName, "SHORTCUTS & CONTROLS", paused, clean)
        if (y < 0f) return
        val x0 = dockX0
        val x1 = dockX1
        val uw = x1 - x0
        val botFooter = 24f * dp
        val availH = h - 16f * dp

        // Settings & Shortcuts Guide Card
        val hintH = min(50f * dp, max(38f * dp, availH * 0.145f))
        drawCardBox(c, x0, y, x1, y + hintH, dp, true)

        val hx = x0 + 6f * dp
        val hs = min(7.8f * dp, max(6.3f * dp, uw * 0.062f))
        tp.reset()
        tp.isAntiAlias = true
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = hs
        c.drawText("SETTINGS & MENU GUIDE", hx, y + hintH * 0.28f, tp)

        tp.typeface = Ui.REGULAR
        tp.color = COL_TEXT_HI
        tp.textSize = hs * 0.90f
        c.drawText(ellipsize("• Tap ⚙ Settings or Back", tp, uw - 12f * dp), hx, y + hintH * 0.58f, tp)
        tp.color = COL_TEXT_LO
        c.drawText(ellipsize("• Tap 🖼 Mode for Live Stats", tp, uw - 12f * dp), hx, y + hintH * 0.85f, tp)

        y += hintH + 7f * dp
        drawFiligreeDivider(c, x0, x1, y, dp)
        y += 5f * dp

        // Gamepad Controls Reference Grid (6 rows x 2 columns)
        var remH = (h - botFooter) - y
        if (remH < 48f * dp) return

        val secH = 11f * dp
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = min(8.0f * dp, max(6.6f * dp, uw * 0.065f))
        c.drawText("GAMEPAD CONTROLS", x0 + 2f * dp, y + secH * 0.78f, tp)
        y += secH + 3f * dp

        remH = (h - botFooter) - y
        val rows = 6
        val gap = 4.5f * dp
        val rowGap = 3.2f * dp
        val rowH = min(24f * dp, (remH - rowGap * (rows - 1)) / rows)
        if (rowH < 12f * dp) return

        val colW = (uw - gap) * 0.5f
        val badgeW = min(rowH * 1.05f, 20f * dp)
        val badgeH = min(rowH * 0.70f, 14f * dp)
        val keySz = min(7.4f * dp, max(5.8f * dp, badgeH * 0.56f))
        val lblSz = min(7.6f * dp, max(5.8f * dp, colW * 0.135f))

        for (i in GUIDE_KEYS.indices) {
            val col = i % 2
            val row = i / 2
            val rx = x0 + col * (colW + gap)
            val ry = y + row * (rowH + rowGap)

            drawCardBox(c, rx, ry, rx + colW, ry + rowH, dp, false)

            // Crisp keycap badge
            val bx = rx + 3.5f * dp
            val by = ry + (rowH - badgeH) * 0.5f
            tmp.set(bx, by, bx + badgeW, by + badgeH)
            p.reset()
            p.isAntiAlias = true
            p.style = Paint.Style.FILL
            p.color = GUIDE_BADGE_COLORS[i]
            c.drawRoundRect(tmp, 3.5f * dp, 3.5f * dp, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 0.7f * dp
            p.color = 0x55FFFFFF
            c.drawRoundRect(tmp, 3.5f * dp, 3.5f * dp, p)

            tp.reset()
            tp.isAntiAlias = true
            tp.textAlign = Paint.Align.CENTER
            tp.typeface = Ui.BOLD
            tp.textSize = keySz
            tp.color = COL_TEXT_HI
            val fm = tp.fontMetrics
            c.drawText(GUIDE_KEYS[i], tmp.centerX(), tmp.centerY() - (fm.ascent + fm.descent) * 0.5f, tp)

            val textX = bx + badgeW + 4.5f * dp
            val maxLblW = (rx + colW - textX - 3f * dp).coerceAtLeast(8f * dp)
            tp.textAlign = Paint.Align.LEFT
            tp.typeface = Ui.REGULAR
            tp.textSize = lblSz
            tp.color = COL_TEXT_HI
            val lfm = tp.fontMetrics
            c.drawText(ellipsize(GUIDE_LABELS[i], tp, maxLblW), textX, ry + rowH * 0.5f - (lfm.ascent + lfm.descent) * 0.5f, tp)
        }
    }

    /** Clean live 1-line status strip at the bottom of Mode 2. */
    private fun drawGuideMiniFooter(c: Canvas, h: Int, dp: Float) {
        val s = snap ?: return
        val y = h - 18f * dp
        val x0 = dockX0
        val x1 = dockX1
        drawFiligreeDivider(c, x0, x1, y - 3f * dp, dp)

        val dotCol = throttleColor(s.throttleLevel)
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.color = dotCol
        val dr = 3.2f * dp
        c.drawCircle(x0 + dr + 1f * dp, y + 7f * dp, dr, p)

        val sb = StringBuilder()
        if (s.fresh) {
            if (s.fgActive && s.dispFps > 0f) {
                sb.append(String.format(Locale.US, "%.0f→%.0f fps", s.fps, s.dispFps))
            } else {
                sb.append(String.format(Locale.US, "%.0f fps", s.fps))
            }
            if (s.gpuLoadPct >= 0) sb.append(String.format(Locale.US, " · GPU %d%%", s.gpuLoadPct))
        } else {
            sb.append("-- fps")
        }
        if (!s.batTempC.isNaN()) sb.append(String.format(Locale.US, " · %.0f°C", s.batTempC))

        tp.reset()
        tp.isAntiAlias = true
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_TEXT_HI
        tp.textSize = min(7.8f * dp, (x1 - x0) * 0.066f)
        c.drawText(ellipsize(sb.toString(), tp, x1 - (x0 + dr * 2 + 5f * dp)), x0 + dr * 2 + 5f * dp, y + 9.5f * dp, tp)
    }

    // ---- MODE 3: Flush-Right Game + Merged Left Live Telemetry Dashboard ----

    private fun drawRightStatsChrome(c: Canvas, h: Int, dp: Float, paused: Boolean, clean: Boolean) {
        val headerName = gameTitle.uppercase(Locale.ROOT)
        val y = drawDockHeaderAndButtons(c, h, dp, headerName, "LIVE TELEMETRY", paused, clean)
        if (y < 0f) return
        statsBodyTop = y
    }

    private fun drawLiveStatsCards(c: Canvas, h: Int, dp: Float) {
        if (statsBodyTop <= 0f) return
        val x0 = dockX0
        val x1 = dockX1
        var y = statsBodyTop
        val botPad = 7f * dp
        val rem = (h - botPad) - y
        if (rem < 110f * dp) return

        val s = snap
        val gap = 5f * dp
        // 4 pro telemetry cards:
        // 1. FPS + Frame Time + Live Sparkline (29%)
        // 2. Multi-Sensor Thermals: CPU / GPU / BODY / BATT + DDR (27%)
        // 3. GPU Load & CPU Clocks/Load (24%)
        // 4. Battery Power (%, W, V) & Memory (App, RAM) (20%)
        val avail = rem - gap * 3
        val hFps = avail * 0.29f
        val hThm = avail * 0.27f
        val hClk = avail * 0.24f
        val hPwr = avail * 0.20f
        val px = x0 + 6.5f * dp
        val pr = x1 - 6.5f * dp
        val innerW = pr - px

        // ---- CARD 1: HERO FPS + LIVE SPARKLINE ----
        drawCardBox(c, x0, y, x1, y + hFps, dp, true)
        tp.reset()
        tp.isAntiAlias = true
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = 6.8f * dp
        c.drawText("PERFORMANCE", px, y + 10f * dp, tp)

        val thCol = if (s != null) throttleColor(s.throttleLevel) else Color.GRAY
        val thLbl = when {
            s == null -> "..."
            s.throttleLevel == 0 -> "COOL"
            s.throttleLevel == 1 -> "WARM"
            s.throttleLevel == 2 -> "THROTTLED"
            else -> "LIVE"
        }
        tp.textAlign = Paint.Align.RIGHT
        tp.color = thCol
        tp.textSize = 6.6f * dp
        c.drawText("● $thLbl", pr, y + 10f * dp, tp)

        var fpsMain = "--"
        var fpsSub = "waiting..."
        var fpsCol = COL_TEXT_HI
        if (s != null && s.fresh) {
            val fg = s.fgActive && s.dispFps > 0f
            fpsMain = if (fg) String.format(Locale.US, "%.0f→%.0f", s.fps, s.dispFps)
            else String.format(Locale.US, "%.0f", s.fps)
            fpsSub = String.format(Locale.US, "%.1f ms%s", s.frameMs, if (fg && s.fgName.isNotEmpty()) " · ${s.fgName}" else "")
            fpsCol = when {
                s.fps >= 45f -> COL_GREEN
                s.fps >= 28f -> COL_TEXT_HI
                s.fps >= 20f -> COL_AMBER
                else -> COL_RED
            }
        }
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = fpsCol
        val heroSz = min(18f * dp, hFps * 0.28f)
        tp.textSize = heroSz
        val heroBaseY = y + 11.5f * dp + heroSz
        c.drawText(fpsMain, px, heroBaseY, tp)

        val numW = tp.measureText(fpsMain)
        tp.textSize = 7.4f * dp
        tp.color = COL_TEXT_LO
        c.drawText(" FPS", px + numW, heroBaseY - 0.8f * dp, tp)

        tp.textAlign = Paint.Align.RIGHT
        tp.typeface = Ui.REGULAR
        tp.color = COL_TEXT_HI
        tp.textSize = 7.2f * dp
        c.drawText(fpsSub, pr, heroBaseY - 0.8f * dp, tp)

        val gTop = heroBaseY + 4f * dp
        val gBot = y + hFps - 5f * dp
        if (gBot - gTop >= 10f * dp) drawSparkline(c, px, gTop, pr, gBot, dp)
        y += hFps + gap

        // ---- CARD 2: MULTI-SENSOR THERMAL MATRIX (CPU / GPU / BODY / BATT + DDR) ----
        drawCardBox(c, x0, y, x1, y + hThm, dp, true)
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = 6.8f * dp
        c.drawText("THERMALS", px, y + 10f * dp, tp)

        if (s != null && !s.ddrTempC.isNaN()) {
            tp.textAlign = Paint.Align.RIGHT
            tp.color = tempColor(s.ddrTempC, 75f, 88f)
            tp.textSize = 6.6f * dp
            c.drawText(String.format(Locale.US, "DDR %.0f°C", s.ddrTempC), pr, y + 10f * dp, tp)
        }

        val tTop = y + 13.5f * dp
        val tBot = y + hThm - 5f * dp
        val tGapX = 4.5f * dp
        val tGapY = 4f * dp
        val tCellW = (innerW - tGapX) * 0.5f
        val tCellH = (tBot - tTop - tGapY) * 0.5f
        drawTempCell(c, px, tTop, tCellW, tCellH, "CPU", s?.cpuTempC ?: Float.NaN, 75f, 88f, 100f, dp)
        drawTempCell(c, px + tCellW + tGapX, tTop, tCellW, tCellH, "GPU", s?.gpuTempC ?: Float.NaN, 75f, 90f, 105f, dp)
        drawTempCell(c, px, tTop + tCellH + tGapY, tCellW, tCellH, "BODY", s?.skinTempC ?: Float.NaN, 38f, 42f, 50f, dp)
        drawTempCell(c, px + tCellW + tGapX, tTop + tCellH + tGapY, tCellW, tCellH, "BATT", s?.batTempC ?: Float.NaN, 37f, 41f, 50f, dp)
        y += hThm + gap

        // ---- CARD 3: GPU LOAD & CPU CLOCK CAPS / LOAD ----
        drawCardBox(c, x0, y, x1, y + hClk, dp, false)
        val cRowH = (hClk - 8f * dp) / 3f
        val cy = y + 4.5f * dp

        // Row 1: GPU Load %
        val gpuPct = s?.gpuLoadPct ?: -1
        val gpuCol = when {
            gpuPct < 0 -> COL_TEXT_LO
            gpuPct <= 75 -> COL_GREEN
            gpuPct <= 92 -> COL_AMBER
            else -> COL_RED
        }
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = 6.8f * dp
        c.drawText("GPU LOAD", px, cy + 7.5f * dp, tp)
        tp.textAlign = Paint.Align.RIGHT
        tp.color = gpuCol
        tp.textSize = 7.4f * dp
        c.drawText(if (gpuPct >= 0) "$gpuPct%" else "--%", pr, cy + 7.5f * dp, tp)
        drawProgressBar(c, px, cy + 10.5f * dp, innerW, 3.2f * dp, if (gpuPct >= 0) gpuPct / 100f else 0f, gpuCol)

        // Row 2 & 3: CPU Mid & Prime cluster clock caps (fallback to CPU / Top Thread load if cpufreq unreadable)
        val hasClusters = s != null && s.cpuCapGHz.isNotEmpty()
        for (i in 0 until 2) {
            val ry = cy + (i + 1) * cRowH
            if (hasClusters && i < s!!.cpuCapGHz.size) {
                val cap = s.cpuCapGHz[i]
                val maxG = max(0.1f, s.cpuMaxGHz[i])
                val ratio = (cap / maxG).coerceIn(0f, 1f)
                val cCol = if (ratio >= 0.85f) COL_GREEN else if (ratio >= 0.65f) COL_AMBER else COL_RED
                tp.textAlign = Paint.Align.LEFT
                tp.typeface = Ui.REGULAR
                tp.color = COL_TEXT_HI
                tp.textSize = 6.8f * dp
                c.drawText(if (i == 0) "CPU Mid" else "CPU Prime", px, ry + 7.5f * dp, tp)
                tp.textAlign = Paint.Align.RIGHT
                tp.typeface = Ui.BOLD
                tp.color = cCol
                c.drawText(String.format(Locale.US, "%.1f/%.1f GHz", cap, maxG), pr, ry + 7.5f * dp, tp)
                drawProgressBar(c, px, ry + 10.5f * dp, innerW, 3.2f * dp, ratio, cCol)
            } else {
                val pct = if (i == 0) (s?.cpuLoadPct ?: -1) else (s?.topThreadPct ?: -1)
                val cCol = when {
                    pct < 0 -> COL_TEXT_LO
                    pct <= 75 -> COL_GREEN
                    pct <= 92 -> COL_AMBER
                    else -> COL_RED
                }
                tp.textAlign = Paint.Align.LEFT
                tp.typeface = Ui.REGULAR
                tp.color = COL_TEXT_HI
                tp.textSize = 6.8f * dp
                c.drawText(if (i == 0) "CPU Load" else "Top Thread", px, ry + 7.5f * dp, tp)
                tp.textAlign = Paint.Align.RIGHT
                tp.typeface = Ui.BOLD
                tp.color = cCol
                c.drawText(if (pct >= 0) "$pct%" else "--%", pr, ry + 7.5f * dp, tp)
                drawProgressBar(c, px, ry + 10.5f * dp, innerW, 3.2f * dp, if (pct >= 0) pct / 100f else 0f, cCol)
            }
        }
        y += hClk + gap

        // ---- CARD 4: BATTERY LEVEL/POWER & MEMORY ----
        drawCardBox(c, x0, y, x1, y + hPwr, dp, false)
        val pRowH = (hPwr - 8f * dp) * 0.5f
        val py = y + 4.5f * dp

        // Row 1: Battery % + Watts/Volts
        val bLvl = s?.batLevel ?: -1
        val bCol = when {
            bLvl < 0 -> COL_TEXT_LO
            bLvl > 30 -> COL_GREEN
            bLvl > 15 -> COL_AMBER
            else -> COL_RED
        }
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_ACCENT_HI
        tp.textSize = 6.8f * dp
        val batLeft = if (bLvl >= 0) "BAT $bLvl${if (s?.charging == true) "% ⚡" else "%"}" else "BAT --"
        c.drawText(batLeft, px, py + 7.5f * dp, tp)

        tp.textAlign = Paint.Align.RIGHT
        tp.typeface = Ui.REGULAR
        tp.color = COL_TEXT_HI
        tp.textSize = 6.8f * dp
        val pwrRight = when {
            s != null && !s.batWatts.isNaN() -> String.format(Locale.US, "%.1f W", s.batWatts)
            s != null && !s.batVolts.isNaN() -> String.format(Locale.US, "%.2f V", s.batVolts)
            s != null && s.driverName.isNotEmpty() -> ellipsize(s.driverName, tp, innerW * 0.58f)
            else -> ""
        }
        c.drawText(pwrRight, pr, py + 7.5f * dp, tp)
        drawProgressBar(c, px, py + 10.5f * dp, innerW, 3.2f * dp, if (bLvl >= 0) bLvl / 100f else 0f, bCol)

        // Row 2: Memory (Game RSS + System RAM)
        val my = py + pRowH
        var memFrac = 0f
        var appStr = "Game --"
        var ramStr = "RAM --"
        if (s != null && s.memTotalBytes > 0L) {
            val used = (s.memTotalBytes - s.memAvailBytes).coerceAtLeast(0L)
            memFrac = used.toFloat() / s.memTotalBytes.toFloat()
            val gb = 1024.0 * 1024.0 * 1024.0
            appStr = String.format(Locale.US, "Game %.1fG", s.rssBytes / gb)
            ramStr = String.format(Locale.US, "%.1f/%.0fG", used / gb, s.memTotalBytes / gb)
        }
        val ramCol = if (s?.memLow == true) COL_RED else if (memFrac > 0.85f) COL_AMBER else COL_ACCENT
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.REGULAR
        tp.color = COL_TEXT_HI
        tp.textSize = 6.7f * dp
        c.drawText(appStr, px, my + 7.5f * dp, tp)
        tp.textAlign = Paint.Align.RIGHT
        tp.color = COL_TEXT_LO
        c.drawText(ramStr, pr, my + 7.5f * dp, tp)
        drawProgressBar(c, px, my + 10.5f * dp, innerW, 3.2f * dp, memFrac, ramCol)
    }

    private fun drawTempCell(
        c: Canvas,
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        name: String,
        tempC: Float,
        warnC: Float,
        hotC: Float,
        maxC: Float,
        dp: Float,
    ) {
        tmp.set(x, y, x + w, y + h)
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.color = 0x990A0607.toInt()
        c.drawRoundRect(tmp, 5f * dp, 5f * dp, p)
        val col = if (tempC.isNaN()) COL_TEXT_LO else tempColor(tempC, warnC, hotC)
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(0.75f, 0.7f * dp)
        p.color = (col and 0x00FFFFFF) or 0x55000000
        c.drawRoundRect(tmp, 5f * dp, 5f * dp, p)

        tp.reset()
        tp.isAntiAlias = true
        tp.textAlign = Paint.Align.LEFT
        tp.typeface = Ui.BOLD
        tp.color = COL_TEXT_LO
        tp.textSize = min(6.8f * dp, h * 0.34f)
        c.drawText(name, x + 4.5f * dp, y + h * 0.44f, tp)

        tp.textAlign = Paint.Align.RIGHT
        tp.color = col
        tp.textSize = min(9.2f * dp, h * 0.46f)
        val valTxt = if (tempC.isNaN()) "--" else String.format(Locale.US, "%.0f°", tempC)
        c.drawText(valTxt, x + w - 4f * dp, y + h * 0.50f, tp)

        val frac = if (tempC.isNaN()) 0f else (tempC - 20f) / max(10f, maxC - 20f)
        drawProgressBar(c, x + 4f * dp, y + h - 5.5f * dp, w - 8f * dp, 2.8f * dp, frac, col)
    }

    private fun drawSparkline(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, dp: Float) {
        val w = x1 - x0
        val h = y1 - y0
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.color = 0x66080405
        tmp.set(x0, y0, x1, y1)
        c.drawRoundRect(tmp, 4f * dp, 4f * dp, p)

        // Auto-scaling ceiling: 40 / 65 / 125 FPS so both 30/60/120 fps Mac games look crisp
        var peak = 0f
        for (i in 0 until histCount) if (fpsHist[i] > peak) peak = fpsHist[i]
        val maxFps = when {
            peak > 70f -> 130f
            peak > 36f -> 65f
            else -> 40f
        }
        val refFps = if (maxFps >= 100f) 60f else 30f
        val refY = y1 - (refFps / maxFps) * h
        p.style = Paint.Style.STROKE
        p.strokeWidth = max(0.8f, 0.7f * dp)
        p.color = 0x44D92332
        c.drawLine(x0 + 2f * dp, refY, x1 - 2f * dp, refY, p)

        if (histCount < 2) return
        sparkPath.reset()
        sparkFill.reset()
        val start = (histHead - histCount + HIST_LEN) % HIST_LEN
        val stepX = w / (HIST_LEN - 1).toFloat()
        val offsetX = x0 + (HIST_LEN - histCount) * stepX

        for (i in 0 until histCount) {
            val v = fpsHist[(start + i) % HIST_LEN].coerceIn(0f, maxFps)
            val gx = offsetX + i * stepX
            val gy = y1 - (v / maxFps) * (h - 3f * dp) - 1.5f * dp
            if (i == 0) {
                sparkPath.moveTo(gx, gy)
                sparkFill.moveTo(gx, y1)
                sparkFill.lineTo(gx, gy)
            } else {
                sparkPath.lineTo(gx, gy)
                sparkFill.lineTo(gx, gy)
            }
            if (i == histCount - 1) {
                sparkFill.lineTo(gx, y1)
                sparkFill.close()
            }
        }

        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            x0, y0, x0, y1,
            intArrayOf(0x55E02432, 0x06D92332),
            null, Shader.TileMode.CLAMP,
        )
        c.drawPath(sparkFill, p)
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1.3f, 1.3f * dp)
        p.strokeJoin = Paint.Join.ROUND
        p.strokeCap = Paint.Cap.ROUND
        p.color = COL_ACCENT_HI
        c.drawPath(sparkPath, p)
    }

    private fun drawQuickButton(c: Canvas, box: RectF, label: String, accent: Boolean, dp: Float) {
        p.reset()
        p.isAntiAlias = true
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(
            box.left, box.top, box.left, box.bottom,
            if (accent) intArrayOf(0xEE471219.toInt(), 0xEE260A0E.toInt())
            else intArrayOf(0xDD1E1315.toInt(), 0xDD120B0D.toInt()),
            null, Shader.TileMode.CLAMP,
        )
        c.drawRoundRect(box, 7f * dp, 7f * dp, p)
        p.shader = null

        p.style = Paint.Style.STROKE
        p.strokeWidth = max(1f, (if (accent) 1.25f else 0.85f) * dp)
        p.color = if (accent) COL_ACCENT_HI else COL_ACCENT
        c.drawRoundRect(box, 7f * dp, 7f * dp, p)

        tp.reset()
        tp.isAntiAlias = true
        tp.typeface = Ui.BOLD
        tp.textAlign = Paint.Align.CENTER
        tp.color = if (accent) COL_TEXT_HI else COL_TEXT_HI
        tp.textSize = min(8.8f * dp, max(6.8f * dp, box.width() * 0.145f))
        val fm = tp.fontMetrics
        val cy = box.centerY() - (fm.ascent + fm.descent) * 0.5f
        c.drawText(label, box.centerX(), cy, tp)
    }

    companion object {
        const val MODE_BLACK = 0
        const val MODE_PATTERN = 1
        const val MODE_RIGHT_GUIDE = 2
        const val MODE_RIGHT_STATS = 3
        const val MODE_COUNT = 4

        private const val HIST_LEN = 36
        private const val ACT_SETTINGS = 0
        private const val ACT_PAUSE = 1
        private const val ACT_HUD = 2
        private const val ACT_MODE = 3
        private const val ACT_COUNT = 4

        // Brutalist Crimson-on-Obsidian aesthetic (Control / Hiss red & deep black — no blue)
        private const val COL_BG_DARK = 0xFF070506.toInt()
        private const val COL_BG_MID = 0xFF10090B.toInt()
        private const val COL_BG_EDGE = 0xFF190C0F.toInt()
        private const val COL_ACCENT = 0xFFD92332.toInt()
        private const val COL_ACCENT_HI = 0xFFFF525E.toInt()
        private const val COL_ACCENT_LO = 0xFF6E141D.toInt()
        private const val COL_ACCENT_DM = 0x48D92332
        private const val COL_LATTICE = 0x1AD92332
        private const val COL_CARD_BG = 0xCC120A0C.toInt()
        private const val COL_TEXT_HI = 0xFFF4EFEF.toInt()
        private const val COL_TEXT_LO = 0xFFA39496.toInt()
        private const val COL_GREEN = 0xFF3DD68C.toInt()
        private const val COL_AMBER = 0xFFFFB84D.toInt()
        private const val COL_RED = 0xFFFF4D5A.toInt()
        private const val COL_BAR_BG = 0x552E1A1E

        private val GUIDE_KEYS = arrayOf(
            "A", "B", "X", "Y", "LB", "RB",
            "LT", "RT", "LS", "RS", "VIEW", "MENU",
        )
        private val GUIDE_LABELS = arrayOf(
            "Confirm", "Back", "Interact", "Action", "Skill", "Attack",
            "Aim", "Fire", "Move", "Look", "Map", "Pause",
        )
        private val GUIDE_BADGE_COLORS = intArrayOf(
            0xBB7A1822.toInt(), 0xBB991E2A.toInt(), 0xBB4A151B.toInt(), 0xBB631820.toInt(),
            0xBB2C181B.toInt(), 0xBB2C181B.toInt(), 0xBB261417.toInt(), 0xBB261417.toInt(),
            0xBB221215.toInt(), 0xBB221215.toInt(), 0xBB54161D.toInt(), 0xBB54161D.toInt(),
        )

        fun clampMode(m: Int): Int = if (m in MODE_BLACK until MODE_COUNT) m else MODE_BLACK
        fun isRightDocked(m: Int): Boolean = m == MODE_RIGHT_GUIDE || m == MODE_RIGHT_STATS

        private fun tempColor(t: Float, warn: Float, hot: Float): Int =
            if (t < warn) COL_GREEN else if (t < hot) COL_AMBER else COL_RED

        private fun throttleColor(lv: Int): Int = when (lv) {
            0 -> COL_GREEN
            1 -> COL_AMBER
            2 -> COL_RED
            else -> Color.GRAY
        }

        private fun ellipsize(s: String, paint: Paint, maxW: Float): String {
            if (paint.measureText(s) <= maxW) return s
            val n = paint.breakText(s, true, max(1f, maxW - paint.measureText("…")), null)
            return if (n <= 0) "" else s.substring(0, n) + "…"
        }
    }
}
