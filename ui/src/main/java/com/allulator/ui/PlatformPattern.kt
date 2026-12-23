package com.allulator.ui

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.max

/** The quiet pattern of a platform: on the bars beside a running game, and on the card of a game that has no picture. */
class PlatformPattern(private val platform: PlatformLook) {
    private val pen = Paint()

    /**
     * @param u one dp of the pattern
     * @param ground what is under it, for what is cut out of a shape
     */
    fun draw(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float, ground: Int) = when (platform) {
        PlatformLook.WINDOWS -> panes(c, x0, y0, x1, y1, u)
        PlatformLook.SWITCH2 -> pads(c, x0, y0, x1, y1, u, ground)
        PlatformLook.MAC -> screens(c, x0, y0, x1, y1, u)
        PlatformLook.ANDROID -> phones(c, x0, y0, x1, y1, u)
    }

    private fun fill(strength: Float) {
        pen.reset()
        pen.isAntiAlias = true
        pen.color = faded(platform.color, strength)
    }

    private fun line(width: Float, strength: Float) {
        fill(strength)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = width
    }

    /** Windows: panes in fours, some lit. */
    private fun panes(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val pane = 12f * u
        val gap = 2.5f * u
        grid(x0, y0, x1, y1, pane * 2 + gap + 13f * u) { x, y, n ->
            for (i in 0..3) {
                fill(if ((n * 5 + i * 3) % 7 == 0) LIT else 0.055f)
                val px = x + (i % 2) * (pane + gap)
                val py = y + (i / 2) * (pane + gap)
                c.drawRoundRect(px, py, px + pane, py + pane, 2.5f * u, 2.5f * u, pen)
            }
        }
    }

    /** Switch 2: the two halves of a controller, apart. */
    private fun pads(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float, ground: Int) {
        val wide = 9f * u
        val tall = 23f * u
        val r = wide * 0.5f
        grid(x0, y0, x1, y1, 41f * u) { x, y, n ->
            for (i in 0..1) {
                val px = x + i * (wide + 5f * u)
                fill(if (n % 5 == 0) LIT else QUIET)
                c.drawRoundRect(px, y, px + wide, y + tall, r, r, pen)
                pen.color = faded(ground, 0.9f)
                c.drawCircle(px + r, if (i == 0) y + r + 1.5f * u else y + tall - r - 1.5f * u, 1.9f * u, pen)
            }
        }
    }

    /** Mac: round-cornered screens, one behind the other. */
    private fun screens(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val step = 17f * u
        for (i in 1..(max(x1 - x0, y1 - y0) / step).toInt() + 2) {
            line(1.2f * u, if (i % 4 == 0) LIT else QUIET)
            val s = i * step
            c.drawRoundRect(x0 - s, y1 - s, x0 + s, y1 + s, 9f * u + s * 0.28f, 9f * u + s * 0.28f, pen)
        }
    }

    /** Android: phones upright. */
    private fun phones(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val wide = 15f * u
        val tall = 27f * u
        grid(x0, y0, x1, y1, 40f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            line(1.4f * u, lit + 0.03f)
            c.drawRoundRect(x, y, x + wide, y + tall, 4f * u, 4f * u, pen)
            fill(lit)
            c.drawCircle(x + wide / 2f, y + 4f * u, 1.2f * u, pen)
        }
    }

    private inline fun grid(x0: Float, y0: Float, x1: Float, y1: Float, step: Float, each: (Float, Float, Int) -> Unit) {
        var row = 0
        var y = y0 - step * 0.4f
        while (y < y1) {
            var col = 0
            var x = x0 - step * (if (row % 2 == 0) 0.35f else 0.85f)
            while (x < x1) {
                each(x, y, row * 3 + col * 2)
                x += step
                col++
            }
            y += step
            row++
        }
    }

    private companion object {
        const val LIT = 0.17f
        const val QUIET = 0.06f

        fun faded(color: Int, by: Float) = (color and 0xFFFFFF) or ((255 * by).toInt().coerceIn(0, 255) shl 24)
    }
}
