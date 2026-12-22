package com.K1rAQu.Machlator

/**
 * How close the phone is to slowing down by its own sensors, on the scale of Android's thermal forecast (1 = it starts). For phones whose
 * forecast says nothing: OxygenOS answers 0.00-0.07 with the chip at 95 °C, and the thermal guard, the GPU boost's hold and the
 * placement of the threads never acted there. The runtime uses it only while the forecast is that low (perf_hint.cpp).
 */
internal object ChipHeat {
    /** NaN without any sensor. */
    fun of(cpu: Double?, gpu: Double?, shell: Double?): Float = listOfNotNull(
        // 85 °C is 0.75, where the thermal guard lets go; 93 °C is 0.90, where it begins.
        cpu?.let(::chip), gpu?.let(::chip),
        shell?.let { 0.5 + (it - 40) * 0.45 / 7 },  // 44 °C is 0.75, 46.5 °C is 0.92
    ).maxOrNull()?.coerceIn(0.0, 1.2)?.toFloat() ?: Float.NaN

    private fun chip(c: Double) = 0.5 + (c - 72) * 0.4 / 21
}
