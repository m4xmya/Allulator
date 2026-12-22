package com.allulator.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.allulator.core.GameMenuSource
import com.allulator.core.Pads
import com.allulator.core.SharedDefaults
import kotlin.math.abs

/**
 * The menu over a running game: the same one in every game, whatever runs it. It comes in from the left with Back (the button, or a
 * swipe from the screen's edge) or a controller's middle buttons, and everything in it can be reached with a controller alone.
 *
 * From the outside it is a plain [View], so a game window needs no Compose of its own. It is made at the first opening: a game that
 * is only played does not pay for it. The window hands it every key and every movement first ([key], [motion]).
 */
class GameMenu private constructor(private val activity: Activity, private val source: GameMenuSource) {
    private val main = Handler(Looper.getMainLooper())
    private val holder = object : FrameLayout(activity) {
        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (!hasWindowFocus) letGo()
        }
    }.apply { visibility = View.GONE }
    private var view: ComposeView? = null
    private val owner = Owner()
    private var before: View? = null
    internal val state = MenuState(activity, source, main) { close() }

    var isOpen = false
        private set

    /** Opens it. Nothing happens when it is open. */
    fun open() {
        if (isOpen || activity.isFinishing) return
        isOpen = true
        before = activity.currentFocus
        if (view == null) {
            val decor = activity.window.decorView
            if (decor.findViewTreeLifecycleOwner() == null) decor.setViewTreeLifecycleOwner(owner)
            if (decor.findViewTreeSavedStateRegistryOwner() == null) decor.setViewTreeSavedStateRegistryOwner(owner)
            view = ComposeView(activity).also {
                it.setViewTreeLifecycleOwner(owner)
                it.setViewTreeSavedStateRegistryOwner(owner)
                it.setContent { MenuUi(state) }
                holder.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        holder.visibility = View.VISIBLE
        holder.bringToFront()
        source.shown(true)
        state.open()
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        move(0)
        state.shown = false
        source.shown(false)
        main.postDelayed({
            if (isOpen) return@postDelayed
            holder.visibility = View.GONE
            before?.takeIf { it.isAttachedToWindow }?.requestFocus()
            before = null
        }, 260)   // after it has moved out
    }

    fun toggle() = if (isOpen) close() else open()

    /** Back: one page back in the menu, out of the menu, or into it. */
    fun back() = if (isOpen) state.back() else open()

    /** The rows are read again: something changed that the menu did not do itself. */
    fun refresh() { if (isOpen) state.read() }

    // ---- a controller ----

    private var held = 0
    private val both = Runnable { if (held == 3) openByPad() }

    /** A dialog or another app is in front: what is held now is let go of there, and never here. */
    private fun letGo() {
        held = 0
        main.removeCallbacks(both)
        move(0)
    }

    private fun openByPad() {
        toggle()
        if (isOpen) focus()
    }

    /** Leaves touch mode, so that rows can have the focus. @return whether it was in it */
    private fun focus(): Boolean {
        val v = view ?: return false
        if (!v.isInTouchMode && v.hasFocus()) return false
        v.requestFocusFromTouch()
        return true
    }

    /** Give it every key first, in the window's dispatchKeyEvent. @return true: the key is not for the game */
    fun key(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val which = SharedDefaults.menuButton(activity)
        if (Pads.opensMenu(activity, e)) {   // a button the person chose for it
            if (down && e.repeatCount == 0) openByPad()
            return true
        }
        when (e.keyCode) {
            KeyEvent.KEYCODE_BUTTON_MODE -> if (which != SharedDefaults.MENU_HELD) {
                if (down && e.repeatCount == 0) openByPad()
                return true
            }
            KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START -> if (which != SharedDefaults.MENU_HOME) {
                val bit = if (e.keyCode == KeyEvent.KEYCODE_BUTTON_START) 1 else 2
                val was = held
                held = if (down) held or bit else held and bit.inv()
                if (held == 3 && was != 3) main.postDelayed(both, HOLD_MS) else if (held != 3) main.removeCallbacks(both)
            }
        }
        if (!isOpen) return false
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_POWER -> return false
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, source.backKey -> if (!down && !e.isCanceled) state.back()
            source.confirmKey -> if (!focus() || !down) send(KeyEvent.KEYCODE_DPAD_CENTER, e.action)
            KeyEvent.KEYCODE_BUTTON_L1 -> if (down && e.repeatCount == 0) state.turn(-1)
            KeyEvent.KEYCODE_BUTTON_R1 -> if (down && e.repeatCount == 0) state.turn(1)
            else -> if (!KeyEvent.isGamepadButton(e.keyCode)) {
                if (e.keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_CENTER) focus()
                view?.dispatchKeyEvent(e)
            }
        }
        return true
    }

    /** Give it every movement first, in the window's dispatchGenericMotionEvent. @return true: it is not for the game */
    fun motion(e: MotionEvent): Boolean {
        if (!isOpen || !e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return false
        fun strong(hat: Int, stick: Int) = e.getAxisValue(hat).takeIf { abs(it) > 0.5f } ?: e.getAxisValue(stick)
        val x = strong(MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_X)
        val y = strong(MotionEvent.AXIS_HAT_Y, MotionEvent.AXIS_Y)
        // a stick that is let go of passes through small values: it moves on at more than half and stops below a third
        val enough = if (direction == 0) 0.55f else 0.35f
        move(when {
            maxOf(abs(x), abs(y)) < enough -> 0
            abs(x) > abs(y) -> if (x < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            else -> if (y < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        })
        return true
    }

    private var direction = 0
    private val again = object : Runnable {
        override fun run() {
            if (direction == 0) return
            send(direction, KeyEvent.ACTION_DOWN)
            main.postDelayed(this, AGAIN_MS)
        }
    }

    private fun move(to: Int) {
        if (to == direction) return
        val was = direction
        direction = to
        main.removeCallbacks(again)
        if (was != 0) send(was, KeyEvent.ACTION_UP)
        if (to == 0 || focus()) return   // the first push only shows where the focus is
        send(to, KeyEvent.ACTION_DOWN)
        main.postDelayed(again, FIRST_MS)
    }

    private fun send(code: Int, action: Int) {
        val now = SystemClock.uptimeMillis()
        view?.dispatchKeyEvent(KeyEvent(now, now, action, code, 0))
    }

    private class Owner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry get() = saved.savedStateRegistry
        fun start() { saved.performRestore(null); registry.currentState = Lifecycle.State.RESUMED }
        fun end() { if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED }
    }

    companion object {
        private const val HOLD_MS = 600L
        private const val FIRST_MS = 380L
        private const val AGAIN_MS = 110L

        /** Puts the menu, closed, over everything in [activity]'s window. Call it after setContentView. */
        @JvmStatic fun attach(activity: Activity, source: GameMenuSource): GameMenu {
            val menu = GameMenu(activity, source)
            menu.owner.start()
            menu.holder.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { menu.move(0); menu.main.removeCallbacksAndMessages(null); menu.owner.end(); menu.state.end() }
            })
            activity.addContentView(menu.holder, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            return menu
        }
    }
}
