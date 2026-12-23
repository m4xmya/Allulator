package com.allulator.shell.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

/** The keys that mean "play" on a controller, a remote and a keyboard. */
val PLAY_KEYS = setOf(Key.ButtonA, Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

/** Y on a controller, Menu on a keyboard: the game's sheet. */
val MORE_KEYS = setOf(Key.ButtonY, Key.Menu)

/** The D-pad, and the left stick: Android makes these of it. */
val DIRECTIONS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

/** Opens the game's sheet with Y. (A already clicks: Android sends the centre key for a controller's A that nobody takes.) */
fun Modifier.moreKey(more: () -> Unit): Modifier = onKeyEvent {
    if (it.key !in MORE_KEYS) return@onKeyEvent false
    if (it.type == KeyEventType.KeyUp) more()
    true
}
