package com.allulator.core

import android.view.KeyEvent

/**
 * What a running game puts into the menu that every game has (com.allulator.ui.GameMenu). The menu draws it and moves in it; the
 * engine says what there is and does it. The rows are the same [Setting]s as on the settings pages, over the values that are in use now.
 *
 * Everything here, and every setter, is called on the main thread: a running game's settings are in its window. So nothing here may
 * take long. Only a [Setting.Task] runs on a worker thread.
 */
abstract class GameMenuSource {
    /** The game's name. */
    abstract val title: String

    /** What stands on the line under it, like "58 FPS" and "41 °C". Read every second while the menu is open. */
    open fun status(): List<String> = emptyList()

    /** All rows. Read when the menu opens and again after every change. */
    abstract fun sections(): List<SettingsSection>

    abstract val paused: Boolean
    abstract fun pause(on: Boolean)

    /** The menu is there now, or is gone. The game must let go of every button that is held, and of the mouse. */
    open fun shown(open: Boolean) = Unit

    /** What to say before the game is closed. */
    open val leaveNote: String get() = "What the game has not saved yet is lost."

    /** Ends the game and goes back to the library. The person has agreed to it. */
    abstract fun leave()

    /** The controller's buttons that agree and go back, for a game whose A and B are somewhere else. */
    open val confirmKey: Int get() = KeyEvent.KEYCODE_BUTTON_A
    open val backKey: Int get() = KeyEvent.KEYCODE_BUTTON_B
}
