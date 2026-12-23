package com.allulator.shell.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.Radius
import kotlinx.coroutines.launch

/** What makes long texts work with a controller: nothing in them can have the focus, so nothing would scroll them. */
private val STEP = 200.dp

/** A long text. It has the focus itself, and up and down move it until its end; then they go on to what is beside it. */
@Composable
fun Modifier.readable(state: ScrollableState): Modifier {
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { STEP.toPx() }
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }
        .onKeyEvent { e ->
            val by = when (e.key) { Key.DirectionDown -> step; Key.DirectionUp -> -step; else -> return@onKeyEvent false }
            if (if (by > 0) !state.canScrollForward else !state.canScrollBackward) return@onKeyEvent false
            if (e.type == KeyEventType.KeyDown) scope.launch { state.animateScrollBy(by) }
            true
        }
        .border(1.dp, if (focused) MaterialTheme.colorScheme.outline else Color.Transparent, Radius.cover)
        .focusable()
}

/** Things with a text around them, in a sheet: up and down go from one to the next, and where there is none they move the text, to its end. */
@Composable
fun Modifier.scrollsAtItsEnds(state: ScrollableState): Modifier {
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val sounds = LocalSounds.current
    val step = with(LocalDensity.current) { STEP.toPx() }
    return onKeyEvent { e ->
        val down = when (e.key) { Key.DirectionDown -> true; Key.DirectionUp -> false; else -> return@onKeyEvent false }
        if (e.type == KeyEventType.KeyDown && !focus.moveFocus(if (down) FocusDirection.Down else FocusDirection.Up)) {
            if (if (down) state.canScrollForward else state.canScrollBackward) scope.launch { state.animateScrollBy(if (down) step else -step) }
            else if (e.nativeKeyEvent.repeatCount == 0) sounds.play(Cue.EDGE)
        }
        true
    }
}
