package com.winlator.cmod

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.allulator.core.Pads
import com.allulator.core.SharedDefaults
import com.winlator.cmod.inputcontrols.ExternalController
import com.winlator.cmod.inputcontrols.GamepadState
import com.winlator.cmod.winhandler.WinHandler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the controller settings of every game do to the controller that a Windows game sees. */
class WinePadTest : WineTest() {
    private fun key(code: Int, action: Int) = Pads.event(ctx, KeyEvent(1, 1, action, code, 0, 0, 7, 0, 0, InputDevice.SOURCE_GAMEPAD))

    private fun motion(trigger: Float): MotionEvent {
        val at = MotionEvent.PointerCoords().also { it.setAxisValue(MotionEvent.AXIS_LTRIGGER, trigger) }
        return MotionEvent.obtain(1, 2, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(at), 0, 0, 1f, 1f, 7, 0, InputDevice.SOURCE_JOYSTICK, 0)
    }

    @Test fun aButtonMadeATriggerIsHeldAlthoughTheTriggerRests() {
        SharedDefaults.prefs(ctx).edit().putString(Pads.MAP, "${KeyEvent.KEYCODE_BUTTON_L1}=${KeyEvent.KEYCODE_BUTTON_L2}").commit()
        val pad = ExternalController()
        assertTrue(pad.updateStateFromKeyEvent(key(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.ACTION_DOWN)))
        assertEquals(1f, pad.state.triggerL, 0f)
        assertTrue(pad.state.isPressed(ExternalController.IDX_BUTTON_L2.toInt()))
        assertFalse(pad.state.isPressed(ExternalController.IDX_BUTTON_L1.toInt()))
        ExternalController::class.java.getDeclaredMethod("processTriggerButton", MotionEvent::class.java).apply { isAccessible = true }.invoke(pad, motion(0f))
        assertEquals(1f, pad.state.triggerL, 0f)   // a stick that moves does not let go of it
        pad.updateStateFromKeyEvent(key(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.ACTION_UP))
        assertEquals(0f, pad.state.triggerL, 0f)
    }

    @Test fun aControllerThatOnlyTremblesIsNobodys() {
        val inUse = WinHandler::class.java.getDeclaredMethod("inUse", GamepadState::class.java).apply { isAccessible = true }
        fun used(change: GamepadState.() -> Unit) = inUse.invoke(null, GamepadState().apply(change)) as Boolean
        assertFalse(used { thumbLY = -0.04f; thumbRX = 0.12f; triggerL = 0.05f })
        assertTrue(used { setPressed(0, true) })
        assertTrue(used { dpad[2] = true })
        assertTrue(used { triggerR = 0.6f })
        assertTrue(used { thumbRY = -0.7f })
    }

    @Test fun aTriggersOwnKeyStaysSilent() {
        val pad = ExternalController()
        assertTrue(pad.updateStateFromKeyEvent(key(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.ACTION_DOWN)))
        assertEquals(0f, pad.state.triggerL, 0f)   // its axis says how far it is pressed
    }
}
