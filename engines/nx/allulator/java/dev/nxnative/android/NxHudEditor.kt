package dev.nxnative.android

import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs

/** Moving the numbers over the running game (HudLayout.editor), by touch or with a controller, which SidePanel did before. [keys]: the buttons that agree and go back */
internal class NxHudEditor(private val a: GameActivity, private val hud: HudLayout, private val keys: () -> Pair<Int, Int>) {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var way = PadPanel.NONE
    private var steps = 0
    private val pressed = HashSet<Int>()

    val isOpen: Boolean get() = view != null

    fun open() {
        if (isOpen || !hud.shows()) return
        a.releaseGameInput()
        view = hud.editor { finish(it) }.also { a.rootView().addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
    }

    fun finish(save: Boolean) {
        val v = view ?: return
        view = null
        go(PadPanel.NONE)
        pressed.clear()
        hud.finish(save)
        a.rootView().removeView(v)
    }

    /** @return true: the key is not for the game */
    fun key(e: KeyEvent): Boolean {
        val pad = e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK) || KeyEvent.isGamepadButton(e.keyCode)
        val to = PadPanel.ofKey(e.keyCode)
        if (!isOpen || !pad && to == PadPanel.NONE || e.keyCode == KeyEvent.KEYCODE_BACK) return false
        val down = e.action == KeyEvent.ACTION_DOWN
        if (to != PadPanel.NONE) {
            if (e.repeatCount == 0) go(if (down) to else PadPanel.NONE)
            return true
        }
        // the end is at the release: the game would get that otherwise
        if (down) { pressed += e.keyCode; if (e.repeatCount == 0 && (e.keyCode == KeyEvent.KEYCODE_BUTTON_L1 || e.keyCode == KeyEvent.KEYCODE_BUTTON_R1)) hud.switchItem(); return true }
        if (!pressed.remove(e.keyCode)) return true
        val (yes, no) = keys()
        if (e.keyCode == yes) finish(true) else if (e.keyCode == no) finish(false)
        return true
    }

    /** @return true: the movement is not for the game */
    fun motion(e: MotionEvent): Boolean {
        if (!isOpen || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return false
        fun strong(hat: Int, stick: Int) = e.getAxisValue(hat).takeIf { abs(it) > 0.5f } ?: e.getAxisValue(stick)
        go(PadPanel.stick(strong(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X), strong(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y), way))
        return true
    }

    private val again = object : Runnable {
        override fun run() {
            hud.step(way)
            main.postDelayed(this, PadPanel.repeatDelay(steps++))
        }
    }

    private fun go(to: Int) {
        if (to == way) return
        way = to
        steps = 0
        main.removeCallbacks(again)
        if (to != PadPanel.NONE) again.run()
    }
}
