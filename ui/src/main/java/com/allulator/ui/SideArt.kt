package com.allulator.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.View
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** What is known about the phone and the picture while a game runs. The engine fills it, -1 and NaN are "not known". */
class SideReadings {
    @JvmField var fresh = false
    @JvmField var fps = 0f
    /** With the frames that were added in between, or 0. */
    @JvmField var shownFps = 0f
    @JvmField var frameMs = 0f
    @JvmField var addedBy = ""
    @JvmField var gpuPercent = -1
    @JvmField var gpuMs = -1f
    @JvmField var cpuPercent = -1
    @JvmField var topThreadPercent = -1
    @JvmField var cpuC = Float.NaN
    @JvmField var gpuC = Float.NaN
    @JvmField var memoryC = Float.NaN
    @JvmField var bodyC = Float.NaN
    @JvmField var batteryC = Float.NaN
    @JvmField var battery = -1
    @JvmField var charging = false
    @JvmField var watts = Float.NaN
    @JvmField var volts = Float.NaN
    @JvmField var gameBytes = 0L
    @JvmField var ramTotal = 0L
    @JvmField var ramFree = 0L
    @JvmField var ramLow = false
    /** Android's own word on it (PowerManager.THERMAL_STATUS_…). */
    @JvmField var thermal = -1
    @JvmField var headroom = Float.NaN
    /** What each group of cores may run at now, and what it could, in GHz. The middle ones first. */
    @JvmField var coresNow = FloatArray(0)
    @JvmField var coresMax = FloatArray(0)
    /** The graphics driver, or what the engine draws with. */
    @JvmField var driver = ""

    /** Whether frames are being added now. */
    val adding: Boolean get() = shownFps > fps + 0.5f

    enum class Heat(val label: String) { UNKNOWN("Live"), COOL("Cool"), LIMITED("CPU limited"), WARM("Warm"), HOT("Hot"), THROTTLING("Throttling") }

    /**
     * [Heat.THROTTLING] is only what Android says about the heat. A phone also holds its cores down when it is cold (a game mode that takes
     * the game for a light one): that is [Heat.LIMITED], and no reason to cool the phone.
     */
    fun heat(): Heat {
        val cap = if (coresNow.isNotEmpty() && coresMax.isNotEmpty() && coresMax[0] > 0.1f) coresNow[0] / coresMax[0] else Float.NaN
        return when {
            thermal >= 2 || headroom >= 1f -> Heat.THROTTLING
            cpuC >= 95f || gpuC >= 98f -> Heat.HOT
            thermal == 1 || headroom >= 0.85f || cpuC >= 85f || gpuC >= 88f -> Heat.WARM
            cap < 0.65f -> Heat.LIMITED
            thermal < 0 && headroom.isNaN() && cap.isNaN() && cpuC.isNaN() -> Heat.UNKNOWN
            else -> Heat.COOL
        }
    }
}

class SideButton(@JvmField val icon: Glyph, @JvmField val label: String)

/** One button of the controller and what it does. [picture] stands in for the name on a key where the game has one. */
class SideKey @JvmOverloads constructor(@JvmField val name: String, @JvmField val label: String, @JvmField val picture: Drawable? = null)

/**
 * What stands beside a game whose picture is narrower than the screen: the same for every engine, in the app's colours and shapes and with
 * the colour, the pattern and the mark of the [platform]. The engine's view asks it to draw and to say what was touched.
 *
 * The camera is part of it: in the panel a row is kept free at its height, and the ring around it shows how hot the phone is.
 */
class SideArt @JvmOverloads constructor(private val view: View, private val platform: PlatformLook, private val camera: (View) -> RectF? = ::cameraOf) {
    enum class Side { BLACK, PATTERN, GUIDE, STATS }

    @JvmField val readings = SideReadings()
    var title = ""
    var icon: Bitmap? = null
    var keys: List<SideKey> = emptyList()

    /** What opens the menu, in a few words each. */
    var hints: List<String> = emptyList()

    /** The marks in the middle of the pattern. Without them where touch buttons lie on it. */
    var emblems = true

    private val colors = Accent.of(view.context).scheme(dark = true)
    private val text = colors.onSurface.toArgb()
    private val quiet = colors.onSurfaceVariant.toArgb()
    private val card = colors.surfaceContainerHigh.copy(alpha = 0.86f).toArgb()
    private val key = colors.surfaceContainerHighest.toArgb()
    private val track = colors.outlineVariant.toArgb()
    private val own = platform.color
    private val pattern = PlatformPattern(platform)

    private val pen = Paint()
    private val type = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val path = Path()
    private val from = Rect()
    private val dock = RectF()
    private val touch = List(BUTTONS) { RectF() }
    private var pressed = -1
    private val release = Runnable { pressed = -1; view.invalidate() }
    private val history = FloatArray(HISTORY)
    private var filled = 0
    private var next = 0

    /** One dp, larger or smaller where the panel is not the size it was drawn for. */
    private var u = 1f

    /** The readings were just made: the line of the last ones goes on. */
    fun advance() {
        if (!readings.fresh) return
        history[next] = if (readings.adding) readings.shownFps else readings.fps
        next = (next + 1) % HISTORY
        if (filled < HISTORY) filled++
    }

    /** @return which button is there, or -1 */
    fun buttonAt(x: Float, y: Float): Int = touch.indexOfFirst { it.contains(x, y) }

    /** Shows for a moment that the button was touched. */
    fun press(button: Int) {
        pressed = button
        view.removeCallbacks(release)
        view.postDelayed(release, 180L)
        view.invalidate()
    }

    fun gone() = view.removeCallbacks(release).let { pressed = -1 }

    fun draw(c: Canvas, side: Side, picture: RectF, buttons: List<SideButton>) {
        touch.forEach { it.setEmpty() }
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (side == Side.BLACK || w <= 0f || h <= 0f) return
        val dp = view.resources.displayMetrics.density
        val hole = camera(view)
        val panel = side == Side.GUIDE || side == Side.STATS
        u = if (panel) (dp * min(h / dp / PANEL_H, picture.left / dp / PANEL_W)).coerceIn(dp * 0.66f, dp * 1.35f) else dp

        if (picture.top > 2f) fill(c, picture.left, 0f, picture.right, picture.top, Edge.BOTTOM)
        if (h - picture.bottom > 2f) fill(c, picture.left, picture.bottom, picture.right, h, Edge.TOP)
        if (picture.left > 2f) fill(c, 0f, 0f, picture.left, h, Edge.RIGHT)
        if (w - picture.right > 2f) fill(c, picture.right, 0f, w, h, Edge.LEFT)
        if (panel) {
            if (picture.left >= MIN_W * dp) panel(c, side, picture.left, h, hole, buttons)
        } else if (emblems) {
            emblem(c, 0f, picture.left, h, hole)
            emblem(c, picture.right, w, h, hole)
        }
    }

    // ---- the ground ----

    private enum class Edge { LEFT, TOP, RIGHT, BOTTOM }

    /** The app's dark ground, the platform's light on it and its pattern, and a line where the picture begins. */
    private fun fill(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, edge: Edge) {
        val w = x1 - x0
        val h = y1 - y0
        c.save()
        c.clipRect(x0, y0, x1, y1)
        if (edge == Edge.LEFT) c.scale(-1f, 1f, (x0 + x1) / 2f, 0f)   // the right side is the left one in a mirror
        shade(LinearGradient(x0, y0, x0, y1, colors.surfaceContainer.toArgb(), colors.surfaceContainerLowest.toArgb(), Shader.TileMode.CLAMP))
        c.drawRect(x0, y0, x1, y1, pen)
        val far = max(w, h) * 0.62f
        shade(RadialGradient(x0, y0, far, alpha(own, 0.26f), alpha(own, 0f), Shader.TileMode.CLAMP))
        c.drawRect(x0, y0, x1, y1, pen)
        shade(RadialGradient(x1, y1, far * 0.8f, colors.primary.copy(alpha = 0.10f).toArgb(), colors.primary.copy(alpha = 0f).toArgb(), Shader.TileMode.CLAMP))
        c.drawRect(x0, y0, x1, y1, pen)
        pattern.draw(c, x0, y0, x1, y1, u, colors.surfaceContainerLow.toArgb())
        val line = 1.5f * u
        val soft = 10f * u
        val clear = alpha(own, 0f)
        val glow = alpha(own, 0.20f)
        when (edge) {
            Edge.LEFT, Edge.RIGHT -> edge(c, x1 - soft, y0, x1, y1, x1 - soft, y0, x1, y0, clear, glow, x1 - line, y0, x1, y1)
            Edge.BOTTOM -> edge(c, x0, y1 - soft, x1, y1, x0, y1 - soft, x0, y1, clear, glow, x0, y1 - line, x1, y1)
            Edge.TOP -> edge(c, x0, y0, x1, y0 + soft, x0, y0, x0, y0 + soft, glow, clear, x0, y0, x1, y0 + line)
        }
        c.restore()
    }

    @Suppress("LongParameterList")
    private fun edge(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, gx0: Float, gy0: Float, gx1: Float, gy1: Float, a: Int, b: Int, lx0: Float, ly0: Float, lx1: Float, ly1: Float) {
        shade(LinearGradient(gx0, gy0, gx1, gy1, a, b, Shader.TileMode.CLAMP))
        c.drawRect(x0, y0, x1, y1, pen)
        val tall = ly1 - ly0 > lx1 - lx0
        shade(LinearGradient(lx0, ly0, if (tall) lx0 else lx1, if (tall) ly1 else ly0, own, colors.primary.copy(alpha = 0.55f).toArgb(), Shader.TileMode.CLAMP))
        c.drawRect(lx0, ly0, lx1, ly1, pen)
    }

    /** With the picture in the middle: the platform's mark in a ring at each side, and a ring around the camera where that is in the way. */
    private fun emblem(c: Canvas, x0: Float, x1: Float, h: Float, hole: RectF?) {
        val w = x1 - x0
        if (w < 30f * u) return
        val r = min(w * 0.34f, 26f * u)
        if (hole != null && hole.centerX() in x0..x1) {
            ring(c, hole, own)
            return
        }
        val cx = (x0 + x1) / 2f
        val cy = h / 2f
        plain()
        pen.color = colors.surfaceContainerLowest.copy(alpha = 0.8f).toArgb()
        c.drawCircle(cx, cy, r, pen)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.5f * u
        pen.color = alpha(own, 0.7f)
        c.drawCircle(cx, cy, r, pen)
        pen.color = colors.primary.copy(alpha = 0.28f).toArgb()
        c.drawCircle(cx, cy, r + 4.5f * u, pen)
        val i = icon?.takeUnless { it.isRecycled }
        if (i != null && x0 > 0f) picture(c, i, cx - r * 0.62f, cy - r * 0.62f, r * 1.24f, r * 0.34f) else platform.mark.draw(c, cx, cy, r * 1.05f, own, pen)
    }

    private fun ring(c: Canvas, hole: RectF, color: Int) {
        val r = max(hole.width(), hole.height()) / 2f
        plain()
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.6f * u
        pen.color = alpha(color, 0.85f)
        c.drawCircle(hole.centerX(), hole.centerY(), r + 3.5f * u, pen)
        pen.strokeWidth = 1f * u
        pen.color = alpha(color, 0.28f)
        c.drawCircle(hole.centerX(), hole.centerY(), r + 7f * u, pen)
    }

    // ---- the panel ----

    private fun panel(c: Canvas, side: Side, w: Float, h: Float, hole: RectF?, buttons: List<SideButton>) {
        val pad = 12f * u
        val state = readings.heat()
        val inDock = hole?.takeIf { it.left < w }
        // the row beside the camera, where the camera is about in the middle. Elsewhere everything starts after it
        val rowH = max(26f * u, if (inDock != null) inDock.height() + 14f * u else 0f)
        val above = 176f * u
        val rowY = (inDock?.centerY() ?: (pad + above + 6f * u + rowH / 2f)) - rowH / 2f
        val fits = rowY >= pad + 138f * u && h - pad - rowY - rowH >= 148f * u
        val x0 = if (inDock != null && !fits) max(pad, inDock.right + 8f * u) else pad
        dock.set(x0, pad, w - pad, h - pad)
        val rowTop = if (fits) rowY else pad + above + 6f * u

        header(c, dock.left, dock.top, dock.right)
        var y = dock.top + HEAD * u + 9f * u
        buttons(c, dock.left, y, dock.right, buttons)
        y += TOOL * u + 9f * u

        val rowX = if (inDock != null && fits) max(dock.left, inDock.right + 11f * u) else dock.left
        if (inDock != null && fits) ring(c, inDock, tint(state))
        if (side == Side.STATS) {
            speed(c, dock.left, y, dock.right, rowTop - 6f * u)
            status(c, rowX, rowTop, dock.right, rowTop + rowH, state)
            below(c, rowTop + rowH + 6f * u)
        } else {
            guide(c, dock.left, y, dock.right, rowTop - 6f * u)
            line(c, rowX, rowTop, dock.right, rowTop + rowH, state)
            keys(c, dock.left, rowTop + rowH + 6f * u, dock.right, dock.bottom)
        }
    }

    private fun header(c: Canvas, x0: Float, y: Float, x1: Float) {
        val s = HEAD * u
        val i = icon?.takeUnless { it.isRecycled }
        if (i != null) picture(c, i, x0, y, s, 9f * u) else {
            plain()
            pen.color = alpha(own, 0.20f)
            c.drawRoundRect(x0, y, x0 + s, y + s, 9f * u, 9f * u, pen)
            platform.mark.draw(c, x0 + s / 2f, y + s / 2f, 19f * u, own, pen)
        }
        val tx = x0 + s + 8f * u
        label(c, title, tx, y + 13.5f * u, 13f, text, SEMI, x1 - tx, small = 10.5f)
        label(c, platform.label, tx, y + 27f * u, 10.5f, own, MEDIUM, x1 - tx)
    }

    private fun buttons(c: Canvas, x0: Float, y: Float, x1: Float, buttons: List<SideButton>) {
        val gap = 6f * u
        val w = (x1 - x0 - gap * (BUTTONS - 1)) / BUTTONS
        val h = TOOL * u
        buttons.take(BUTTONS).forEachIndexed { i, b ->
            val x = x0 + i * (w + gap)
            val first = i == 0   // the menu, where everything else is
            plain()
            pen.color = (if (first) colors.primary else colors.surfaceContainerHighest).toArgb()
            c.drawRoundRect(x, y, x + w, y + h, 11f * u, 11f * u, pen)
            if (pressed == i) {
                pen.color = (if (first) colors.onPrimary else colors.onSurface).copy(alpha = 0.22f).toArgb()
                c.drawRoundRect(x, y, x + w, y + h, 11f * u, 11f * u, pen)
            }
            val on = (if (first) colors.onPrimary else colors.onSurface).toArgb()
            b.icon.draw(c, x + w / 2f, y + 16f * u, 17f * u, on, pen)
            label(c, b.label, x + w / 2f, y + h - 6.5f * u, 8.5f, on, MEDIUM, w - 2f * u, Paint.Align.CENTER, small = 6.5f)
            touch[i].set(x - gap / 2f, y - gap / 2f, x + w + gap / 2f, y + h + gap / 2f)
        }
    }

    private fun speed(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        card(c, x0, y0, x1, y1)
        val r = readings
        val l = x0 + INSET * u
        val e = x1 - INSET * u
        val n = if (!r.fresh) "–" else if (r.adding) whole(r.fps) + "→" + whole(r.shownFps) else whole(r.fps)
        val color = if (!r.fresh || r.fps >= 28f) text else if (r.fps >= 20f) WARM else HOT
        val size = if (n.length > 4) 20f else 27f
        val base = y0 + 28f * u
        val end = label(c, n, l, base, size, color, SEMI, e - l)
        val beside = e - end - 5f * u
        if (r.fresh) {
            val ms = String.format(Locale.ROOT, "%.1f ms", r.frameMs)
            label(c, if (r.adding && r.addedBy.isNotEmpty()) r.addedBy else "fps", end + 4f * u, base - 11f * u, 9f, quiet, MEDIUM, beside)
            label(c, ms, end + 4f * u, base, 9f, quiet, MEDIUM, beside)
        }
        val top = base + 7f * u
        if (y1 - top > 14f * u) chart(c, l, top, e, y1 - INSET * u * 0.8f)
    }

    private fun chart(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        val peak = history.max()
        val most = if (peak > 70f) 130f else if (peak > 38f) 65f else 40f
        val goal = if (most > 100f) 60f else 30f
        fun at(v: Float) = y1 - v.coerceIn(0f, most) / most * (y1 - y0)
        plain()
        pen.color = track
        c.drawRect(x0, at(goal) - 0.5f * u, x1, at(goal) + 0.5f * u, pen)
        if (filled < 2) return
        val step = (x1 - x0) / (HISTORY - 1)
        val start = x1 - (filled - 1) * step
        path.rewind()
        for (i in 0 until filled) {
            val v = history[(next - filled + i + HISTORY) % HISTORY]
            if (i == 0) path.moveTo(start, at(v)) else path.lineTo(start + i * step, at(v))
        }
        plain()
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.8f * u
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeJoin = Paint.Join.ROUND
        pen.color = own
        c.drawPath(path, pen)
        path.lineTo(x1, y1)
        path.lineTo(start, y1)
        path.close()
        shade(LinearGradient(0f, y0, 0f, y1, alpha(own, 0.30f), alpha(own, 0f), Shader.TileMode.CLAMP))
        c.drawPath(path, pen)
    }

    /** Beside the camera: how the phone takes it, and what draws. */
    private fun status(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, state: SideReadings.Heat) {
        val cy = (y0 + y1) / 2f
        val by = readings.driver
        val x = x0 + 18f * u
        Glyph.HEAT.draw(c, x0 + 7f * u, cy, 15f * u, tint(state), pen)
        label(c, state.label, x, if (by.isEmpty()) cy + 4f * u else cy - 1f * u, 11.5f, tint(state), SEMI, x1 - x, small = 9f)
        label(c, by, x, cy + 10f * u, 8.5f, quiet, MEDIUM, x1 - x, small = 7.5f)
    }

    /** The same place in the guide: the speed and the heat in one line. */
    private fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, state: SideReadings.Heat) {
        val r = readings
        val cy = (y0 + y1) / 2f
        plain()
        pen.color = tint(state)
        c.drawCircle(x0 + 3.5f * u, cy, 3.5f * u, pen)
        val speed = if (!r.fresh) "– fps" else (if (r.adding) whole(r.fps) + "→" + whole(r.shownFps) else whole(r.fps)) + " fps"
        val more = listOfNotNull(
            if (r.gpuPercent >= 0) "GPU ${r.gpuPercent}%" else if (r.gpuMs >= 0f) "GPU " + whole(r.gpuMs) + " ms" else null,
            if (r.batteryC.isNaN()) null else whole(r.batteryC) + "°",
        ).joinToString("  ")
        val x = x0 + 12f * u
        label(c, speed, x, cy - 1.5f * u, 11f, text, SEMI, x1 - x)
        label(c, more, x, cy + 10f * u, 9f, quiet, MEDIUM, x1 - x)
    }

    /** Heat, load and power, under the camera. They share the room there is. */
    private fun below(c: Canvas, top: Float) {
        val gap = 6f * u
        val room = dock.bottom - top - gap * 2
        val a = room * 0.375f
        val b = room * 0.355f
        heat(c, top, top + a)
        load(c, top + a + gap, top + a + gap + b)
        power(c, top + a + b + gap * 2, dock.bottom)
    }

    private fun heat(c: Canvas, y0: Float, y1: Float) {
        card(c, dock.left, y0, dock.right, y1)
        val r = readings
        val l = dock.left + INSET * u
        val w = dock.width() - INSET * u * 2
        val h = (y1 - y0 - 12f * u) / 2f
        val t = y0 + 6f * u
        degrees(c, l, t, h, "CPU", r.cpuC, 80f, 95f)
        degrees(c, l + w / 3f, t, h, "GPU", r.gpuC, 82f, 98f)
        degrees(c, l + w * 2f / 3f, t, h, "RAM", r.memoryC, 75f, 88f)
        degrees(c, l, t + h, h, "Body", r.bodyC, 39f, 43f)
        degrees(c, l + w / 3f, t + h, h, "Battery", r.batteryC, 38f, 42f)
        if (!r.watts.isNaN()) value(c, l + w * 2f / 3f, t + h, h, "Power", String.format(Locale.ROOT, if (r.watts < 9.95f) "%.1f W" else "%.0f W", r.watts), text)
        else if (!r.volts.isNaN()) value(c, l + w * 2f / 3f, t + h, h, "Voltage", String.format(Locale.ROOT, "%.1f V", r.volts), text)
    }

    private fun degrees(c: Canvas, x: Float, y: Float, h: Float, name: String, at: Float, warm: Float, hot: Float) =
        value(c, x, y, h, name, if (at.isNaN()) "–" else whole(at) + "°", if (at.isNaN()) quiet else if (at < warm) text else if (at < hot) WARM else HOT)

    private fun value(c: Canvas, x: Float, y: Float, h: Float, name: String, value: String, color: Int) {
        val room = (dock.width() - INSET * u * 2) / 3f - 3f * u
        label(c, name, x, y + h * 0.36f, 8.5f, quiet, MEDIUM, room)
        label(c, value, x, y + h * 0.88f, 13f, color, SEMI, room, small = 9f)
    }

    private fun load(c: Canvas, y0: Float, y1: Float) {
        card(c, dock.left, y0, dock.right, y1)
        val r = readings
        val h = (y1 - y0 - 11f * u) / 3f
        val t = y0 + 5f * u
        if (r.gpuPercent < 0 && r.gpuMs >= 0f) bar(c, t, h, "GPU", String.format(Locale.ROOT, "%.1f ms", r.gpuMs), r.gpuMs / 33.3f, busy(r.gpuMs / 33.3f))
        else bar(c, t, h, "GPU", percent(r.gpuPercent), r.gpuPercent / 100f, busy(r.gpuPercent / 100f))
        for (i in 0..1) {
            val y = t + h * (i + 1)
            if (r.coresNow.isEmpty()) {   // the clocks cannot be read: how busy they are
                val p = if (i == 0) r.cpuPercent else r.topThreadPercent
                bar(c, y, h, if (i == 0) "CPU" else "Top thread", percent(p), p / 100f, busy(p / 100f))
                continue
            }
            val known = i < r.coresNow.size && i < r.coresMax.size && r.coresMax[i] > 0.1f
            val part = if (known) r.coresNow[i] / r.coresMax[i] else 0f
            bar(c, y, h, if (i == 0) "CPU Mid" else "CPU Prime", if (known) String.format(Locale.ROOT, "%.1f/%.1f", r.coresNow[i], r.coresMax[i]) + " GHz" else "–", part, if (part < 0.65f) WARM else own)
        }
    }

    private fun power(c: Canvas, y0: Float, y1: Float) {
        card(c, dock.left, y0, dock.right, y1)
        val r = readings
        val h = (y1 - y0 - 11f * u) / 2f
        val t = y0 + 5f * u
        val end = bar(c, t, h, "Battery", percent(r.battery), r.battery / 100f, if (r.battery in 0..15) HOT else if (r.battery in 16..30) WARM else own)
        if (r.charging) Glyph.BOLT.draw(c, end + 7f * u, t + h * 0.42f, 10f * u, own, pen)
        val used = max(0L, r.ramTotal - r.ramFree)
        val part = if (r.ramTotal > 0L) used.toFloat() / r.ramTotal else 0f
        val game = if (r.gameBytes > 0L) String.format(Locale.ROOT, "Game %.1f GB", r.gameBytes / GB) else "RAM"
        bar(c, t + h, h, game, if (r.ramTotal > 0L) String.format(Locale.ROOT, "%.1f/%.0f GB", used / GB, r.ramTotal / GB) else "–", part, if (r.ramLow) HOT else if (part > 0.85f) WARM else own)
    }

    /** A name, its value and a bar under them, over the panel's whole width. @return where the name ends */
    private fun bar(c: Canvas, y: Float, h: Float, name: String, value: String, part: Float, color: Int): Float {
        val x0 = dock.left + INSET * u
        val x1 = dock.right - INSET * u
        val base = y + h * 0.58f
        val size = min(9.5f, h / u * 0.56f)
        style(size, SEMI)
        val room = x1 - x0 - min(type.measureText(value), (x1 - x0) * 0.62f) - 5f * u
        label(c, value, x1, base, size, text, SEMI, (x1 - x0) * 0.62f, Paint.Align.RIGHT)
        val end = label(c, name, x0, base, size, quiet, MEDIUM, room, small = 7f)
        val t = 2.6f * u
        val by = y + h * 0.76f
        plain()
        pen.color = track
        c.drawRoundRect(x0, by, x1, by + t, t / 2f, t / 2f, pen)
        val p = part.coerceIn(0f, 1f)
        if (p > 0.01f) {
            pen.color = color
            c.drawRoundRect(x0, by, x0 + max(t, (x1 - x0) * p), by + t, t / 2f, t / 2f, pen)
        }
        return end
    }

    private fun guide(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        card(c, x0, y0, x1, y1)
        val l = x0 + INSET * u
        val room = x1 - INSET * u - l
        label(c, "Open the menu", l, y0 + 16f * u, 10.5f, own, SEMI, room)
        val step = min(16f * u, (y1 - y0 - 22f * u) / max(1, hints.size))
        hints.forEachIndexed { i, s ->
            val y = y0 + 16f * u + step * (i + 1)
            plain()
            pen.color = alpha(own, 0.8f)
            c.drawCircle(l + 2f * u, y - 3f * u, 1.6f * u, pen)
            label(c, s, l + 8f * u, y, 9.5f, text, NORMAL, room - 8f * u, small = 7.5f)
        }
    }

    private fun keys(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        val rows = (keys.size + 1) / 2
        if (rows == 0) return
        card(c, x0, y0, x1, y1)
        val l = x0 + 7f * u
        val w = (x1 - 7f * u - l) / 2f
        val h = (y1 - y0 - 10f * u) / rows
        val capH = min(17f * u, h * 0.74f)
        val capW = 23f * u
        keys.forEachIndexed { i, k ->
            val x = l + (i % 2) * w
            val cy = y0 + 5f * u + h * (i / 2 + 0.5f)
            val p = k.picture
            if (p != null) {
                val s = min(h * 0.86f, capW)
                p.setBounds((x + (capW - s) / 2f).toInt(), (cy - s / 2f).toInt(), (x + (capW + s) / 2f).toInt(), (cy + s / 2f).toInt())
                p.draw(c)
            } else {
                plain()
                pen.color = key
                c.drawRoundRect(x, cy - capH / 2f, x + capW, cy + capH / 2f, 5f * u, 5f * u, pen)
                label(c, k.name, x + capW / 2f, cy + 3.3f * u, 9f, own, SEMI, capW - 3f * u, Paint.Align.CENTER, small = 6.5f)
            }
            val tx = x + capW + 4f * u
            if (p != null) {
                label(c, k.name, tx, cy - 0.5f * u, 8.5f, own, SEMI, w - capW - 6f * u)
                label(c, k.label, tx, cy + 8.5f * u, 8.5f, text, NORMAL, w - capW - 6f * u, small = 7f)
            } else label(c, k.label, tx, cy + 3.3f * u, 9f, text, NORMAL, w - capW - 6f * u, small = 7f)
        }
    }

    // ---- what they are made of ----

    private fun card(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        plain()
        pen.color = card
        c.drawRoundRect(x0, y0, x1, y1, 12f * u, 12f * u, pen)
    }

    private fun picture(c: Canvas, b: Bitmap, x: Float, y: Float, size: Float, round: Float) {
        c.save()
        path.rewind()
        path.addRoundRect(x, y, x + size, y + size, round, round, Path.Direction.CW)
        c.clipPath(path)
        plain()
        pen.isFilterBitmap = true
        val s = min(b.width, b.height)   // the middle of it, whatever its shape
        from.set((b.width - s) / 2, (b.height - s) / 2, (b.width + s) / 2, (b.height + s) / 2)
        box.set(x, y, x + size, y + size)
        c.drawBitmap(b, from, box, pen)
        c.restore()
    }

    private fun style(size: Float, weight: Typeface) {
        type.typeface = weight
        type.textSize = size * u
        type.fontFeatureSettings = "tnum"
    }

    /** Text in the room there is: smaller down to [small], then cut. @return where it ends */
    private fun label(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, weight: Typeface, room: Float, align: Paint.Align = Paint.Align.LEFT, small: Float = size): Float {
        style(size, weight)
        type.color = color
        type.textAlign = align
        var w = type.measureText(s)
        if (w > room && small < size) {
            type.textSize = max(small, size * room / w) * u
            w = type.measureText(s)
        }
        var shown = s
        if (w > room) {
            val n = type.breakText(s, true, max(0f, room - type.measureText("…")), null)
            shown = if (n <= 0) "" else s.substring(0, n).trimEnd() + "…"
            w = type.measureText(shown)
        }
        c.drawText(shown, x, y, type)
        return x + w
    }

    private fun plain() { pen.reset(); pen.isAntiAlias = true }
    private fun shade(s: Shader) { plain(); pen.shader = s }
    private fun alpha(color: Int, a: Float) = Color(color).copy(alpha = a).toArgb()
    private fun whole(v: Float) = String.format(Locale.ROOT, "%.0f", v)
    private fun percent(p: Int) = if (p >= 0) "$p%" else "–"
    private fun busy(part: Float) = if (part > 0.92f) HOT else if (part > 0.8f) WARM else own
    private fun tint(h: SideReadings.Heat) = when (h) {
        SideReadings.Heat.COOL -> COOL
        SideReadings.Heat.LIMITED, SideReadings.Heat.WARM -> WARM
        SideReadings.Heat.HOT, SideReadings.Heat.THROTTLING -> HOT
        SideReadings.Heat.UNKNOWN -> quiet
    }

    companion object {
        const val BUTTONS = 4
        private const val HISTORY = 48
        private const val PANEL_W = 168f   // beside a 16:9 picture on the phone it was drawn for
        private const val PANEL_H = 424f
        internal const val MIN_W = 80f
        private const val HEAD = 32f
        private const val TOOL = 42f
        private const val INSET = 9f
        private const val GB = 1024f * 1024f * 1024f
        private const val COOL = 0xFF7ADB95.toInt()
        private const val WARM = 0xFFFFC266.toInt()
        private const val HOT = 0xFFFF7A6B.toInt()
        private val NORMAL = Typeface.create(Typeface.DEFAULT, 400, false)
        private val MEDIUM = Typeface.create(Typeface.DEFAULT, 500, false)
        private val SEMI = Typeface.create(Typeface.DEFAULT, 650, false)

        /** The four choices, as every engine saves them. */
        @JvmStatic fun side(mode: Int): Side = Side.entries.getOrElse(mode) { Side.BLACK }
    }
}

/** The camera's hole in the view's own pixels, or null where there is none. */
private fun cameraOf(view: View): RectF? {
    val cut = view.rootWindowInsets?.displayCutout ?: return null
    val at = IntArray(2).also(view::getLocationInWindow)
    val r = RectF()
    cut.cutoutPath?.computeBounds(r, true)
    if (r.isEmpty) cut.boundingRects.firstOrNull { !it.isEmpty }?.let(r::set) ?: return null
    r.offset(-at[0].toFloat(), -at[1].toFloat())
    return r.takeUnless { it.isEmpty }
}
