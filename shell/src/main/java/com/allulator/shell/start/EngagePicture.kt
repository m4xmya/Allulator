package com.allulator.shell.start

import androidx.compose.animation.core.CubicBezierEasing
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
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The moments, in seconds of the design. The three sounds and the vibration have their beats at the same ones. */
internal object EngageTime {
    /** How fast the design's clock runs: at 0.8 the 1.72 seconds take 2.15. The sounds are made for this speed, so they are made anew when it changes. */
    const val SPEED = 0.8f
    /** The two halves hit each other, and are one. */
    const val HIT = 0.24f
    /** The camera moves back, and the whole screen becomes the A. */
    const val OUT = 0.34f
    const val LAND = 0.68f
    /** The camera moves into the A's screen, where the app is. */
    const val DIVE = 1.30f
    /** The app is there and can be moved. */
    const val HOME = 1.62f
    const val OVER = 1.72f
    /** With animations switched off this picture stands still, for [CALM_MS]. */
    const val STILL = 1.29f
    const val CALM_MS = 900
}

/** What comes in, and what goes from one place to another. Nothing swings: only the hit is hard. */
private val COMING = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
private val MOVING = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

// Everything is drawn in the icon's own units, of which it has 108. These are its paths (allulator_icon_*_front).
private const val BODY = "M46.12,30.47 L61.88,30.47 A6.84,6.84 0 0 1 68.27,34.86 L80.16,65.68 A9.31,9.31 0 0 1 74.63,77.8 A9.31,9.31 0 0 1 62.39,71.07 L61.8,68.42 A2.85,2.85 0 0 0 59.02,66.19 " +
    "L48.98,66.19 A2.85,2.85 0 0 0 46.2,68.42 L45.61,71.07 A9.31,9.31 0 0 1 33.37,77.8 A9.31,9.31 0 0 1 27.84,65.68 L39.73,34.86 A6.84,6.84 0 0 1 46.12,30.47 Z"
private const val SCREEN = "M46.4,36.83 L61.6,36.83 A2.47,2.47 0 0 1 64.01,38.79 L65.8,47.15 A2.47,2.47 0 0 1 63.39,50.13 L44.61,50.13 A2.47,2.47 0 0 1 42.2,47.15 L43.99,38.79 A2.47,2.47 0 0 1 46.4,36.83 Z"
private const val SHINE = "M53.47,36.83 L46.4,36.83 A2.47,2.47 0 0 0 43.99,38.79 L42.2,47.15 A2.47,2.47 0 0 0 44.61,50.13 L49.12,50.13 Z"
private const val CROSS = "M40.32,55.2 L42.22,55.2 A0.8,0.8 0 0 1 43.02,56 L43.02,58.45 L45.47,58.45 A0.8,0.8 0 0 1 46.27,59.25 L46.27,61.15 A0.8,0.8 0 0 1 45.47,61.95 L43.02,61.95 L43.02,64.4 A0.8,0.8 0 0 1 42.22,65.2 " +
    "L40.32,65.2 A0.8,0.8 0 0 1 39.52,64.4 L39.52,61.95 L37.07,61.95 A0.8,0.8 0 0 1 36.27,61.15 L36.27,59.25 A0.8,0.8 0 0 1 37.07,58.45 L39.52,58.45 L39.52,56 A0.8,0.8 0 0 1 40.32,55.2 Z"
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
/** What the icon's ground does not say about the colours. [low] the side of a button. */
private class EngageLook(
    start: Long, middle: Long, end: Long, edge: Long, screen: Long, pad: Long, button: Long, low: Long, text: Long, slant: Boolean = false,
) {
    val body = Brush.linearGradient(
        listOf(Color(start), Color(middle), Color(end)), if (slant) Offset(32f, 32f) else Offset(54f, 30f), if (slant) Offset(76f, 80f) else Offset(54f, 78f),
    )
    val edge = Color(edge)
    val screen = Color(screen)
    val pad = Color(pad)
    val button = Color(button)
    val low = Color(low)
    val text = Color(text)
}

private fun Accent.engaged() = when (this) {
    Accent.BONE -> EngageLook(0xFFFBF8F1, 0xFFF1ECE2, 0xFFE6E0D3, 0xFFA39C8C, 0xFF1B2230, 0xFF15161B, 0xFFFF4B2B, 0xFFB4AC9B, 0xFFF4EFE2)
    Accent.ORANGE -> EngageLook(0xFF26201D, 0xFF1C1715, 0xFF120E0D, 0xFF000000, 0xFFFFD8B0, 0xFFFF6A22, 0xFFFFE9D2, 0xFF050404, 0xFF1D1512)
    Accent.LIME -> EngageLook(0xFF222819, 0xFF181D12, 0xFF0E120A, 0xFF000000, 0xFFD3F75A, 0xFFC8F23A, 0xFFC8F23A, 0xFF040602, 0xFF161F00)
    Accent.SUNSET -> EngageLook(0xFFFFC24A, 0xFFFF6A3D, 0xFFF0306E, 0xFF8E1546, 0xFF2A1024, 0xFF1A0D14, 0xFF1A0D14, 0xFF8E1546, 0xFFFFD9DF, slant = true)
    Accent.ICE -> EngageLook(0xFFB9F6FF, 0xFF49C4FF, 0xFF1A73F5, 0xFF0B3F9E, 0xFF08233F, 0xFF06131F, 0xFF06131F, 0xFF0B3F9E, 0xFFCDEBFF, slant = true)
    Accent.RED -> EngageLook(0xFFF2472F, 0xFFE33824, 0xFFD42A18, 0xFF8F1609, 0xFF3A0B07, 0xFFFFF3E2, 0xFFFFF3E2, 0xFF8F1609, 0xFF3A0B07)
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
    private val far = if (upright) min(wide * 0.0127f, high * 0.01f) else min(high * 0.0112f, wide * 0.0061f)

    // the controller's name stands under the A, and that it is connected under the name
    val large = max(20 * dp, 26 * q)
    val small = max(13 * dp, 17 * q)
    private val gap = max(12 * dp, 24 * q)
    private val under = max(3 * dp, 5 * q)
    /** Where the A comes to rest. */
    val rest = Offset(wide / 2, (high - (47.3f * far + gap + 1.2f * large + under + 1.2f * small)) / 2 + 23.65f * far)
    val nameTop = rest.y + 23.65f * far + gap
    val stateTop = nameTop + 1.2f * large + under

    /** Pixels of one unit now, and where the A's middle is. */
    var unit = near
        private set
    var x = 0f
        private set
    var y = 0f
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
        val tiny = max(23.6f * far / wide, 13.3f * far / high)
        appScale = tiny
        var appY = high * if (upright) look else 0.5f
        if (t >= EngageTime.OUT) {
            unit = near * (far / near).pow(MOVING.transform(part((t - EngageTime.OUT) / (EngageTime.LAND - EngageTime.OUT))))
            val w = (near - unit) / (near - far)
            x = mix(x, rest.x, w)
            y = mix(y, rest.y, w)
        }
        if (t >= EngageTime.DIVE) {
            val way = MOVING.transform(part((t - EngageTime.DIVE) / (EngageTime.OVER - EngageTime.DIVE)))
            val most = 1.15f * max(wide / 14.6f, high / 12.4f) / far
            unit = far * most.pow(way)
            // the app has its own size before the A's screen is larger than the phone, and slows down until then
            val w = part(way * ln(most) / ln(1 / tiny)).let { it * (2 - it) }
            appScale = tiny.pow(1 - w)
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

/** The app's place while the animation is there. It is under the two halves, then in the A's screen, and at last everywhere. */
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
        fun seen(t: Float) = if (inside(t)) smooth((t - EngageTime.LAND + 0.10f) / 0.14f) else 1f
    }
}

/** A connected controller: the picture at any moment. No clock and no sound in here. The app itself, which lies in the A's screen, is not drawn here either. */
internal class EngagePicture(private val accent: Accent, private val camera: EngageCamera, private val name: TextLayoutResult, private val state: TextLayoutResult) {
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

    /**
     * The outline of the A and of the whole screen, point for point from the top's middle, clockwise: one becomes the other. The screen's corners
     * go to the A's shoulders and feet, so its sides stay straight on the way.
     */
    private val ofA: Array<Offset>
    private val ofScreen: Array<Offset>
    private val between = Path()

    init {
        val measure = PathMeasure().apply { setPath(body, false) }
        val round = measure.length
        ofA = Array(POINTS) { measure.getPosition((A.x - 46.12f + round * it / POINTS) % round) }
        fun nearest(to: Offset) = round * ofA.indices.minBy { (ofA[it] - to).getDistanceSquared() } / POINTS
        val shoulder = nearest(Offset(66.9f, 32.4f))
        val foot = nearest(Offset(81f, 75.2f))
        val w = halfWide - 2
        val h = halfHigh - 2
        fun ofRight(far: Float) = when {
            far < shoulder -> Offset(w * far / shoulder, -h)
            far < foot -> Offset(w, mix(-h, h, (far - shoulder) / (foot - shoulder)))
            else -> Offset(w * (round / 2 - far) / (round / 2 - foot), h)
        }
        ofScreen = Array(POINTS) {
            val far = round * it / POINTS
            val at = if (far <= round / 2) ofRight(far) else ofRight(round - far).let { o -> Offset(-o.x, o.y) }
            Offset(SEAM + at.x, MIDDLE + at.y)
        }
    }

    /** How far each half is from the middle, in pixels. They come faster and faster, as two magnets do: the hit is what it is about. */
    private fun apart(t: Float) = (camera.size.width / 2 + 40 * camera.dp) * (1 - part(t / EngageTime.HIT).pow(1.5f))

    fun DrawScope.draw(t: Float) {
        if (t <= 0f || t >= EngageTime.OVER) return
        camera.at(t)
        val back = part((t - EngageTime.OUT) / (EngageTime.LAND - EngageTime.OUT))
        val shape = smooth(back / 0.7f)
        // the hit pushes everything towards the eye, once
        val nearer = if (t < EngageTime.HIT) 1f else 1.03f - 0.03f * COMING.transform(part((t - EngageTime.HIT) / (EngageTime.OUT - EngageTime.HIT)))
        scale(nearer, nearer, center) {
            if (t >= EngageTime.OUT) { ground(); words(t) }
            icon {
                val gap = apart(t) / camera.near
                if (t < EngageTime.HIT) halves(gap) else { whole(shape); seam(t) }
                controls(gap, shape, smooth((t - EngageTime.OUT) / 0.07f))
            }
        }
    }

    /** [draw] in the icon's units, where the camera is. */
    private inline fun DrawScope.icon(crossinline draw: DrawScope.() -> Unit) =
        withTransform({ translate(camera.x - A.x * camera.unit, camera.y - A.y * camera.unit); scale(camera.unit, camera.unit, Offset.Zero) }) { draw() }

    private fun DrawScope.ground() {
        val reach = (size.width + size.height) / 4
        drawRect(Brush.linearGradient(listOf(accent.ground, accent.groundEnd), Offset(center.x - reach, center.y - reach), Offset(center.x + reach, center.y + reach)))
    }

    /** Both lines are one thing: they come with the A, and go when the camera moves on. */
    private fun DrawScope.words(t: Float) {
        val since = (t - EngageTime.LAND + 0.12f) / 0.24f
        val seen = smooth(since) * (1 - smooth((t - EngageTime.DIVE) / 0.09f))
        if (seen <= 0) return
        val down = 12 * camera.dp * (1 - COMING.transform(part(since)))
        drawText(name, look.text, Offset((size.width - name.size.width) / 2, camera.nameTop + down), seen)
        drawText(state, look.text, Offset((size.width - state.size.width) / 2, camera.stateTop + down), 0.7f * seen)
    }

    private fun DrawScope.halves(gap: Float) {
        val side = 0.24f
        translate(-gap + side) { drawPath(left, look.edge) }
        translate(gap - side) { drawPath(right, look.edge) }
        translate(-gap) { drawPath(left, look.body) }
        translate(gap) { drawPath(right, look.body) }
    }

    /** The line where they met, until they are one. */
    private fun DrawScope.seam(t: Float) {
        val fades = smooth((t - EngageTime.HIT) / (EngageTime.OUT - EngageTime.HIT))
        if (fades < 1) drawPath(seam, look.edge, 1 - fades, Stroke(0.16f))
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

    /** @param gap how far apart the halves are; [flat] the buttons lie flat on the A, and stand out when they are near; [lcd] the A's screen */
    private fun DrawScope.controls(gap: Float, flat: Float, lcd: Float) {
        if (lcd > 0) { drawPath(screen, look.screen, lcd); drawPath(shine, Color.White, 0.12f * lcd) }
        translate(-gap) {
            if (flat < 1) translate(0f, 0.62f) { drawPath(cross, look.low, 1 - flat) }
            drawPath(cross, look.pad)
        }
        translate(gap) {
            for (at in BUTTONS_AT) {
                if (flat < 1) drawCircle(look.low, BUTTON, at.copy(y = at.y + 0.62f), 1 - flat)
                drawCircle(look.button, BUTTON, at)
            }
        }
    }

    private companion object { const val POINTS = 180 }
}
