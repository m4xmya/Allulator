package com.K1rAQu.Machlator

import android.content.Context
import android.graphics.Bitmap
import com.allulator.ui.Glyph
import com.allulator.ui.PlatformLook
import com.allulator.ui.SideButton
import com.allulator.ui.SideKey
import com.allulator.ui.SideReadings
import com.allulator.ui.SideView

/**
 * What stands beside the picture (the game's settings, Side bars): black, a pattern, or the picture at the right with the controls or the
 * readings beside it. How it looks is the same in all three engines and is in [SideView]; GameActivity has the readings.
 */
class AspectFrameView(ctx: Context) : SideView(ctx, PlatformLook.MAC) {
    interface Actions {
        fun openSettings()
        fun togglePause()
        fun toggleClean()
        fun cycleMode()
        fun isPaused(): Boolean
        fun isClean(): Boolean
    }

    private var actions: Actions? = null

    init {
        art.hints = listOf("Menu, up here", "Back on the phone", "Home on a controller")
        art.keys = KEYS.map { SideKey(com.allulator.core.Pads.cap(it.name), it.label) }
    }

    fun setActions(a: Actions?) { actions = a }

    fun setGameBranding(name: String, icon: Bitmap?) {
        // the edition says nothing beside the game itself, and the panel is narrow
        val short = name.trim().replace(Regex("\\s*(Ultimate(\\s+Edition)?|Director's Cut|Definitive Edition|Complete Edition).*$", RegexOption.IGNORE_CASE), "").trim()
        art.icon = icon
        setGameTitle(short.ifEmpty { name })
    }

    override fun buttons() = listOf(MENU, pause(actions?.isPaused() == true), if (actions?.isClean() == true) SHOW else CLEAN, SIDE)

    override fun pressed(button: Int) {
        val a = actions ?: return
        when (button) {
            0 -> a.openSettings()
            1 -> a.togglePause()
            2 -> a.toggleClean()
            else -> a.cycleMode()
        }
    }

    /** New readings, about twice a second. */
    fun updateStats(fill: SideReadings.() -> Unit) {
        art.readings.fill()
        art.advance()
        refreshState()
    }

    fun isGuideButton(x: Float, y: Float) = isButton(x, y)
    fun handleGuideTap(x: Float, y: Float) = tap(x, y)

    companion object {
        const val MODE_BLACK = 0
        const val MODE_PATTERN = 1
        const val MODE_RIGHT_GUIDE = 2
        const val MODE_RIGHT_STATS = 3
        const val MODE_COUNT = 4

        fun clampMode(m: Int): Int = clamp(m)
        fun isRightDocked(m: Int): Boolean = beside(m)

        private val CLEAN = SideButton(Glyph.EYE_OFF, "Clean")
        private val SHOW = SideButton(Glyph.EYE, "Show")
        private val KEYS = listOf(
            "A" to "Confirm", "B" to "Back", "X" to "Interact", "Y" to "Action", "LB" to "Skill", "RB" to "Attack",
            "LT" to "Aim", "RT" to "Fire", "LS" to "Move", "RS" to "Look", "View" to "Map", "Menu" to "Pause",
        ).map { (name, what) -> SideKey(name, what) }
    }
}
