package com.allulator.shell.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.allulator.ui.take

/**
 * One of the things that lie over each other: Home, a screen, a sheet. Only the one in front can be reached, with a controller or a
 * screen reader. With a controller it takes the focus when it comes to the front, where it was the last time.
 *
 * @param first what has the focus when nothing had it before
 */
@Composable
fun Modifier.layer(front: Boolean, first: FocusRequester = FocusRequester.Default): Modifier {
    val focus = remember { FocusRequester() }
    val mode = LocalInputModeManager.current.inputMode
    LaunchedEffect(front, mode) { if (front && mode == InputMode.Keyboard) focus.take() }
    return focusRequester(focus).focusRestorer(first)
        .focusProperties { onEnter = { if (!front) cancelFocusChange() } }
        .focusGroup()
        .then(if (front) Modifier else Modifier.clearAndSetSemantics { })
}
