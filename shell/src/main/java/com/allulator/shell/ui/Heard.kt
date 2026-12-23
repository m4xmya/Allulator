package com.allulator.shell.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.platform.LocalFocusManager
import com.allulator.ui.Cue
import com.allulator.ui.Sounds

private val DIRECTIONS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Tab)

private val STEPS = mapOf(
    Key.DirectionUp to FocusDirection.Up, Key.DirectionDown to FocusDirection.Down, Key.DirectionLeft to FocusDirection.Left, Key.DirectionRight to FocusDirection.Right,
)
private val SIDES = mapOf(Key.DirectionLeft to -1f, Key.DirectionRight to 1f)

private class Step(var asked: Boolean = false, var side: Float = 0f, var at: LayoutCoordinates? = null)

/**
 * Around the whole app: every step the focus makes is heard, on Home, on a page and in a sheet. Only a step the person took: a direction
 * was pressed and then something else had the focus. A page that opens gives its first row the focus by itself, and that is not heard.
 * Where there is nothing further in that direction, that is heard too, once for a held button.
 *
 * @param on false while the app opens: a button only ends that
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.stepsHeard(sounds: Sounds, on: Boolean = true): Modifier {
    val step = remember { Step() }
    val focus = LocalFocusManager.current
    return onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown) { step.asked = on && e.key in DIRECTIONS; step.side = SIDES[e.key] ?: 0f }
        false
    }.onKeyEvent { e ->
        val to = STEPS[e.key] ?: return@onKeyEvent false
        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
        if (!focus.moveFocus(to) && e.nativeKeyEvent.repeatCount == 0 && on) sounds.play(Cue.EDGE, step.side)
        true
    }.onFocusedBoundsChanged { now ->
        if (now == null || now === step.at) return@onFocusedBoundsChanged
        step.at = now
        if (step.asked) {
            // a little higher at the top of the screen, a little lower at the bottom
            val height = now.findRootCoordinates().size.height
            val place = if (height > 0) (now.boundsInRoot().center.y / height).coerceIn(0f, 1f) else 0.5f
            sounds.play(Cue.MOVE, step.side, 1.03f - 0.06f * place)
        }
        step.asked = false
    }
}
