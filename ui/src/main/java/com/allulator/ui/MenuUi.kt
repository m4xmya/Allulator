package com.allulator.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.core.SettingsSection
import kotlinx.coroutines.delay

/** What [GameMenu] draws. Always dark: it lies over a game. */
@Composable
internal fun MenuUi(state: MenuState) = AllulatorTheme(ThemeChoice.DARK, remember { Accent.of(state.activity) }) {
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(state.shown) { while (state.shown) { delay(1000); state.status = state.source.status() } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val beside = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
        val width = (400.dp + beside).coerceAtMost(maxWidth * 0.94f)
        AnimatedVisibility(state.shown, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Box(Modifier.fillMaxSize().background(Color(0x59000000)).focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, onClickLabel = "Back to the game", onClick = state::out))
        }
        AnimatedVisibility(state.shown, enter = slideInHorizontally(Motion.fade()) { -it }, exit = slideOutHorizontally(Motion.fade()) { -it }) {
            Surface(
                Modifier.width(width).fillMaxHeight().semantics { paneTitle = "Menu" }.focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                shape = RoundedCornerShape(topEnd = 26.dp, bottomEnd = 26.dp), color = scheme.background.copy(alpha = 0.97f),
            ) {
                AnimatedContent(
                    state.pages.lastOrNull(),
                    transitionSpec = { (slideInHorizontally(Motion.fade()) { it / 8 } + fadeIn(Motion.fade())) togetherWith fadeOut(Motion.fade()) },
                    label = "menu page",
                ) { page ->
                    Column(Modifier.fillMaxSize().padding(start = beside).imePadding()) {
                        if (page == null) Front(state) else Page(state, page)
                    }
                }
            }
        }
        Said(state)
    }
}

@Composable
private fun ColumnScope.Front(state: MenuState) {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Row(
        Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.l, top = top + Space.m, bottom = Space.s),
        Arrangement.spacedBy(Space.s), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(state.source.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.status.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                state.status.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
        }
        Round(if (state.paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (state.paused) "Go on" else "Pause", on = state.paused, click = state::pause)
        Round(Icons.Rounded.PowerSettingsNew, "Close the game", danger = true, click = state::askLeave)
    }
    val topics = state.topics
    if (topics.size > 1) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.s)) {
            topics.forEach { t -> Chip(t.title, t == state.topic) { state.show(t) } }
        }
    }
    LaunchedEffect(state.topic) { state.scroll.scrollToItem(0) }
    Rows(state, state.sections.filter { it.topic == state.topic }, state.scroll, state.topic, state.place)
}

@Composable
private fun ColumnScope.Page(state: MenuState, page: MenuPage) {
    val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    Row(Modifier.fillMaxWidth().padding(start = Space.m, end = Space.l, top = top + Space.s, bottom = Space.s), Arrangement.spacedBy(Space.s), Alignment.CenterVertically) {
        if (page !is MenuPage.Work) Round(Icons.AutoMirrored.Rounded.ArrowBack, "Back", plain = true) { state.back() }
        Text(page.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    when (page) {
        is MenuPage.Rows -> Rows(state, page.sections, page.scroll, page, page.place)
        is MenuPage.Choose -> LazyColumn(first(page).focusGroup(), page.scroll, contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xl)) {
            if (page.setting.note.isNotEmpty()) item { Words(page.setting.note) }
            items(page.setting.options) { o ->
                OptionRow(o, o.value == page.setting.value) { state.leave(page); if (o.value != page.setting.value) state.change { page.setting.set.set(o.value) } }
            }
        }
        is MenuPage.Type -> {
            var text by remember { mutableStateOf(page.value) }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.m)) {
                if (page.note.isNotEmpty()) Words(page.note)
                OutlinedTextField(text, { text = it }, first(page).fillMaxWidth(), singleLine = !page.multiline, minLines = if (page.multiline) 3 else 1)
                Buttons { TextButton({ state.leave(page) }) { Text("Cancel") }; Button({ state.leave(page); page.then(text) }) { Text("Save") } }
            }
        }
        is MenuPage.Ask -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.m)) {
            Words(page.text)
            Buttons {
                TextButton({ state.leave(page) }, first(page)) { Text("Cancel") }
                Button(
                    { state.leave(page); page.then() },
                    colors = if (page.danger) ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(),
                ) { Text(page.yes) }
            }
        }
        is MenuPage.Note -> Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.m)) {
            Words(page.text)
            Buttons { Button({ state.leave(page) }, first(page)) { Text("OK") } }
        }
        is MenuPage.Work -> Column(Modifier.padding(horizontal = Space.l), Arrangement.spacedBy(Space.m)) {
            if (page.percent < 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ page.percent / 100f }, Modifier.fillMaxWidth())
            Words(if (page.stopping) "Stopping…" else page.step.ifEmpty { "Working…" })
            Buttons { TextButton({ page.stopping = true }, first(page)) { Text("Cancel") } }
        }
    }
}

@Composable
private fun Rows(state: MenuState, sections: List<SettingsSection>, scroll: LazyListState, key: Any?, place: Place) {
    val showing = rememberShowing(place)
    LazyColumn(
        first(key, showing).fillMaxSize().focusRestorer().focusGroup(), scroll,
        contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.m, bottom = Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.l),
    ) { items(sections) { SectionCard(it, state, showing) } }
}

/** With a controller this has the focus as soon as it is there. */
@Composable
private fun first(key: Any?, showing: Showing? = null): Modifier {
    val focus = remember { FocusRequester() }
    val mode = LocalInputModeManager.current.inputMode
    LaunchedEffect(key, mode) { if (mode == InputMode.Keyboard && showing?.take() != true) focus.take() }
    return Modifier.focusRequester(focus)
}

@Composable
private fun Words(text: String) = Text(text, Modifier.padding(horizontal = Space.s, vertical = Space.s), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Buttons(content: @Composable () -> Unit) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s, Alignment.End)) { content() }

/** A topic's tab. L1 and R1 turn them, and the focus can go there too. */
@Composable
fun Chip(text: String, chosen: Boolean, choose: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    FilterChip(
        chosen, choose, { Text(text) }, interactionSource = source,
        modifier = Modifier.border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp)),
    )
}

@Composable
private fun Round(icon: ImageVector, label: String, on: Boolean = false, danger: Boolean = false, plain: Boolean = false, click: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        Modifier.size(44.dp).clip(CircleShape)
            .background(if (on) scheme.primary else if (plain) Color.Transparent else scheme.surfaceContainerHighest)
            .border(2.dp, if (!focused) Color.Transparent else if (on) scheme.onBackground else scheme.primary, CircleShape)
            .clickable(source, androidx.compose.material3.ripple(), onClickLabel = label, role = Role.Button, onClick = click),
        Alignment.Center,
    ) { Icon(icon, label, tint = if (on) scheme.onPrimary else if (danger) scheme.error else scheme.onBackground) }
}

@Composable
private fun Said(state: MenuState) {
    val text = state.message
    LaunchedEffect(text) { if (text != null) { delay(4500); if (state.message == text) state.message = null } }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.l), Alignment.BottomCenter) {
        AnimatedVisibility(text != null && state.shown, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Surface(shape = Radius.cover, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
                Text(
                    text ?: "", Modifier.widthIn(max = 520.dp).padding(horizontal = Space.l, vertical = Space.m).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}
