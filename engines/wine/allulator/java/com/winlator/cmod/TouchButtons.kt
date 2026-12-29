package com.winlator.cmod

import android.content.SharedPreferences
import com.allulator.core.Option
import com.allulator.core.Pads
import com.winlator.cmod.inputcontrols.ControlsProfile
import com.winlator.cmod.inputcontrols.ExternalController

/**
 * The buttons on the screen of a Windows game: when they are there, and in which layout. A game for which nothing was chosen has [AUTO] and the
 * layout that was used last. Windows' own desktop has none until somebody asks for them.
 */
internal object TouchButtons {
    /** The game's own choice. The number of its layout is in [LAYOUT], as Winlator has it. */
    const val MODE = "touchButtons"
    const val LAYOUT = "controlsProfile"

    const val AUTO = "auto"
    const val ALWAYS = "on"
    const val NEVER = "off"

    const val TITLE = "Buttons on the screen"
    @JvmField val MODES = listOf(Option(AUTO, "Auto", "When no controller is connected"), Option(ALWAYS, "Always"), Option(NEVER, "Never", "A finger moves the mouse"))

    /** In the engine's preferences: the layout that was used last, and whether the buttons are drawn. */
    const val LAST = "touch_layout_last"
    const val DRAWN = "touch_buttons_drawn"
    /** The same from before 0.8.1: its place in the list of layouts. */
    private const val LAST_PLACE = "selected_profile_index"
    /** "Virtual Gamepad", which comes with the app. */
    private const val GAMEPAD = 3

    /** Whether a controller is connected; tests put their own here. */
    @JvmField var controller: () -> Boolean = { Pads.connected().any(ExternalController::isGameController) }

    @JvmStatic fun standard(isGame: Boolean) = if (isGame) AUTO else NEVER
    @JvmStatic fun mode(chosen: String?, isGame: Boolean): String = MODES.firstOrNull { it.value == chosen }?.value ?: standard(isGame)
    @JvmStatic fun shown(mode: String): Boolean = mode == ALWAYS || mode == AUTO && !controller()

    /** @param own what the game has in [LAYOUT]. null only when there is no layout at all */
    @JvmStatic fun layout(prefs: SharedPreferences, layouts: List<ControlsProfile>, own: String?): ControlsProfile? {
        fun number(id: Int?) = layouts.firstOrNull { it.id == id }
        return number(own?.toIntOrNull()) ?: number(prefs.getInt(LAST, 0)) ?: layouts.getOrNull(prefs.getInt(LAST_PLACE, -1)) ?: number(GAMEPAD) ?: layouts.firstOrNull()
    }

    /** Whether the layout gives a controller's buttons another meaning. That counts while the layout itself is out of sight. */
    @JvmStatic fun changesControllers(layout: ControlsProfile): Boolean = layout.loadControllers().any { it.controllerBindingCount > 0 }
}
