package com.allulator.shell.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.allulator.ui.Motion
import com.allulator.ui.Radius
import com.allulator.ui.Space
import com.allulator.ui.take
import com.allulator.shell.start.KeepScreenOn

/**
 * Allulator's one kind of window over a screen: choices, questions, a game's sheet, progress. It is drawn in the page itself, so a
 * controller's focus stays inside it and it looks the same in every orientation.
 *
 * @param close null while it cannot be closed
 * @param keys what a sheet does with other buttons
 */
@Composable
fun Sheet(title: String, close: (() -> Unit)?, keys: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    BackHandler { close?.invoke() }
    // With a controller the first thing in the sheet has the focus at once.
    LaunchedEffect(input.inputMode) { if (input.inputMode == InputMode.Keyboard) focus.take() }
    Box(Modifier.fillMaxSize().semantics { paneTitle = title }, contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(shown, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Box(
                Modifier.fillMaxSize().background(Color(0x99000000)).focusProperties { canFocus = false }
                    .clickable(remember { MutableInteractionSource() }, null, onClickLabel = if (close != null) "Close" else null) { close?.invoke() },
            )
        }
        BoxWithConstraints(contentAlignment = Alignment.BottomCenter) {
            val most = maxHeight * 0.88f
            AnimatedVisibility(shown, enter = slideInVertically(Motion.focus()) { it / 3 } + fadeIn(Motion.fade()), exit = slideOutVertically { it / 3 } + fadeOut(Motion.fade())) {
                Surface(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().heightIn(max = most).then(keys).focusRequester(focus)
                        .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                    shape = Radius.sheet, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    val scroll = rememberScrollState()
                    Column(
                        Modifier.scrollsAtItsEnds(scroll).verticalScroll(scroll)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).imePadding()
                            .padding(horizontal = Space.xl, vertical = Space.xl),
                        verticalArrangement = Arrangement.spacedBy(Space.m), content = content,
                    )
                }
            }
        }
    }
}

@Composable
fun SheetTitle(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)

@Composable
fun SheetText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A question with one thing to agree to. */
@Composable
fun AskSheet(title: String, text: String, yes: String, danger: Boolean = false, no: String = "Cancel", close: () -> Unit, agree: () -> Unit) {
    Sheet(title, close) {
        SheetTitle(title)
        if (text.isNotEmpty()) SheetText(text)
        Row(Modifier.fillMaxWidth().padding(top = Space.s), Arrangement.spacedBy(Space.s, Alignment.End)) {
            TextButton(close) { Text(no) }
            Button(
                agree,
                colors = if (danger) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
            ) { Text(yes) }
        }
    }
}

/** Something that went wrong, or needs reading. */
@Composable
fun NoteSheet(title: String, text: String, close: () -> Unit) {
    Sheet(title, close) {
        SheetTitle(title)
        if (text.isNotEmpty()) SheetText(text)
        Row(Modifier.fillMaxWidth(), Arrangement.End) { Button(close) { Text("OK") } }
    }
}

/** Long work: what it is doing, how far it is, and a way out. */
@Composable
fun ProgressSheet(title: String, step: String, percent: Int, cancelling: Boolean, cancel: () -> Unit) {
    KeepScreenOn()
    Sheet(title, null) {
        SheetTitle(title)
        if (percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
        SheetText(if (cancelling) "Stopping…" else step.ifEmpty { "Working…" })
        Row(Modifier.fillMaxWidth(), Arrangement.End) { TextButton(cancel, enabled = !cancelling) { Text("Cancel") } }
    }
}
