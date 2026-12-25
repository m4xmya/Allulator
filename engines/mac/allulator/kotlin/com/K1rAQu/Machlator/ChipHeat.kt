package com.K1rAQu.Machlator

import kotlin.math.exp

/**
 * How close the phone is to slowing down by its own sensors, on the scale of Android's thermal forecast (1 = it starts). For phones whose
 * forecast says nothing: OxygenOS answers 0.00-0.07 with the chip at 95 °C, and the thermal guard, the GPU boost's hold and the
 * placement of the threads never acted there. The runtime uses it only while the forecast is that low (perf_hint.cpp).
 *
 * Android's forecast moves slowly, and what acts on it takes one look for the truth (heat_hold.hpp: 30 frames a second from 0.94 on, until
 * 0.75). One core of a chip that is well jumps to 95 °C for a moment and back. So the chip counts with what it has been over the last
 * [LASTING_MS], not with a single reading; the case is slow by itself.
 */
internal class ChipHeat {
    private var chip = Float.NaN
    private var at = 0L

    /** [now]: milliseconds of a clock that does not jump. NaN without any sensor. */
    fun look(now: Long, cpu: Double?, gpu: Double?, shell: Double?): Float {
        val read = of(cpu, gpu, null)
        val passed = now - at
        chip = when {
            read.isNaN() -> Float.NaN
            chip.isNaN() || passed !in 0..FORGET_MS -> read   // the first one, or the game was away
            else -> read + (chip - read) * exp(-passed.toFloat() / LASTING_MS)
        }
        at = now
        val case = of(null, null, shell)
        return if (chip.isNaN()) case else if (case.isNaN()) chip else maxOf(chip, case)
    }

    companion object {
        private const val LASTING_MS = 15_000L
        private const val FORGET_MS = 30_000L

        fun of(cpu: Double?, gpu: Double?, shell: Double?): Float = listOfNotNull(
            // 85 °C is 0.75, where the thermal guard lets go; 95 °C is 0.94, where it begins.
            cpu?.let(::chip), gpu?.let(::chip),
            shell?.let { 0.5 + (it - 40) * 0.45 / 7 },  // 44 °C is 0.75, 46.5 °C is 0.92
        ).maxOrNull()?.coerceIn(0.0, 1.2)?.toFloat() ?: Float.NaN

        private fun chip(c: Double) = 0.5 + (c - 72) * 0.4 / 21
    }
}
