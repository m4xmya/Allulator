package com.allulator.shell.start

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.InputDevice
import com.allulator.core.PadFeel
import com.allulator.core.Pads
import kotlin.math.roundToInt

/** The beats of [EngageTime] in the hand: in the controller that was connected, or in the phone when that one has nothing that vibrates. */
internal class EngageFeel(private val ctx: Context, private val pad: Int) {
    /** @param at when, and [ms] how long, both in milliseconds of the design. [percent] how strong */
    internal class Beat(val at: Int, val ms: Int, val percent: Int)

    private var strength = 0
    private var fine = false
    private var next = 0
    private var motors: VibratorManager? = null

    fun start() {
        strength = Pads.rumble(ctx)
        if (strength == 0) return
        // the fine vibration of a PlayStation controller on its cable is told beat by beat, every other one has the whole line at once:
        // then a late picture does not make a late beat
        fine = PadFeel.rumble(pad, 0f, 0f, PadFeel.HOLD)
        if (fine) return
        motors = InputDevice.getDevice(pad)?.vibratorManager?.takeIf { it.vibratorIds.isNotEmpty() } ?: ctx.getSystemService(VibratorManager::class.java)
        val (ms, power) = line(strength)
        runCatching { motors?.vibrate(CombinedVibration.createParallel(VibrationEffect.createWaveform(ms, power, -1))) }   // it may be pulled out again just now
    }

    /** @param time where the animation is, as in [EngageTime] */
    fun at(time: Float) {
        while (fine && next < BEATS.size && time * 1000 >= BEATS[next].at) BEATS[next++].let {
            val s = it.percent * strength / 10_000f
            PadFeel.rumble(pad, s, s * 0.6f, real(it.ms))
        }
    }

    /** Ended before its time. */
    fun stop() {
        if (fine) PadFeel.rumble(pad, 0f, 0f, PadFeel.HOLD)
        fine = false
        runCatching { motors?.cancel() }
        motors = null
    }

    companion object {
        val BEATS = listOf(
            Beat(240, 90, 100), Beat(330, 20, 40), Beat(460, 30, 50), Beat(580, 25, 35), Beat(660, 25, 40), Beat(740, 25, 45), Beat(1100, 160, 70), Beat(2240, 20, 25),
        )

        private fun real(ms: Int) = (ms / EngageTime.SPEED).roundToInt()

        /** Pauses and beats in turns, in real milliseconds, and how strong each is, of 255. */
        fun line(strength: Int): Pair<LongArray, IntArray> {
            val ms = ArrayList<Long>()
            val power = ArrayList<Int>()
            var t = 0
            for (b in BEATS) {
                ms += (real(b.at) - t).toLong(); power += 0
                ms += real(b.ms).toLong(); power += b.percent * strength * 255 / 10_000
                t = real(b.at) + real(b.ms)
            }
            return ms.toLongArray() to power.toIntArray()
        }
    }
}
