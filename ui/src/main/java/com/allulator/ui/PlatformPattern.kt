package com.allulator.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.max

/** The quiet pattern of a platform: on the bars beside a running game, and on the card of a game that has no picture. */
class PlatformPattern(private val platform: PlatformLook) {
    private val pen = Paint()
    private val path = Path()

    /**
     * @param u one dp of the pattern
     * @param ground what is under it, for what is cut out of a shape
     */
    fun draw(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float, ground: Int) = when (platform) {
        PlatformLook.WINDOWS -> panes(c, x0, y0, x1, y1, u)
        PlatformLook.SWITCH2 -> pads(c, x0, y0, x1, y1, u, ground)
        PlatformLook.MAC -> screens(c, x0, y0, x1, y1, u)
        PlatformLook.ANDROID -> phones(c, x0, y0, x1, y1, u)
        PlatformLook.PS1 -> discs(c, x0, y0, x1, y1, u)
        PlatformLook.PS2 -> towers(c, x0, y0, x1, y1, u)
        PlatformLook.PSP -> pockets(c, x0, y0, x1, y1, u)
        PlatformLook.VITA -> bubbles(c, x0, y0, x1, y1, u)
        PlatformLook.N64 -> peaks(c, x0, y0, x1, y1, u)
        PlatformLook.DS -> pairs(c, x0, y0, x1, y1, u, 22f, 22f)
        PlatformLook.N3DS -> pairs(c, x0, y0, x1, y1, u, 28f, 20f)
        PlatformLook.GAMECUBE -> cubes(c, x0, y0, x1, y1, u)
        PlatformLook.GBC -> cartridges(c, x0, y0, x1, y1, u, 20f, 22f)
        PlatformLook.GBA -> cartridges(c, x0, y0, x1, y1, u, 26f, 15f)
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

    /** PlayStation: discs, each with its hole. */
    private fun discs(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val r = 13f * u
        grid(x0, y0, x1, y1, 42f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            line(1.4f * u, lit + 0.03f)
            c.drawCircle(x + r, y + r, r, pen)
            c.drawCircle(x + r, y + r, r * 0.28f, pen)
            line(r * 0.34f, lit * 0.6f)
            c.drawCircle(x + r, y + r, r * 0.64f, pen)
        }
    }

    /** PlayStation 2: towers of different heights, side by side. */
    private fun towers(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val wide = 13f * u
        val step = 19f * u
        var n = 0
        var x = x0 - step * 0.3f
        while (x < x1) {
            val top = y1 - (y1 - y0) * TOWERS[n % TOWERS.size]
            fill(if (n % 4 == 1) LIT * 0.7f else QUIET)
            c.drawRoundRect(x, top, x + wide, y1 + wide, 2.5f * u, 2.5f * u, pen)
            x += step
            n++
        }
    }

    /** PS Vita: bubbles, large and small. */
    private fun bubbles(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        grid(x0, y0, x1, y1, 36f * u) { x, y, n ->
            val r = BUBBLES[n % BUBBLES.size] * u
            val lit = if (n % 5 == 0) LIT else QUIET
            fill(lit * 0.45f)
            c.drawCircle(x + 14f * u, y + 14f * u, r, pen)
            line(1.4f * u, lit + 0.03f)
            c.drawCircle(x + 14f * u, y + 14f * u, r, pen)
        }
    }

    /** PSP: the console lying down, its screen and a row of buttons. */
    private fun pockets(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        val wide = 32f * u
        val tall = 15f * u
        grid(x0, y0, x1, y1, 46f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            line(1.4f * u, lit + 0.03f)
            c.drawRoundRect(x, y, x + wide, y + tall, tall / 2f, tall / 2f, pen)
            fill(lit)
            c.drawRoundRect(x + 8f * u, y + 3f * u, x + wide - 8f * u, y + tall - 3f * u, 1.5f * u, 1.5f * u, pen)
        }
    }

    /** Nintendo 64: peaks, one before the other. */
    private fun peaks(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        grid(x0, y0, x1, y1, 38f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            shape(x + 2f * u, y + 25f * u, x + 14f * u, y + 3f * u, x + 26f * u, y + 25f * u)
            fill(lit * 0.45f)
            c.drawPath(path, pen)
            line(1.4f * u, lit + 0.03f)
            c.drawPath(path, pen)
        }
    }

    /** Nintendo DS and 3DS: the upper screen and the lower one, each [upper] and [lower] wide. */
    private fun pairs(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float, upper: Float, lower: Float) {
        val tall = 13f * u
        grid(x0, y0, x1, y1, 44f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            val middle = x + 15f * u
            fill(lit)
            c.drawRoundRect(middle - upper * u / 2f, y, middle + upper * u / 2f, y + tall, 2.5f * u, 2.5f * u, pen)
            line(1.4f * u, lit + 0.03f)
            c.drawRoundRect(middle - lower * u / 2f, y + tall + 3f * u, middle + lower * u / 2f, y + 2 * tall + 3f * u, 2.5f * u, 2.5f * u, pen)
        }
    }

    /** GameCube: cubes, seen from above one of their corners. */
    private fun cubes(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float) {
        grid(x0, y0, x1, y1, 40f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            val mx = x + 14f * u
            val my = y + 15f * u
            val w = 12f * u
            val h = 6.5f * u
            fill(lit * 0.6f)
            shape(mx, my - 2 * h, mx + w, my - h, mx, my, mx - w, my - h)
            c.drawPath(path, pen)
            line(1.4f * u, lit + 0.03f)
            shape(mx, my - 2 * h, mx + w, my - h, mx + w, my + h, mx, my + 2 * h, mx - w, my + h, mx - w, my - h)
            c.drawPath(path, pen)
            c.drawLine(mx - w, my - h, mx, my, pen)
            c.drawLine(mx + w, my - h, mx, my, pen)
            c.drawLine(mx, my, mx, my + 2 * h, pen)
        }
    }

    /** Game Boy Color and Advance: cartridges with their labels. */
    private fun cartridges(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, u: Float, wide: Float, tall: Float) {
        grid(x0, y0, x1, y1, 40f * u) { x, y, n ->
            val lit = if (n % 5 == 0) LIT else QUIET
            line(1.4f * u, lit + 0.03f)
            c.drawRoundRect(x, y, x + wide * u, y + tall * u, 2.5f * u, 2.5f * u, pen)
            fill(lit)
            c.drawRoundRect(x + 4f * u, y + 4f * u, x + (wide - 4f) * u, y + tall * 0.68f * u, 1.5f * u, 1.5f * u, pen)
        }
    }

    /** Puts a closed shape with these corners, x and y in turn, into [path]. */
    private fun shape(vararg at: Float) {
        path.rewind()
        path.moveTo(at[0], at[1])
        for (i in 2 until at.size step 2) path.lineTo(at[i], at[i + 1])
        path.close()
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
        val BUBBLES = floatArrayOf(13f, 6.5f, 10f, 4.5f, 8f, 12f, 5.5f)
        val TOWERS = floatArrayOf(0.34f, 0.62f, 0.45f, 0.8f, 0.28f, 0.55f, 0.7f)

        fun faded(color: Int, by: Float) = (color and 0xFFFFFF) or ((255 * by).toInt().coerceIn(0, 255) shl 24)
    }
}
