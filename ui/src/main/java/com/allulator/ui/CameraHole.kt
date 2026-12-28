package com.allulator.ui

import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where the front camera's hole is. Many phones tell Android its real outline. Others, OnePlus' among them, only tell a box that begins at the
 * screen's edge and ends somewhere behind the hole, so that apps stay clear of it: a ring around that box is too large and beside the camera.
 */
internal object CameraHole {
    /** A phone whose box is known together with its hole, all in parts of the screen's short side. [far]: from the edge to the hole's middle */
    private class Known(val wide: Float, val deep: Float, val far: Float, val radius: Float)

    // Box and hole from LineageOS's files for these phones (config_mainBuiltInDisplayCutout and its RectApproximation)
    private val KNOWN = listOf(
        known(1272f, 77f, 141f, 83f, 41f),   // OnePlus 15
        known(1440f, 76f, 160f, 80f, 41f),   // OnePlus 12 and 13
    )
    private fun known(side: Float, wide: Float, deep: Float, far: Float, radius: Float) = Known(wide / side, deep / side, far / side, radius / side)

    // For a box of any other phone: the middle of what about forty phones have, 3 to 8 pixels from the truth on nearly all of them
    private const val FAR = 0.55f
    private const val RADIUS = 0.30f
    private const val CORNER = 0.60f

    /** Wider than this for its depth it is a notch, and drawn around as it is. */
    private const val NOTCH = 2.2f

    /** In the view's own pixels, or null where there is none. */
    fun of(view: View): RectF? {
        val cut = view.rootWindowInsets?.displayCutout ?: return null
        val screen = runCatching { view.context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds }.getOrNull() ?: return null
        val w = screen.width().toFloat()
        val h = screen.height().toFloat()
        val at = IntArray(2)
        // The outline counts from the screen's corner, the boxes from the window's
        val outline = cut.cutoutPath?.let(::shapes).orEmpty().minByOrNull { oblong(it) }
        val hole = if (outline != null) {
            view.getLocationOnScreen(at)
            holeIn(outline, w, h)
        } else {
            view.getLocationInWindow(at)
            holeIn(cut.boundingRects.firstOrNull { !it.isEmpty }?.let(::RectF) ?: return null, w, h)
        }
        return hole.apply { offset(-at[0].toFloat(), -at[1].toFloat()) }
    }

    /** The bounds of each closed line in it. Path.computeBounds gives one for all, with the points that only bend the curves. */
    fun shapes(path: Path): List<RectF> {
        val out = ArrayList<RectF>()
        val m = PathMeasure(path, true)
        val p = FloatArray(2)
        do {
            val length = m.length
            if (length <= 0f) continue
            val r = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (i in 0..STEPS) if (m.getPosTan(length * i / STEPS, p, null)) {
                r.left = min(r.left, p[0]); r.top = min(r.top, p[1]); r.right = max(r.right, p[0]); r.bottom = max(r.bottom, p[1])
            }
            if (r.width() > 2f && r.height() > 2f) out += r   // some phones add a line without a width
        } while (m.nextContour())
        return out
    }

    /** @param shape what the phone tells, on a screen of [w] by [h] */
    fun holeIn(shape: RectF, w: Float, h: Float): RectF {
        val left = shape.left <= 1f
        val top = shape.top <= 1f
        val right = shape.right >= w - 1f
        val bottom = shape.bottom >= h - 1f
        val sideways = left || right
        val upright = top || bottom
        if (!sideways && !upright) return RectF(shape)
        if (sideways && upright) {
            val r = RADIUS * min(shape.width(), shape.height())
            return around(
                if (left) shape.left + CORNER * shape.width() else shape.right - CORNER * shape.width(),
                if (top) shape.top + CORNER * shape.height() else shape.bottom - CORNER * shape.height(), r,
            )
        }
        val deep = if (sideways) shape.width() else shape.height()
        val wide = if (sideways) shape.height() else shape.width()
        if (wide > NOTCH * deep) return RectF(shape)
        val side = min(w, h)
        val phone = KNOWN.firstOrNull { abs(it.wide - wide / side) < SAME && abs(it.deep - deep / side) < SAME }
        val far = if (phone != null) phone.far * side else FAR * deep
        val r = if (phone != null) phone.radius * side else min(wide / 2f, RADIUS * deep)
        return when {
            left -> around(shape.left + far, shape.centerY(), r)
            right -> around(shape.right - far, shape.centerY(), r)
            top -> around(shape.centerX(), shape.top + far, r)
            else -> around(shape.centerX(), shape.bottom - far, r)
        }
    }

    private fun around(x: Float, y: Float, r: Float) = RectF(x - r, y - r, x + r, y + r)
    private fun oblong(r: RectF) = max(r.width(), r.height()) / min(r.width(), r.height())

    private const val STEPS = 72
    private const val SAME = 0.0016f   // two pixels of 1272
}
