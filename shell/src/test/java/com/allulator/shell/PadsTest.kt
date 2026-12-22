package com.allulator.shell

import android.app.Application
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.allulator.core.EngineId
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.Topic
import com.allulator.shell.settings.topicPage
import com.allulator.shell.start.AGREEMENT_VERSION
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The controller, set once for every game: what the engines get, the rows, and the live test. */
class PadsTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val shared get() = SharedDefaults.prefs(app)

    private fun key(code: Int, action: Int = KeyEvent.ACTION_DOWN, scan: Int = 0, source: Int = InputDevice.SOURCE_GAMEPAD, held: Long = 0) =
        KeyEvent(1000, 1000 + held, action, code, 0, 0, 7, scan, 0, source)

    private fun motion(vararg axes: Pair<Int, Float>): MotionEvent {
        val at = MotionEvent.PointerCoords().also { for ((axis, v) in axes) it.setAxisValue(axis, v) }
        return MotionEvent.obtain(1, 2, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(at), 0, 0, 1f, 1f, 7, 0, InputDevice.SOURCE_JOYSTICK, 0)
    }

    private fun choose(row: String, value: String, rows: List<Setting>) = (rows.first { it.key == row } as Setting.Choice).set.set(value)
    private fun buttons() = Pads.buttons(app).items

    @Test fun nothingIsChangedByItself() {
        val a = key(KeyEvent.KEYCODE_BUTTON_A)
        assertSame(a, Pads.event(app, a))
        val m = motion(MotionEvent.AXIS_X to 0.5f)
        assertSame(m, Pads.motion(app, m))
        assertEquals(0.15f, Pads.deadZone(app, 0.15f), 0f)
        assertEquals(100, Pads.rumble(app))
    }

    @Test fun aChangedButtonIsTheOtherOneForTheGame() {
        choose("pad_${KeyEvent.KEYCODE_BUTTON_L1}", "${KeyEvent.KEYCODE_BUTTON_L2}", buttons())
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val e = Pads.event(app, key(KeyEvent.KEYCODE_BUTTON_L1, action))
            assertEquals(KeyEvent.KEYCODE_BUTTON_L2, e.keyCode)
            assertEquals(action, e.action)
            assertEquals(7, e.deviceId)
            assertTrue(Pads.isMapped(e))
            assertSame(e, Pads.event(app, e))   // once is enough
        }
        assertEquals(KeyEvent.KEYCODE_BUTTON_R1, Pads.event(app, key(KeyEvent.KEYCODE_BUTTON_R1)).keyCode)
        choose("pad_${KeyEvent.KEYCODE_BUTTON_L1}", "${KeyEvent.KEYCODE_BUTTON_L1}", buttons())
        assertTrue(Pads.map(app).isEmpty())
    }

    @Test fun theFourLettersTurnAround() {
        choose("pad_face", "1", buttons())
        assertEquals(KeyEvent.KEYCODE_BUTTON_B, Pads.event(app, key(KeyEvent.KEYCODE_BUTTON_A)).keyCode)
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, Pads.event(app, key(KeyEvent.KEYCODE_BUTTON_Y)).keyCode)
        choose("pad_${KeyEvent.KEYCODE_BUTTON_A}", "${KeyEvent.KEYCODE_BUTTON_R1}", buttons())
        assertEquals("2", (buttons().first() as Setting.Choice).value)
        choose("pad_face", "0", buttons())
        assertTrue(Pads.map(app).isEmpty())
        choose("pad_face", "1", buttons())
        (buttons().last() as Setting.Task).run.run(app, TaskInput("", null), Work(""))
        assertTrue(Pads.map(app).isEmpty())
    }

    @Test fun extraButtonsAreKnownByTheirScanCode() {
        Pads.met(app, Pads.button(key(KeyEvent.KEYCODE_UNKNOWN, scan = 708)))
        Pads.met(app, KeyEvent.KEYCODE_BUTTON_1)
        Pads.met(app, KeyEvent.KEYCODE_BUTTON_1)
        Pads.met(app, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(listOf(-708, KeyEvent.KEYCODE_BUTTON_1), Pads.extra(app))
        assertEquals("Extra button 2", Pads.name(app, KeyEvent.KEYCODE_BUTTON_1))
        choose("pad_-708", "${KeyEvent.KEYCODE_BUTTON_MODE}", buttons())
        assertTrue(Pads.opensMenu(app, key(KeyEvent.KEYCODE_UNKNOWN, scan = 708)))
        assertFalse(Pads.opensMenu(app, key(KeyEvent.KEYCODE_UNKNOWN, scan = 709)))
        assertFalse(Pads.opensMenu(app, key(KeyEvent.KEYCODE_UNKNOWN, scan = 708, source = InputDevice.SOURCE_KEYBOARD)))   // a keyboard's
    }

    @Test fun theSticks() {
        shared.edit().putBoolean(Pads.INVERT, true).commit()
        var e = Pads.motion(app, motion(MotionEvent.AXIS_X to 0.2f, MotionEvent.AXIS_Y to 0.4f, MotionEvent.AXIS_Z to 0.6f, MotionEvent.AXIS_RZ to 0.8f, MotionEvent.AXIS_GAS to 0.5f))
        assertEquals(-0.8f, e.getAxisValue(MotionEvent.AXIS_RZ), 0.001f)
        assertEquals(0.4f, e.getAxisValue(MotionEvent.AXIS_Y), 0.001f)
        shared.edit().putBoolean(Pads.EXCHANGE, true).commit()
        e = Pads.motion(app, motion(MotionEvent.AXIS_X to 0.2f, MotionEvent.AXIS_Y to 0.4f, MotionEvent.AXIS_Z to 0.6f, MotionEvent.AXIS_RZ to 0.8f, MotionEvent.AXIS_GAS to 0.5f))
        assertEquals(listOf(0.6f, 0.8f, 0.2f, -0.4f, 0.5f), listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_GAS).map { e.getAxisValue(it) })
        assertEquals(7, e.deviceId)

        choose(Pads.DEAD_ZONE, "20", Pads.settings(app))
        assertEquals(0.2f, Pads.deadZone(app, 0.15f), 0.001f)
        assertEquals(0f, Pads.axis(-0.2f, 0.2f), 0f)
        assertEquals(-0.5f, Pads.axis(-0.6f, 0.2f), 0.001f)
        assertEquals(1f, Pads.axis(1f, 0.2f), 0.001f)
        choose(Pads.DEAD_ZONE, "-1", Pads.settings(app))
        assertNull(Pads.chosenDeadZone(app))
    }

    @Test fun aBrokenMapIsNoMap() {
        assertEquals(mapOf(96 to 97), Pads.parse("96=97,,x=3,5,7=7,0=4"))
        assertEquals("96=97", Pads.write(mapOf(96 to 97, 98 to 98)))
    }

    @Test fun theTest() {
        AppPrefs(app).agreement = AGREEMENT_VERSION
        val now = Executor { it.run() }
        val model = Model(app, listOf(FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor")), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.activity = compose.activity
        model.prepare()
        compose.setContent { AllulatorUi(model) { } }
        compose.waitForIdle()
        fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }
        compose.runOnIdle { model.open(model.topicPage(app, Topic.CONTROLS)) }
        compose.waitForIdle()
        picture("controls")
        tap("Try your controller")
        val test = model.padTest!!
        compose.runOnIdle {
            assertTrue(test.key(key(KeyEvent.KEYCODE_BUTTON_X)))
            assertTrue(test.key(key(KeyEvent.KEYCODE_UNKNOWN, scan = 708)))
            assertTrue(test.motion(motion(MotionEvent.AXIS_X to -0.7f, MotionEvent.AXIS_Y to 0.3f, MotionEvent.AXIS_RTRIGGER to 0.6f, MotionEvent.AXIS_HAT_X to 1f)))
            assertFalse(test.key(key(KeyEvent.KEYCODE_BACK, source = InputDevice.SOURCE_KEYBOARD)))   // the phone's own
        }
        compose.waitForIdle()
        picture("pad-test")
        compose.onNodeWithText("Extra button 1").assertIsDisplayed()
        compose.onNodeWithText("Last pressed: D-pad right").performScrollTo().assertIsDisplayed()
        tap("Change the buttons")
        assertNull(model.padTest)   // its keys are the page's now
        compose.onNodeWithText("A, B, X and Y").assertIsDisplayed()
        compose.runOnIdle { model.back() }
        compose.waitForIdle()
        compose.runOnIdle { test.key(key(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_UP, held = 200)) }
        assertSame(test, model.padTest)
        compose.runOnIdle { test.key(key(KeyEvent.KEYCODE_BUTTON_B, KeyEvent.ACTION_UP, held = 900)) }
        assertNull(model.padTest)
    }
}
