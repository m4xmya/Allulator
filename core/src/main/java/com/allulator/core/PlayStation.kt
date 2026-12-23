package com.allulator.core

import android.view.InputDevice

/** What the buttons of a controller are called. The two of Sony's differ in one of them. */
enum class PadNames { XBOX, DUALSENSE, DUALSHOCK }

/** Sony's controllers. Android itself brings their buttons, sticks, motion sensors, light and plain vibration, by cable and by Bluetooth. */
object PlayStation {
    private const val SONY = 0x054C
    private const val DUALSENSE = 0x0CE6
    private const val DUALSENSE_EDGE = 0x0DF2
    private val DUALSHOCK_4 = intArrayOf(0x05C4, 0x09CC)

    @JvmStatic fun isOne(vendor: Int, product: Int): Boolean = feels(vendor, product) || vendor == SONY && product in DUALSHOCK_4
    @JvmStatic fun isOne(d: InputDevice?): Boolean = d != null && isOne(d.vendorId, d.productId)

    /** Whether it has triggers that push back and the fine vibration. A DualShock 4 has neither. */
    @JvmStatic fun feels(vendor: Int, product: Int): Boolean = vendor == SONY && (product == DUALSENSE || product == DUALSENSE_EDGE)

    fun names(d: InputDevice?): PadNames = if (!isOne(d)) PadNames.XBOX else if (feels(d!!.vendorId, d.productId)) PadNames.DUALSENSE else PadNames.DUALSHOCK

    /**
     * A platform's colour for the light bar. The colours are made for a screen, light and soft; as a light they would all be nearly white,
     * so most of the white in them is taken out.
     */
    fun light(color: Int): Int {
        val rgb = intArrayOf(color shr 16 and 255, color shr 8 and 255, color and 255)
        val white = rgb.min() * 4 / 5
        val top = (rgb.max() - white).coerceAtLeast(1)
        return rgb.fold(0xFF) { all, c -> all shl 8 or (c - white) * 255 / top }
    }
}
