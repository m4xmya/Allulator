package com.allulator.core

import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 30 milliseconds of vibration for the two handles of a Razer Kishi with "Sensa HD" motors, as the controller takes it on its haptics
 * interface: output report 2 with a frame of bits, the highest first. The frame is its length in milliseconds (7 bits), then for the left and
 * the right handle a 1, four pairs of how strong (6 bits) and how high (7 bits, about 30 Hz and 2.9 more for each step), and two zeros.
 *
 * What the bytes mean was found out by github.com/Mokomis/rumblebridge (MIT), on a Kishi V3 Pro.
 */
internal object KishiFrame {
    const val MS = 30
    /** Where the motors shake most: a deep beat, about 59 Hz, and a finer one, about 132 Hz. */
    const val DEEP = 10
    const val FINE = 35
    private const val STRONGEST = 63
    private const val SIZE = 20

    /** One handle: how strong, 0 to 1, and how high. */
    class Side(val strength: Float, val pitch: Int)
    class Feel(val left: Side, val right: Side) {
        val still: Boolean get() = left.strength <= 0f && right.strength <= 0f
    }

    val STILL = Feel(Side(0f, DEEP), Side(0f, FINE))

    /** A heavy motor in the left handle and a light one in the right, 0 to 1. A part of each goes to the other handle, as with a real motor. */
    fun motors(heavy: Float, light: Float) = Feel(
        Side(lift(max(heavy, light * HapticWave.SHARED)), if (heavy > 0f) DEEP else FINE),
        Side(lift(max(light, heavy * HapticWave.SHARED)), if (light > 0f) FINE else DEEP),
    )

    /** A Switch 2 game's vibration. @param strength is lifted already. @param sharp 0: dull and low, 1: sharp and high */
    fun touch(strength: Float, sharp: Float) = Side(strength.coerceIn(0f, 1f), (DEEP + (FINE - DEEP) * sharp.coerceIn(0f, 1f)).roundToInt()).let { Feel(it, it) }

    /** The motors say little about a weak vibration. */
    private fun lift(v: Float) = v.coerceIn(0f, 1f).pow(0.75f)

    fun bytes(feel: Feel): ByteArray {
        val out = ByteArray(SIZE)
        out[0] = 2
        out[1] = (SIZE - 1).toByte()
        out[3] = 1
        out[4] = COMMAND
        var bit = 5 * 8
        fun put(value: Int, bits: Int) {
            for (i in bits - 1 downTo 0) { if (value shr i and 1 != 0) out[bit / 8] = (out[bit / 8].toInt() or (0x80 shr bit % 8)).toByte(); bit++ }
        }
        put(MS, 7)
        for (side in listOf(feel.left, feel.right)) {
            put(1, 1)
            val power = if (side.strength <= 0f) 0 else (side.strength * STRONGEST).roundToInt().coerceIn(1, STRONGEST)
            repeat(4) { put(power, 6); put(side.pitch, 7) }
            put(0, 2)
        }
        return out
    }

    /** The controller answers every frame that it plays. */
    fun isAnswer(b: ByteArray, size: Int) = size > 4 && b[0].toInt() == 1 && b[4] == COMMAND

    private const val COMMAND: Byte = 0x0E
}
