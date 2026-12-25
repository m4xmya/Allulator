package com.allulator.retro

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.VibrationEffect
import android.os.VibratorManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.allulator.core.PadFeel
import com.allulator.core.Pads
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Where the controllers' state goes. */
internal fun interface PadSink {
    /** @param bits one for each button ([Bit]), @param lx the sticks from -32767 to 32767, @param l2 the triggers from 0 to 32767 */
    fun pad(port: Int, bits: Int, lx: Int, ly: Int, rx: Int, ry: Int, l2: Int, r2: Int)
}

/** The controllers in the player's hands, and the touch buttons, which are the first player's too. */
internal class Controllers(private val ctx: Context, private val console: Console, private val sink: PadSink) {
    private val players = console.players
    private class Pad(val port: Int) {
        var keys = 0
        var hats = 0
        val axes = FloatArray(6)
    }

    private val pads = LinkedHashMap<Int, Pad>()   // by the device's id
    private var touchBits = 0
    private val touchSticks = FloatArray(4)
    private var zone = Pads.deadZone(ctx, 0.12f)
    private var strength = Pads.rumble(ctx)

    fun reread() { zone = Pads.deadZone(ctx, 0.12f); strength = Pads.rumble(ctx) }

    /** The first free place, in the order they are used. One that is gone leaves its place. */
    private fun pad(device: Int): Pad = pads.getOrPut(device) {
        pads.keys.filter { InputDevice.getDevice(it) == null }.forEach(pads::remove)
        Pad((0 until players).firstOrNull { p -> pads.values.none { it.port == p } } ?: 0)
    }

    /** @return whether it was a controller's button */
    fun key(e: KeyEvent): Boolean {
        val bit = Buttons.bit(console, BITS[e.keyCode] ?: return false)
        if (!e.isFromSource(InputDevice.SOURCE_GAMEPAD) && !e.isFromSource(InputDevice.SOURCE_JOYSTICK) && !e.isFromSource(InputDevice.SOURCE_DPAD) && !Pads.isMapped(e)) return false
        val p = pad(e.deviceId)
        val down = e.action == KeyEvent.ACTION_DOWN
        p.keys = if (down) p.keys or (1 shl bit) else p.keys and (1 shl bit).inv()
        // A trigger that is only a button, or was made of one, is pressed all the way.
        if (bit == Bit.L2 && !hasAxis(e, true)) p.axes[4] = if (down) 1f else 0f
        if (bit == Bit.R2 && !hasAxis(e, false)) p.axes[5] = if (down) 1f else 0f
        send(p.port)
        return true
    }

    private fun hasAxis(e: KeyEvent, left: Boolean): Boolean = !Pads.isMapped(e) && InputDevice.getDevice(e.deviceId)?.let { d ->
        (if (left) LEFT_TRIGGER else RIGHT_TRIGGER).any { d.getMotionRange(it) != null }
    } == true

    fun motion(e: MotionEvent): Boolean {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return false
        val p = pad(e.deviceId)
        val (rx, ry) = Pads.right(e.device, e.source)
        p.axes[0] = Pads.axis(e.getAxisValue(MotionEvent.AXIS_X), zone)
        p.axes[1] = Pads.axis(e.getAxisValue(MotionEvent.AXIS_Y), zone)
        p.axes[2] = Pads.axis(e.getAxisValue(rx), zone)
        p.axes[3] = Pads.axis(e.getAxisValue(ry), zone)
        val d = e.device
        if (d != null && LEFT_TRIGGER.any { d.getMotionRange(it) != null }) p.axes[4] = LEFT_TRIGGER.maxOf(e::getAxisValue).coerceIn(0f, 1f)
        if (d != null && RIGHT_TRIGGER.any { d.getMotionRange(it) != null }) p.axes[5] = RIGHT_TRIGGER.maxOf(e::getAxisValue).coerceIn(0f, 1f)
        val x = e.getAxisValue(MotionEvent.AXIS_HAT_X)
        val y = e.getAxisValue(MotionEvent.AXIS_HAT_Y)
        p.hats = (if (x < -0.5f) 1 shl Bit.LEFT else 0) or (if (x > 0.5f) 1 shl Bit.RIGHT else 0) or (if (y < -0.5f) 1 shl Bit.UP else 0) or (if (y > 0.5f) 1 shl Bit.DOWN else 0)
        send(p.port)
        return true
    }

    fun touch(bits: Int, sticks: FloatArray) {
        touchBits = bits
        sticks.copyInto(touchSticks)
        send(0)
    }

    private fun send(port: Int) {
        val here = pads.values.filter { it.port == port }
        var bits = if (port == 0) touchBits else 0
        val a = FloatArray(6) { i -> if (port == 0 && i < 4) touchSticks[i] else 0f }
        for (p in here) {
            bits = bits or p.keys or p.hats
            for (i in 0..5) if (abs(p.axes[i]) > abs(a[i])) a[i] = p.axes[i]
        }
        if (a[4] > PRESSED) bits = bits or (1 shl Bit.L2)
        if (a[5] > PRESSED) bits = bits or (1 shl Bit.R2)
        if (bits shr Bit.L2 and 1 == 1) a[4] = max(a[4], if (here.any { it.axes[4] > 0 }) a[4] else 1f)
        if (bits shr Bit.R2 and 1 == 1) a[5] = max(a[5], if (here.any { it.axes[5] > 0 }) a[5] else 1f)
        fun n(i: Int) = (a[i] * 32767).roundToInt()
        sink.pad(port, bits, n(0), n(1), n(2), n(3), n(4), n(5))
    }

    /** Nothing is pressed any more: the menu is over the game, or another app. */
    fun letGo() {
        touchBits = 0
        touchSticks.fill(0f)
        for (p in pads.values) { p.keys = 0; p.hats = 0; p.axes.fill(0f) }
        for (port in 0 until players) sink.pad(port, 0, 0, 0, 0, 0, 0, 0)
    }

    // ---- vibration ----

    private val worker = Handler(HandlerThread("rumble").apply { start() }.looper)

    /** From the game's thread. Both 0..65535, until the next call. */
    fun rumble(port: Int, heavy: Int, light: Int) {
        val k = strength / 100f / 65535f
        val device = synchronized(this) { pads.entries.firstOrNull { it.value.port == port }?.key }
        worker.post { shake(device, heavy * k, light * k) }
    }

    private fun shake(id: Int?, heavy: Float, light: Float) {
        val off = heavy <= 0f && light <= 0f
        val device = id?.let(InputDevice::getDevice)
        if (device != null && (!off && PadFeel.rumble(device.id, heavy, light, LONG_MS.toInt()))) return
        // Without a controller, or with one that has no motors, the phone itself.
        val m = device?.vibratorManager?.takeIf { it.vibratorIds.isNotEmpty() } ?: (if (device == null) ctx.getSystemService(VibratorManager::class.java) else null) ?: return
        if (off) { m.cancel(); PadFeel.rumble(device?.id ?: -1, 0f, 0f, 0); return }
        fun effect(v: Float) = VibrationEffect.createOneShot(LONG_MS, (v * 255).roundToInt().coerceIn(1, 255))
        val ids = m.vibratorIds
        runCatching {
            if (device != null && ids.size >= 2) m.vibrate(android.os.CombinedVibration.startParallel().apply {
                if (heavy > 0) addVibrator(ids[0], effect(heavy))
                if (light > 0) addVibrator(ids[1], effect(light))
            }.combine()) else m.vibrate(android.os.CombinedVibration.createParallel(effect(max(heavy, light * 0.6f))))
        }
    }

    fun stop() { worker.post { shake(null, 0f, 0f) } }

    private companion object {
        const val PRESSED = 0.25f
        const val LONG_MS = 3_000L
        val LEFT_TRIGGER = intArrayOf(MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE)
        val RIGHT_TRIGGER = intArrayOf(MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS)

        /** Android names the buttons by their place on an Xbox controller: its A is where the cross is. */
        val BITS = mapOf(
            KeyEvent.KEYCODE_BUTTON_A to Bit.CROSS, KeyEvent.KEYCODE_BUTTON_B to Bit.CIRCLE, KeyEvent.KEYCODE_BUTTON_X to Bit.SQUARE, KeyEvent.KEYCODE_BUTTON_Y to Bit.TRIANGLE,
            KeyEvent.KEYCODE_BUTTON_L1 to Bit.L1, KeyEvent.KEYCODE_BUTTON_R1 to Bit.R1, KeyEvent.KEYCODE_BUTTON_L2 to Bit.L2, KeyEvent.KEYCODE_BUTTON_R2 to Bit.R2,
            KeyEvent.KEYCODE_BUTTON_THUMBL to Bit.L3, KeyEvent.KEYCODE_BUTTON_THUMBR to Bit.R3, KeyEvent.KEYCODE_BUTTON_SELECT to Bit.SELECT, KeyEvent.KEYCODE_BUTTON_START to Bit.START,
            KeyEvent.KEYCODE_DPAD_UP to Bit.UP, KeyEvent.KEYCODE_DPAD_DOWN to Bit.DOWN, KeyEvent.KEYCODE_DPAD_LEFT to Bit.LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to Bit.RIGHT,
        )
    }
}
