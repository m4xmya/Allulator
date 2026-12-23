package com.allulator.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.View
import kotlin.math.abs

/**
 * The view over a whole game window that draws beside the picture ([SideArt]) in one of four ways: nothing, a pattern at both sides, or the
 * picture at the right with the controls or the readings at its left. Each engine has its own one, which knows where the readings come from
 * and what the buttons do.
 */
abstract class SideView(ctx: Context, platform: PlatformLook) : View(ctx) {
    protected val art = SideArt(this, platform)
    private val picture = RectF()
    private var placed = false
    private var mode = BLACK

    init {
        setWillNotDraw(false)
        visibility = GONE
    }

    /** The buttons as they are now, the menu first. */
    protected abstract fun buttons(): List<SideButton>
    protected abstract fun pressed(button: Int)

    /** Whether the readings can be seen changed. */
    protected open fun watching(on: Boolean) = Unit

    fun setMode(m: Int) {
        val next = clamp(m)
        if (mode == next) return
        mode = next
        visibility = if (next == BLACK) GONE else VISIBLE
        watching(beside(next) && isAttachedToWindow)
        invalidate()
    }

    fun getMode(): Int = mode

    fun setPictureRect(x: Float, y: Float, w: Float, h: Float) {
        if (placed && abs(x - picture.left) < 0.5f && abs(y - picture.top) < 0.5f && abs(x + w - picture.right) < 0.5f && abs(y + h - picture.bottom) < 0.5f) return
        picture.set(x, y, x + w, y + h)
        placed = true
        invalidate()
    }

    /** A panel is on screen: a picture as wide as the screen leaves no room for it. */
    fun hasDock(): Boolean = beside(mode) && placed && picture.left >= SideArt.MIN_W * resources.displayMetrics.density

    /** Something the buttons show has changed. */
    fun refreshState() { if (beside(mode)) invalidate() }

    /** The game's name stands at the top of the panel. */
    fun setGameTitle(name: String?) {
        art.title = name.orEmpty().trim()
        invalidate()
    }

    /** @return true when there is a button of the panel */
    fun isButton(x: Float, y: Float): Boolean = hasDock() && x < picture.left && art.buttonAt(x, y) >= 0

    /** @return true when the touch was for a button of the panel */
    fun tap(x: Float, y: Float): Boolean {
        if (!isButton(x, y)) return false
        val button = art.buttonAt(x, y)
        art.press(button)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        pressed(button)
        return true
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        watching(beside(mode))
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        watching(false)
        art.gone()
    }

    override fun onDraw(canvas: Canvas) {
        if (mode != BLACK && placed) art.draw(canvas, SideArt.side(mode), picture, buttons())
    }

    companion object {
        const val BLACK = 0
        const val PATTERN = 1
        const val GUIDE = 2
        const val STATS = 3
        const val COUNT = 4

        @JvmStatic fun clamp(m: Int): Int = if (m in BLACK until COUNT) m else BLACK
        @JvmStatic fun beside(m: Int): Boolean = m == GUIDE || m == STATS

        private val PAUSE = SideButton(Glyph.PAUSE, "Pause")
        private val RESUME = SideButton(Glyph.RESUME, "Resume")
        @JvmField val MENU = SideButton(Glyph.MENU, "Menu")
        @JvmField val SIDE = SideButton(Glyph.SIDE, "Side")
        @JvmStatic fun pause(paused: Boolean): SideButton = if (paused) RESUME else PAUSE
    }
}
