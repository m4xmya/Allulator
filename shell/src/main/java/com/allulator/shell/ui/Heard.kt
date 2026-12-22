package com.allulator.shell.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import com.allulator.ui.Cue
import com.allulator.ui.Sounds

private val DIRECTIONS = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.Tab)

private class Step(var asked: Boolean = false, var at: LayoutCoordinates? = null)

/**
 * Around the whole app: every step the focus makes is heard, on Home, on a page and in a sheet. Only a step the person took: a direction
 * was pressed and then something else had the focus. A page that opens gives its first row the focus by itself, and that is not heard.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.stepsHeard(sounds: Sounds): Modifier {
    val step = remember { Step() }
    return onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown) step.asked = e.key in DIRECTIONS
        false
    }.onFocusedBoundsChanged { now ->
        if (now == null || now === step.at) return@onFocusedBoundsChanged
        step.at = now
        if (step.asked) sounds.play(Cue.MOVE)
        step.asked = false
    }
}
