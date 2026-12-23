package com.allulator.shell.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester

/** Where a controller is on Home: on the games, or on the two buttons that lie over them. */
class HomeFocus {
    /** The game it was on last, in the view that is shown. With no games: the button that adds one. */
    var games by mutableStateOf(FocusRequester())
        internal set
    internal val gear = FocusRequester()
    internal val plus = FocusRequester()

    /** The gear or the plus has the focus. */
    var onButtons by mutableStateOf(false)
        internal set

    /**
     * The buttons are above the covers, so the search for the next cover would end at them in the middle of the grid. They only take the
     * focus while this is on, and it stays on until a game has the focus again: the way back from Settings leads to the gear.
     */
    internal var open = false

    /** Down from the games. */
    internal fun toButtons(): Boolean {
        open = true
        return gear.ask().also { if (!it) open = false }
    }

    internal fun toPlus(): Boolean = plus.ask()

    internal fun toGames(): Boolean = games.ask()

    private fun FocusRequester.ask() = runCatching { requestFocus(FocusDirection.Enter) }.getOrDefault(false)
}
