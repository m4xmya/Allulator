package com.K1rAQu.Machlator

import android.content.Context
import android.os.VibratorManager
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import com.allulator.core.Pads
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** What is chosen for the controllers of every game ([Pads]), as a Mac game gets it. */
@Config(shadows = [ShadowGame::class], instrumentedPackages = ["com.K1rAQu.Machlator.MachlatorJni"])
class MacPadTest : MacTest() {
    private class State(val buttons: Int, val lx: Float, val ly: Float, val rx: Float, val ry: Float, val lt: Float, val rt: Float)
    private var got = State(0, 0f, 0f, 0f, 0f, 0f, 0f)
    private val pad = PhysicalGamepad({}) { b, lx, ly, rx, ry, lt, rt -> got = State(b, lx, ly, rx, ry, lt, rt) }
    private lateinit var connected: InputDevice

    @Before fun connect() {
        val b = Class.forName("android.view.InputDevice\$Builder").getDeclaredConstructor().newInstance()
        fun with(name: String, type: Class<*>, v: Any) { ReflectionHelpers.callInstanceMethod<Any>(b, name, ClassParameter.from(type, v)) }
        with("setId", Int::class.java, ID)
        with("setName", String::class.java, "Test pad")
        with("setSources", Int::class.java, InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)
        connected = ReflectionHelpers.callInstanceMethod(b, "build")
        for (axis in listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)) ReflectionHelpers.callInstanceMethod<Any>(connected, "addMotionRange",
            ClassParameter.from(Int::class.java, axis), ClassParameter.from(Int::class.java, InputDevice.SOURCE_JOYSTICK), ClassParameter.from(Float::class.java, -1f),
            ClassParameter.from(Float::class.java, 1f), ClassParameter.from(Float::class.java, 0f), ClassParameter.from(Float::class.java, 0f), ClassParameter.from(Float::class.java, 0f))
    }

    private fun choose(key: String, v: String) = (Pads.settings(ctx) + Pads.buttons(ctx).items).first { it.key == key }.let { (it as Setting.Choice).set.set(v) }

    private fun press(code: Int, action: Int = KeyEvent.ACTION_DOWN): Boolean {
        val e = Pads.event(ctx, KeyEvent(0, 0, action, code, 0, 0, ID, 300, 0, InputDevice.SOURCE_GAMEPAD))
        shadowOf(e as InputEvent).setDevice(connected)
        return pad.onKey(e)
    }

    private fun push(x: Float, y: Float) {
        val at = MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_X, x); setAxisValue(MotionEvent.AXIS_Y, y) }
        val e = Pads.motion(ctx, MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(at), 0, 0, 1f, 1f, ID, 0, InputDevice.SOURCE_JOYSTICK, 0))
        shadowOf(e as InputEvent).setDevice(connected)
        assertTrue(pad.onMotion(e))
    }

    @Test fun aChangedButtonIsTheNewOneForTheGame() {
        assertTrue(press(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(1 shl PadButtons.A, got.buttons)
        assertTrue(press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP))
        choose("pad_${KeyEvent.KEYCODE_BUTTON_A}", "${KeyEvent.KEYCODE_BUTTON_Y}")
        choose("pad_${KeyEvent.KEYCODE_BUTTON_L1}", "${KeyEvent.KEYCODE_BUTTON_L2}")
        choose("pad_${KeyEvent.KEYCODE_BUTTON_X}", "${Pads.NOTHING}")
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(1 shl PadButtons.Y, got.buttons)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        assertEquals(1f, got.lt)
        assertEquals(1 shl PadButtons.Y, got.buttons)
        press(KeyEvent.KEYCODE_BUTTON_X)
        assertEquals(1 shl PadButtons.Y, got.buttons)
        press(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.ACTION_UP)
        press(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.ACTION_UP)
        assertEquals(0, got.buttons)
        assertEquals(0f, got.lt)
        // The menu opens while buttons are held: all of them are let go of.
        press(KeyEvent.KEYCODE_BUTTON_A)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        pad.reset()
        assertEquals(0, got.buttons)
        assertEquals(0f, got.lt)
    }

    @Test fun theChosenDeadZoneIsUsed() {
        fun read() { pad.deadZone = Pads.deadZone(ctx, PhysicalGamepad.DEAD_ZONE) }
        read()
        push(0.1f, 0f)
        assertEquals(0f, got.lx)
        push(0.2f, 0f)
        assertEquals((0.2f - 0.12f) / 0.88f, got.lx, 0.001f)
        choose(Pads.DEAD_ZONE, "30")
        read()
        push(0.25f, 0f)
        assertEquals(0f, got.lx)
        push(1f, 0f)
        assertEquals(1f, got.lx)
        choose(Pads.DEAD_ZONE, "0")
        read()
        push(0.1f, 0f)
        assertEquals(0.1f, got.lx, 0.001f)
        push(0f, 0f)
        assertEquals(0f, got.lx)   // and not a number that is none
    }

    @Test fun noVibrationIsSilent() {
        val phone = (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        shadowOf(phone).run { setHasVibrator(true); setHasAmplitudeControl(false) }
        Rumble.attach(ctx)
        fun strength(v: String) { choose(Pads.RUMBLE, v); Rumble.strength = Pads.rumble(ctx) }
        strength("100")
        Rumble.play(200, 0, 120)
        assertTrue(shadowOf(phone).isVibrating)
        strength("0")
        assertFalse(shadowOf(phone).isVibrating)   // stops what runs
        Rumble.play(255, 255, 120)
        assertFalse(shadowOf(phone).isVibrating)
        // A motor without strength control leaves out what is weak.
        strength("40")
        Rumble.play(200, 0, 120)
        assertFalse(shadowOf(phone).isVibrating)
        Rumble.play(255, 0, 120)
        assertTrue(shadowOf(phone).isVibrating)
    }

    private companion object { const val ID = 7 }
}
