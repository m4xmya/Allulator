package com.allulator.shell.start

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import com.allulator.ui.Accent
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The moments, in seconds of the design. The three sounds and the vibration have their beats at the same ones. */
internal object EngageTime {
    /** How fast the design's clock runs: at 0.8 the 2.31 seconds take 2.9. The sounds are made for this speed, so they are made anew when it changes. */
    const val SPEED = 0.8f
    /** The two halves hit each other. */
    const val HIT = 0.24f
    /** They catch, after a small jump back. */
    const val LATCH = 0.33f
    const val PAD = 0.46f
    val BUTTONS = floatArrayOf(0.58f, 0.66f, 0.74f)
    /** The camera flies back, and the whole screen becomes the A. */
    const val OUT = 0.86f
    const val LAND = 1.10f
    /** The camera dives into the A's screen, where the app is. */
    const val DIVE = 1.80f
    /** The app is there and can be moved. */
    const val HOME = 2.24f
    const val OVER = 2.31f
    /** With animations switched off this picture stands still, for [CALM_MS]. */
    const val STILL = 1.79f
    const val CALM_MS = 900
}

// Everything is drawn in the icon's own units, of which it has 108. These are its paths (allulator_icon_*_front).
private const val BODY = "M46.12,30.47 L61.88,30.47 A6.84,6.84 0 0 1 68.27,34.86 L80.16,65.68 A9.31,9.31 0 0 1 74.63,77.8 A9.31,9.31 0 0 1 62.39,71.07 L61.8,68.42 A2.85,2.85 0 0 0 59.02,66.19 " +
    "L48.98,66.19 A2.85,2.85 0 0 0 46.2,68.42 L45.61,71.07 A9.31,9.31 0 0 1 33.37,77.8 A9.31,9.31 0 0 1 27.84,65.68 L39.73,34.86 A6.84,6.84 0 0 1 46.12,30.47 Z"
private const val SCREEN = "M46.4,36.83 L61.6,36.83 A2.47,2.47 0 0 1 64.01,38.79 L65.8,47.15 A2.47,2.47 0 0 1 63.39,50.13 L44.61,50.13 A2.47,2.47 0 0 1 42.2,47.15 L43.99,38.79 A2.47,2.47 0 0 1 46.4,36.83 Z"
private const val SHINE = "M53.47,36.83 L46.4,36.83 A2.47,2.47 0 0 0 43.99,38.79 L42.2,47.15 A2.47,2.47 0 0 0 44.61,50.13 L49.12,50.13 Z"
private const val CROSS = "M40.32,55.2 L42.22,55.2 A0.8,0.8 0 0 1 43.02,56 L43.02,58.45 L45.47,58.45 A0.8,0.8 0 0 1 46.27,59.25 L46.27,61.15 A0.8,0.8 0 0 1 45.47,61.95 L43.02,61.95 L43.02,64.4 A0.8,0.8 0 0 1 42.22,65.2 " +
    "L40.32,65.2 A0.8,0.8 0 0 1 39.52,64.4 L39.52,61.95 L37.07,61.95 A0.8,0.8 0 0 1 36.27,61.15 L36.27,59.25 A0.8,0.8 0 0 1 37.07,58.45 L39.52,58.45 L39.52,56 A0.8,0.8 0 0 1 40.32,55.2 Z"
private val CROSS_AT = Offset(41.27f, 60.2f)
private val BUTTONS_AT = listOf(Offset(63.12f, 62.96f), Offset(66.73f, 56.78f), Offset(70.34f, 62.96f))
private const val BUTTON = 2.55f

/** The middle of the A, and of its screen. */
private val A = Offset(54f, 54.1f)
private const val A_SCREEN = 43.5f

/** Where the two halves meet, and how much of the drawing is as wide as the phone at the start. */
private const val SEAM = 54.58f
private const val MIDDLE = 58.05f
private const val WIDE = 38f

private fun path(data: String) = PathParser().parsePathString(data).toPath()
private fun mix(a: Float, b: Float, u: Float) = a + (b - a) * u
private fun part(x: Float) = x.coerceIn(0f, 1f)
private fun smooth(x: Float) = part(x).let { it * it * (3 - 2 * it) }
private fun slowing(x: Float) = 1 - (1 - part(x)).pow(3)
private const val TURN = (2 * PI).toFloat()

/** Something that was hit [s] seconds ago and swings out. */
private fun kick(s: Float, by: Float, fall: Float, turn: Float) = if (s < 0) 0f else by * exp(-s / fall) * sin(s * TURN / turn)

/** How far down a button is, [s] seconds after it was touched. */
private fun press(s: Float) = if (s < 0) 0f else if (s < 0.035f) s / 0.035f else exp(-(s - 0.035f) / 0.085f)

/** What the icon's ground does not say about the colours. [lit] a pressed D-pad, [lit2] a pressed button, [low] the side of a button, [mark] the crosses and dots, [hot] the light in the gap. */
private class EngageLook(
    start: Long, middle: Long, end: Long, edge: Long, screen: Long, pad: Long, button: Long, hot: Long, lit: Long, lit2: Long, low: Long, mark: Long, text: Long, slant: Boolean = false,
) {
    val body = Brush.linearGradient(
        listOf(Color(start), Color(middle), Color(end)), if (slant) Offset(32f, 32f) else Offset(54f, 30f), if (slant) Offset(76f, 80f) else Offset(54f, 78f),
    )
    val edge = Color(edge)
    val screen = Color(screen)
    val pad = Color(pad)
    val button = Color(button)
    val hot = Color(hot)
    val lit = Color(lit)
    val lit2 = Color(lit2)
    val low = Color(low)
    val mark = Color(mark)
    val text = Color(text)
    val ring = if (lit == lit2) this.lit else this.button
}

private fun Accent.engaged() = when (this) {
    Accent.BONE -> EngageLook(0xFFFBF8F1, 0xFFF1ECE2, 0xFFE6E0D3, 0xFFA39C8C, 0xFF1B2230, 0xFF15161B, 0xFFFF4B2B, 0xFFFF4B2B, 0xFFFF4B2B, 0xFFFFD9CF, 0xFFB4AC9B, 0xFFBDB5A4, 0xFFF4EFE2)
    Accent.ORANGE -> EngageLook(0xFF26201D, 0xFF1C1715, 0xFF120E0D, 0xFF000000, 0xFFFFD8B0, 0xFFFF6A22, 0xFFFFE9D2, 0xFFFF7A2F, 0xFFFFE9D2, 0xFFFF7A2F, 0xFF050404, 0xFF5A4337, 0xFF1D1512)
    Accent.LIME -> EngageLook(0xFF222819, 0xFF181D12, 0xFF0E120A, 0xFF000000, 0xFFD3F75A, 0xFFC8F23A, 0xFFC8F23A, 0xFFC8F23A, 0xFFF6FFD6, 0xFFF6FFD6, 0xFF040602, 0xFF4C5A2C, 0xFF161F00)
    Accent.SUNSET -> EngageLook(0xFFFFC24A, 0xFFFF6A3D, 0xFFF0306E, 0xFF8E1546, 0xFF2A1024, 0xFF1A0D14, 0xFF1A0D14, 0xFFFFF0C9, 0xFFFFF0C9, 0xFFFFF0C9, 0xFF8E1546, 0xFFB32A3F, 0xFFFFD9DF, slant = true)
    Accent.ICE -> EngageLook(0xFFB9F6FF, 0xFF49C4FF, 0xFF1A73F5, 0xFF0B3F9E, 0xFF08233F, 0xFF06131F, 0xFF06131F, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFF0B3F9E, 0xFF1560C8, 0xFFCDEBFF, slant = true)
    Accent.RED -> EngageLook(0xFFF2472F, 0xFFE33824, 0xFFD42A18, 0xFF8F1609, 0xFF3A0B07, 0xFFFFF3E2, 0xFFFFF3E2, 0xFFFFF3E2, 0xFFFFC24A, 0xFFFFC24A, 0xFF8F1609, 0xFFA81E10, 0xFF3A0B07)
}

/**
 * Where the drawing is on the screen: it begins close to the buttons, flies back until the whole A is there, and dives into the A's screen.
 * The app stands in that screen, so it has to know the same.
 *
 * @param dp pixels of one dp
 * @param look the part of an upright app that is in the middle of the A's screen, from 0 at its top to 1. The A's screen is wide, so it shows a quarter of it
 */
internal class EngageCamera(val size: Size, val dp: Float, private val look: Float = LOOK) {
    private val wide = size.width
    private val high = size.height
    val upright = high > wide * 0.85f
    /** A length of the design, which was drawn 960 wide, or 432 wide when it is upright. */
    val q = if (upright) wide / 432 else wide / 960
    /** Pixels of one unit at the start, and when the whole A is there. */
    val near = wide / WIDE
    private val far = if (upright) min(wide * 0.0127f, high * 0.01f) else min(high * 0.0126f, wide * 0.0061f)

    // the words: at the two sides of the A, or under it
    val small = max(13 * dp, 18 * q)
    private val beside = 24.6f * far + 0.025f * wide
    val letters = if (upright) min(wide * 0.139f, high * 0.085f) else min(wide * 0.0535f, (wide / 2 - beside - 0.03f * wide) / 4.4f)
    private val narrow = min(1f, high / wide / 1.5f)
    private val gap = max(12 * dp, 36 * q) * narrow
    private val under = max(10 * dp, 24 * q) * narrow
    /** Where the A comes to rest. */
    val rest = Offset(wide / 2, if (upright) (high - (47.3f * far + gap + 2 * letters + under + small * 1.35f)) / 2 + 23.65f * far else high / 2 - 14 * q)
    /** The first word ends at the first number, the second begins at the other one. Upright they are in the middle. */
    val sides = wide / 2 - beside to wide / 2 + beside
    val wordTop = if (upright) rest.y + 23.65f * far + gap else rest.y - 0.32f * letters
    val nameTop = if (upright) wordTop + 2 * letters + under else rest.y + 23.7f * far + max(16 * dp, 33 * q)

    /** Pixels of one unit now, and where the A's middle is. */
    var unit = near
        private set
    var x = 0f
        private set
    var y = 0f
        private set
    /** How much larger than at rest everything is while the camera dives. */
    var grown = 1f
        private set
    /** The app, made small around its upper left corner and moved. */
    var appScale = 1f
        private set
    var appAt = Offset.Zero
        private set

    fun at(t: Float) {
        unit = near
        x = wide / 2 + (A.x - SEAM) * near
        y = high / 2 + (A.y - MIDDLE) * near
        grown = 1f
        val tiny = max(23.6f * far / wide, 13.3f * far / high)
        appScale = tiny
        var appY = high * if (upright) look else 0.5f
        if (t >= EngageTime.OUT) {
            unit = near * (far / near).pow(part((t - EngageTime.OUT) / (EngageTime.LAND - EngageTime.OUT)).pow(2.1f))
            val w = (near - unit) / (near - far)
            x = mix(x, rest.x, w)
            y = mix(y, rest.y, w)
        }
        if (t >= EngageTime.LAND) {
            unit = far * (1 - kick(t - EngageTime.LAND, 0.13f, 0.10f, 0.34f))
            x = rest.x
            y = rest.y
        }
        if (t >= EngageTime.DIVE) {
            val v = part((t - EngageTime.DIVE) / (EngageTime.OVER - EngageTime.DIVE))
            val most = 1.15f * max(wide / 14.6f, high / 12.4f) / far
            grown = most.pow(v.pow(2.4f)) * (1 - 0.05f * sin(PI.toFloat() * part(v / 0.4f)))
            unit = far * grown
            appScale = min(1f, tiny * grown)
            val w = part((grown - 1) / (1 / tiny - 1))
            y = mix(rest.y + (A_SCREEN - A.y) * far, high / 2, w) + (A.y - A_SCREEN) * unit
            appY = mix(appY, high / 2, w)
        }
        appAt = Offset(x - wide / 2 * appScale, y + (A_SCREEN - A.y) * unit - appY * appScale)
    }
}

/** Home's games in a row, and the middle of most pages. */
internal const val LOOK = 0.37f
/** Home's grid begins at the top. */
internal const val LOOK_TOP = 0.15f

/** The app's place while the animation is there. Before the hit it goes back a little, then it is not seen, then it is in the A's screen, and at last everywhere. */
internal class EngageHole(val camera: EngageCamera) {
    private val screen = path(SCREEN)
    private val cut = Path()
    private val matrix = Matrix()

    /** The A's screen, in pixels. */
    fun at(t: Float): Path {
        camera.at(t)
        matrix.reset()
        matrix.translate(camera.x - A.x * camera.unit, camera.y - A.y * camera.unit)
        matrix.scale(camera.unit, camera.unit)
        cut.rewind()
        cut.addPath(screen)
        cut.transform(matrix)
        return cut
    }

    companion object {
        fun inside(t: Float) = t >= EngageTime.OUT && t < EngageTime.OVER
        fun seen(t: Float) = if (inside(t)) smooth((t - EngageTime.LAND - 0.10f) / 0.16f) else 1f
        /** Its size before the hit. */
        fun back(t: Float) = if (t in 0f..<EngageTime.HIT) 1 - 0.07f * (t / EngageTime.HIT).pow(1.9f) else 1f
    }
}

/** "Controller engaged": the picture at any moment. No clock and no sound in here. The app itself, which lies in the A's screen, is not drawn here either. */
internal class EngagePicture(private val accent: Accent, private val camera: EngageCamera, private val words: List<TextLayoutResult>, private val name: TextLayoutResult?) {
    private val look = accent.engaged()
    private val body = path(BODY)
    private val screen = path(SCREEN)
    private val shine = path(SHINE)
    private val cross = path(CROSS)
    private val halfWide = WIDE / 2 + 6
    private val halfHigh = WIDE / 2 * camera.size.height / camera.size.width + 6
    private val tab = "V${MIDDLE - 2.6f} h1.6 a0.8 0.8 0 0 1 0.8 0.8 v3.6 a0.8 0.8 0 0 1 -0.8 0.8 H$SEAM V${MIDDLE + halfHigh}"
    private val seam = path("M$SEAM ${MIDDLE - halfHigh} $tab")
    private val left = half(SEAM - halfWide)
    private val right = half(SEAM + halfWide)

    private fun half(x: Float) = path("M$x ${MIDDLE - halfHigh} H$SEAM $tab H$x Z")

    /** The outline of the A and of the whole screen, point for point from the top's middle, clockwise: one can become the other. */
    private val ofA: Array<Offset>
    private val ofScreen: Array<Offset>
    private val between = Path()

    init {
        val measure = PathMeasure().apply { setPath(body, false) }
        ofA = Array(POINTS) { measure.getPosition((A.x - 46.12f + measure.length * it / POINTS) % measure.length) }
        val w = halfWide - 2
        val h = halfHigh - 2
        ofScreen = Array(POINTS) {
            var d = 4 * (w + h) * it / POINTS
            if (d < w) return@Array Offset(SEAM + d, MIDDLE - h)
            d -= w
            if (d < 2 * h) return@Array Offset(SEAM + w, MIDDLE - h + d)
            d -= 2 * h
            if (d < 2 * w) return@Array Offset(SEAM + w - d, MIDDLE + h)
            d -= 2 * w
            if (d < 2 * h) Offset(SEAM - w, MIDDLE + h - d) else Offset(SEAM - w + d - 2 * h, MIDDLE - h)
        }
    }

    /** How far each half is from the middle, in pixels. */
    private fun apart(t: Float): Float {
        val jump = 17 * camera.q
        return when {
            t < EngageTime.HIT -> (camera.size.width / 2 + 40 * camera.dp) * (1 - part(t / EngageTime.HIT).pow(1.9f))
            t < EngageTime.LATCH -> jump * sin(PI.toFloat() * (t - EngageTime.HIT) / (EngageTime.LATCH - EngageTime.HIT))
            else -> max(0f, kick(t - EngageTime.LATCH, jump / 6, 0.03f, 0.09f))
        }
    }

    fun DrawScope.draw(t: Float) {
        if (t <= 0f || t >= EngageTime.OVER) return
        camera.at(t)
        val q = camera.q
        // the hit, the catch, every press and the landing shake what is on the screen
        val still = t >= EngageTime.DIVE
        val aside = if (still) 0f else q * (kick(t - EngageTime.PAD, -5f, 0.05f, 0.13f) + kick(t - EngageTime.BUTTONS[0], 3f, 0.04f, 0.1f) + kick(t - EngageTime.BUTTONS[1], 4f, 0.04f, 0.1f) + kick(t - EngageTime.BUTTONS[2], 5f, 0.04f, 0.1f))
        val down = if (still) 0f else q * (kick(t - EngageTime.HIT, 15f, 0.075f, 0.105f) + kick(t - EngageTime.LATCH, 5f, 0.05f, 0.08f) + kick(t - EngageTime.PAD, 6f, 0.05f, 0.12f) + kick(t - EngageTime.LAND, 9f, 0.07f, 0.12f))
        val nearer = if (still || t < EngageTime.HIT) 1f else 1 + 0.045f * exp(-(t - EngageTime.HIT) / 0.055f)
        withTransform({ translate(aside, down); scale(nearer, nearer, center) }) {
            val gap = apart(t)
            if (t >= EngageTime.HIT) ground(t)
            if (t >= EngageTime.LAND) { echoes(t - EngageTime.LAND); words(t) }
            icon { if (t < EngageTime.OUT) halves(t, gap) else whole(smooth(part((t - EngageTime.OUT) / (EngageTime.LAND - EngageTime.OUT)) / 0.62f)) }
            if (t >= EngageTime.HIT && t < EngageTime.OUT + 0.06f) waves(t, gap / camera.near)
            icon { controls(t, gap / camera.near) }
        }
    }

    /** [draw] in the icon's units, where the camera is. */
    private inline fun DrawScope.icon(crossinline draw: DrawScope.() -> Unit) =
        withTransform({ translate(camera.x - A.x * camera.unit, camera.y - A.y * camera.unit); scale(camera.unit, camera.unit, Offset.Zero) }) { draw() }

    private fun DrawScope.ground(t: Float) {
        val more = 60 * camera.dp   // the ground is shaken too, and must not show its end
        val from = Offset(-more, -more)
        val all = Size(size.width + 2 * more, size.height + 2 * more)
        if (t < EngageTime.OUT) { drawRect(look.hot, from, all); return }
        val reach = (size.width + size.height) / 4
        drawRect(Brush.linearGradient(listOf(accent.ground, accent.groundEnd), Offset(center.x - reach, center.y - reach), Offset(center.x + reach, center.y + reach)), from, all)
    }

    /** The landing sends the A's own outline over the ground, twice. */
    private fun DrawScope.echoes(since: Float) = icon {
        for (i in 0..1) {
            val s = (since - i * 0.07f) / 0.55f
            if (s <= 0 || s >= 1) continue
            val z = mix(1f, if (i == 0) 3f else 2.1f, slowing(s))
            scale(z, z, A) { drawPath(body, look.text, 0.75f * (1 - s), Stroke(2.4f * (1 - s).pow(1.5f) / z)) }
        }
    }

    /** They come out from behind the A. At the end they would be taller than the phone, but by then they are gone. */
    private fun DrawScope.words(t: Float) {
        val since = t - EngageTime.LAND
        val gone = 1 - smooth((t - EngageTime.DIVE - 0.12f) / 0.2f)
        if (gone <= 0) return
        val to = exp(-since / 0.075f) * cos(since * TURN / 0.42f)
        val upright = camera.upright
        val aside = if (upright) 0f else 150 * camera.q * to
        val down = if (upright) -70 * camera.q * to else 0f
        scale(camera.grown, camera.grown, camera.rest) {
            words.forEachIndexed { i, word ->
                val x = if (upright) (size.width - word.size.width) / 2 else if (i == 0) camera.sides.first - word.size.width + aside else camera.sides.second - aside
                val line = camera.wordTop + (if (upright) i * camera.letters else 0f) + 0.842f * camera.letters   // where Roboto's letters stand in a line of their own height
                drawText(word, look.text, Offset(x, line - word.firstBaseline + down), part((since - if (upright) i * 0.05f else 0f) / 0.05f) * gone)
            }
            if (name != null) {
                val line = camera.nameTop + 1.017f * camera.small + 12 * camera.dp * (1 - slowing((since - 0.16f) / 0.3f))
                drawText(name, look.text, Offset((size.width - name.size.width) / 2, line - name.firstBaseline), smooth((since - 0.16f) / 0.2f) * gone)
            }
        }
    }

    private fun DrawScope.halves(t: Float, gap: Float) {
        val d = gap / camera.near
        val side = 0.24f
        translate(-d + side) { drawPath(left, look.edge) }
        translate(d - side) { drawPath(right, look.edge) }
        translate(-d) { drawPath(left, look.body) }
        translate(d) { drawPath(right, look.body) }
        if (t >= EngageTime.HIT && gap <= 0.5f * camera.dp) {
            val fades = smooth((t - EngageTime.PAD) / (EngageTime.BUTTONS[2] - EngageTime.PAD))
            if (fades < 1) drawPath(seam, look.edge, 1 - fades, Stroke(0.16f))
        }
    }

    /** One body, [m] of the way from the full screen to the A. */
    private fun DrawScope.whole(m: Float) {
        val shape = if (m >= 1) body else between.apply {
            rewind()
            for (i in 0 until POINTS) {
                val x = mix(ofScreen[i].x, ofA[i].x, m)
                val y = mix(ofScreen[i].y, ofA[i].y, m)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        translate(0f, 3.6f * m) { drawPath(shape, Color.Black, 0.22f) }
        translate(0f, 1.5f * m) { drawPath(shape, look.edge) }
        drawPath(shape, look.body)
    }

    private fun DrawScope.controls(t: Float, d: Float) {
        val lcd = smooth((t - EngageTime.OUT) / 0.07f)
        if (lcd > 0) { drawPath(screen, look.screen, lcd); drawPath(shine, Color.White, 0.12f * lcd) }
        // the buttons lie flat on the A, and stand out when they are near
        val near = 1 - smooth(part((t - EngageTime.OUT) / (EngageTime.LAND - EngageTime.OUT)) / 0.62f)
        ring(t - EngageTime.PAD, CROSS_AT, 4.5f, 19f, look.lit, near)
        BUTTONS_AT.forEachIndexed { i, at -> ring(t - EngageTime.BUTTONS[i], at, 2.2f, 13f, look.ring, near) }
        // they slide on with the hit
        val slip = if (t < EngageTime.HIT) 0f else kick(t - EngageTime.HIT, 1.5f, 0.06f, 0.2f)
        translate(-d + slip) {
            val down = press(t - EngageTime.PAD)
            if (near > 0) translate(0f, 0.62f) { drawPath(cross, look.low, near) }
            translate(0f, 0.56f * down * near) { drawPath(cross, look.pad); if (down > 0) drawPath(cross, look.lit, down) }
        }
        translate(d - slip) {
            BUTTONS_AT.forEachIndexed { i, at ->
                val down = press(t - EngageTime.BUTTONS[i])
                if (near > 0) drawCircle(look.low, BUTTON, at.copy(y = at.y + 0.62f), near)
                val now = at.copy(y = at.y + 0.56f * down * near)
                drawCircle(look.button, BUTTON, now)
                if (down > 0) drawCircle(look.lit2, BUTTON, now, down)
            }
        }
    }

    private fun DrawScope.ring(since: Float, at: Offset, from: Float, to: Float, color: Color, seen: Float) {
        val s = since / 0.38f
        if (s >= 0 && s < 1 && seen > 0) drawCircle(color, mix(from, to, slowing(s)), at, seen, Stroke(1.5f * (1 - s).pow(1.4f)))
    }

    /** Small crosses and dots, there only while a wave goes through them. [d] how far apart the halves are, in units. */
    private fun DrawScope.waves(t: Float, d: Float) {
        val seen = 1 - part((t - EngageTime.OUT) / 0.06f)
        val unit = camera.near
        val nx = ceil(size.width / unit / STEP / 2).toInt() + 1
        val ny = ceil(size.height / unit / STEP / 2).toInt() + 1
        for (j in -ny..ny) for (i in -nx..nx) {
            val x = SEAM + (i + (j and 1) / 2f) * STEP
            val y = MIDDLE + j * STEP * 0.87f
            val off = x - SEAM
            if (d > 0.02f && (abs(off) < 1.2f || abs(y - MIDDLE) < 3.4f && off > 0 && off < 3.6f)) continue   // the gap stays clean
            var a = 0f
            var dx = 0f
            var dy = 0f
            for (w in WAVES) {
                val s = t - w.start
                if (s < 0) continue
                val ex = x - w.x
                val ey = (y - w.y) * w.flat
                val r = hypot(ex, ey).let { if (it == 0f) 1f else it }
                val front = (r - s * w.speed) / w.width
                if (abs(front) > 3) continue
                val v = w.strength * exp(-front * front) * exp(-s / (w.fall * 2.6f))
                a += v
                dx += ex / r * v
                dy += ey / r * v
            }
            if (a < 0.04f) continue
            val z = min(a, 1.2f) * 0.52f * unit
            val at = Offset(size.width / 2 + (off + dx * 0.8f + if (off > 0) d else -d) * unit, size.height / 2 + (y + dy * 0.8f - MIDDLE) * unit)
            if ((i + j) and 1 != 0) drawCircle(look.mark, z * 0.72f, at, seen)
            else {
                val thin = z * 0.34f
                drawRect(look.mark, Offset(at.x - z, at.y - thin), Size(z * 2, thin * 2), seen)
                drawRect(look.mark, Offset(at.x - thin, at.y - z), Size(thin * 2, z - thin), seen)
                drawRect(look.mark, Offset(at.x - thin, at.y + thin), Size(thin * 2, z - thin), seen)
            }
        }
    }

    private class Wave(val start: Float, val x: Float, val y: Float, val strength: Float, val speed: Float, val width: Float, val fall: Float, val flat: Float = 1f)

    private companion object {
        const val POINTS = 180
        const val STEP = 2.05f
        val WAVES = listOf(Wave(EngageTime.HIT, SEAM, MIDDLE, 1.25f, 62f, 3.1f, 0.16f, flat = 0.45f), Wave(EngageTime.PAD, CROSS_AT.x, CROSS_AT.y, 0.7f, 44f, 2.2f, 0.14f)) +
            BUTTONS_AT.mapIndexed { i, at -> Wave(EngageTime.BUTTONS[i], at.x, at.y, 0.55f, 40f, 1.9f, 0.12f) }
    }
}
