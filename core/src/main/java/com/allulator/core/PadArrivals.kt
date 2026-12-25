package com.allulator.core

import android.content.Context
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice

/**
 * Which controller has only just been connected. A controller goes by its descriptor: its id is a new one after every connection.
 * Bluetooth drops out for a moment now and then, so one that comes back within [awayMs] was never gone.
 */
class PadArrivals(private val awayMs: Long = 5000) {
    /** The ones that are here, with null, and the ones that went, with the time. */
    private val known = HashMap<String, Long?>()

    /** The app comes to the front: what is connected now is not new. */
    fun begin(here: Collection<String>) {
        known.clear()
        here.forEach { known[it] = null }
    }

    /** @return those of [here] that are new, each once */
    fun look(here: Collection<String>, now: Long): List<String> {
        for ((pad, gone) in known.toList()) if (gone == null && pad !in here) known[pad] = now
        return here.distinct().filter { pad ->
            val new = pad !in known || known[pad]?.let { now - it >= awayMs } == true
            known[pad] = null
            new
        }
    }
}

/** Tells of each controller that is connected between [start] and [stop]. Main thread. */
class PadWatch(ctx: Context, private val came: (InputDevice) -> Unit) {
    private val inputs = ctx.applicationContext.getSystemService(InputManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val arrivals = PadArrivals()
    private val look = Runnable {
        val here = Pads.connected()
        val new = arrivals.look(here.map { it.descriptor }, SystemClock.elapsedRealtime())
        here.firstOrNull { it.descriptor in new }?.let(came)
    }
    private val listener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = soon()
        override fun onInputDeviceRemoved(id: Int) = soon()
        override fun onInputDeviceChanged(id: Int) = Unit
    }

    /** One controller comes as several devices, one after the other. [PadFeel] waits for that too, and has it ready by then. */
    private fun soon() {
        main.removeCallbacks(look)
        main.postDelayed(look, 400)
    }

    fun start() {
        arrivals.begin(Pads.connected().map { it.descriptor })
        inputs.registerInputDeviceListener(listener, main)
    }

    fun stop() {
        inputs.unregisterInputDeviceListener(listener)
        main.removeCallbacks(look)
    }
}
