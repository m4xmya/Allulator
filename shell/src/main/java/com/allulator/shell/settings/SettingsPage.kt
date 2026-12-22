package com.allulator.shell.settings

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.allulator.core.GameEngine
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import com.allulator.shell.Owned
import com.allulator.ui.Place

/**
 * One page of settings.
 *
 * @param sources what it is made of. Every part is read on its engine's worker (null: the app's), and read again after each change.
 * @param topics show the topics as tabs (a game's settings) instead of one long list
 */
class SettingsPage(
    val title: String,
    val sources: List<Pair<GameEngine?, () -> List<SettingsSection>>>,
    val topics: Boolean = false,
    val note: String = "",
) {
    /** null until the first part is there */
    var sections by mutableStateOf<List<Owned>?>(null)
        private set

    /** Where the person is on the page, kept while a page above it is open. */
    var topic by mutableStateOf<Topic?>(null)
    val scroll = LazyListState()
    val place = Place()

    internal var turn = 0
        private set

    internal fun nextTurn(): Int = ++turn

    /** While a page is read again, its old rows stay until every part has answered, so it does not jump. */
    internal fun show(rows: List<Owned>, complete: Boolean) {
        if (complete || turn == 1) sections = rows
    }
}
