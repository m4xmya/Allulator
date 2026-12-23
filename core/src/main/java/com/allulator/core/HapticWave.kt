package com.allulator.core

import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * The sound that moves a DualSense's handles: it takes them from the third and fourth channel of its sound output. A game asks for two motors,
 * a heavy one in the left handle and a light one in the right; each becomes a tone of its own, and a part of it goes to the other handle, as
 * a real motor shakes the whole controller. A Switch 2 game says how sharp a touch is instead, and that is the tone's height.
 *
 * Not for more than one thread at a time.
 */
internal class HapticWave(private val rate: Int) {
    private class Side { var want = 0f; var hertz = LOW; var now = 0f; var pitch = LOW; var turn = 0.0 }

    private val left = Side()
    private val right = Side()
    /** Frames until it ends by itself. */
    private var rest = 0L

    /** Nothing is heard any more. */
    val still: Boolean get() = left.want == 0f && right.want == 0f && left.now < QUIET && right.now < QUIET

    /** @param ms how long, or 0: until the next one */
    fun motors(heavy: Float, light: Float, ms: Int) = set(max(heavy, light * SHARED), if (heavy > 0f) LOW else HIGH, max(light, heavy * SHARED), if (light > 0f) HIGH else LOW, ms)

    /** @param sharp 0: dull and low, 1: sharp and high */
    fun touch(strength: Float, sharp: Float, ms: Int) = (DULL * (SHARP / DULL).pow(sharp.coerceIn(0f, 1f))).let { set(strength, it, strength, it, ms) }

    private fun set(l: Float, lHertz: Float, r: Float, rHertz: Float, ms: Int) {
        for ((side, want, hertz) in listOf(Triple(left, l, lHertz), Triple(right, r, rHertz))) {
            side.want = want.coerceIn(0f, 1f)
            // a tone that ends keeps its height while it fades
            if (side.want > 0f) side.hertz = hertz
            if (side.now < QUIET) side.pitch = side.hertz
        }
        rest = if (ms > 0) ms * rate / 1000L else Long.MAX_VALUE
    }

    /** Frames of four channels: nothing for the speaker, then the left and the right handle. */
    fun fill(out: ShortArray, gain: Float) {
        for (i in 0 until out.size / 4) {
            if (rest > 0) rest-- else { left.want = 0f; right.want = 0f }
            out[i * 4] = 0
            out[i * 4 + 1] = 0
            out[i * 4 + 2] = next(left, gain)
            out[i * 4 + 3] = next(right, gain)
        }
    }

    private fun next(s: Side, gain: Float): Short {
        // follows in a few thousandths of a second: a jump would be heard as a crack
        s.now += (s.want - s.now) * (1000f / (rate * if (s.want > s.now) RISE_MS else FALL_MS))
        s.pitch += (s.hertz - s.pitch) * (1000f / (rate * RISE_MS))
        s.turn += s.pitch / rate
        if (s.turn >= 1.0) s.turn -= 1.0
        return (sin(2 * PI * s.turn) * (s.now * gain).coerceAtMost(1f) * Short.MAX_VALUE).toInt().toShort()
    }

    companion object {
        const val LOW = 62f
        const val HIGH = 170f
        const val DULL = 55f
        const val SHARP = 240f
        const val SHARED = 0.35f
        private const val QUIET = 0.001f
        private const val RISE_MS = 2.5f
        private const val FALL_MS = 8f
    }
}
