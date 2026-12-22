package com.allulator.shell.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.core.ActivityAction
import com.allulator.core.GameEngine
import com.allulator.core.Setting
import com.allulator.core.Topic
import com.allulator.shell.Owned
import com.allulator.shell.ui.Radius
import com.allulator.shell.ui.Space
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** What a row can ask for. */
interface SettingsActions {
    fun back()
    /** Writes a value where its engine reads it, and draws the page again. */
    fun change(engine: GameEngine?, set: () -> Unit)
    fun choose(engine: GameEngine?, setting: Setting.Choice)
    fun type(engine: GameEngine?, setting: Setting.Text)
    fun act(action: ActivityAction)
    fun task(engine: GameEngine?, task: Setting.Task)
    fun open(engine: GameEngine?, page: Setting.Page)
}

/** Draws any page of settings: Allulator's own, an engine's, one game's. */
@Composable
fun SettingsScreen(page: SettingsPage, actions: SettingsActions) {
    val sections = page.sections
    val topics = if (page.topics) sections.orEmpty().map { it.section.topic }.distinct().sorted() else emptyList()
    val topic = page.topic?.takeIf { it in topics } ?: topics.firstOrNull()
    val scope = rememberCoroutineScope()
    val rows = remember { FocusRequester() }
    val mode = LocalInputModeManager.current.inputMode
    // a controller starts on the first row, not on the back arrow
    LaunchedEffect(sections != null, topic, mode) { if (sections != null && mode == InputMode.Keyboard) runCatching { rows.requestFocus() } }
    fun turnTo(to: Topic) {
        if (to == topic) return
        page.topic = to
        scope.launch { page.scroll.scrollToItem(0) }
    }
    val shown = sections.orEmpty().filter { topic == null || it.section.topic == topic }.filter { it.section.items.isNotEmpty() || it.section.note.isNotEmpty() }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            // L1 and R1 turn the tabs
            .onPreviewKeyEvent { e ->
                val step = when (e.key) { Key.ButtonL1 -> -1; Key.ButtonR1 -> 1; else -> return@onPreviewKeyEvent false }
                if (topics.size < 2) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyUp) turnTo(topics[(topics.indexOf(topic) + step).coerceIn(topics.indices)])
                true
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PageTitle(page.title, actions::back)
        if (topics.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.l), Arrangement.spacedBy(Space.s)) {
                topics.forEach { t -> FilterChip(t == topic, { turnTo(t) }, { Text(t.title) }) }
            }
        }
        if (sections == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(Space.xl))
        } else {
            LazyColumn(
                Modifier.widthIn(max = 720.dp).fillMaxSize().focusRequester(rows).focusRestorer().focusGroup(), page.scroll,
                contentPadding = PaddingValues(start = Space.l, end = Space.l, top = Space.s, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Space.xl),
                verticalArrangement = Arrangement.spacedBy(Space.l),
            ) {
                if (shown.isEmpty()) item { Text("There is nothing to set here.", Modifier.padding(Space.l), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(shown) { Section(it, actions) }
            }
        }
    }
}

@Composable
fun PageTitle(title: String, back: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().safeTop().padding(horizontal = Space.s, vertical = Space.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = MaterialTheme.colorScheme.onBackground) }
        Text(
            title, Modifier.padding(start = Space.s).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Modifier.safeTop(): Modifier {
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    return padding(top = insets.calculateTopPadding())
}

@Composable
private fun Section(owned: Owned, actions: SettingsActions) {
    val section = owned.section
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (section.title.isNotEmpty()) {
            Text(section.title, Modifier.padding(start = Space.s).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (section.items.isNotEmpty()) {
            Column(Modifier.clip(Radius.card).background(MaterialTheme.colorScheme.surfaceContainer)) {
                section.items.forEach { Item(owned.engine, it, actions) }
            }
        }
        if (section.note.isNotEmpty()) {
            Text(section.note, Modifier.padding(horizontal = Space.s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Item(engine: GameEngine?, s: Setting, actions: SettingsActions) {
    when (s) {
        is Setting.Toggle -> {
            // moves at once; the page that is read afterwards has the last word
            var on by remember(s) { mutableStateOf(s.value) }
            val flip = { val next = !on; on = next; actions.change(engine) { s.set.set(next) } }
            RowOf(s.title, s.note, flip, Role.Switch, state = if (on) "On" else "Off") { Switch(on, null) }
        }
        is Setting.Choice -> RowOf(s.title, listOf(s.label, s.note).filter(String::isNotEmpty).joinToString("\n"), { actions.choose(engine, s) }, accentNote = true)
        is Setting.Range -> RangeRow(s) { v -> actions.change(engine) { s.set.set(v) } }
        is Setting.Text -> RowOf(s.title, s.note.ifEmpty { s.value.ifEmpty { "Not set" } }, { actions.type(engine, s) })
        is Setting.Action -> RowOf(s.title, s.note, { actions.act(s.run) }, danger = s.danger) { Value(s.value); Arrow() }
        is Setting.Page -> RowOf(s.title, s.note, { actions.open(engine, s) }) { Value(s.value); Arrow() }
        is Setting.Task -> RowOf(s.title, s.note, { actions.task(engine, s) }, danger = s.danger) { Value(s.value) }
        is Setting.Info -> RowOf(s.title, s.note, null)
    }
}

@Composable
private fun Value(text: String) {
    if (text.isNotEmpty()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

@Composable
private fun Arrow() = Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun RowOf(
    title: String, note: String, click: (() -> Unit)?, role: Role = Role.Button, danger: Boolean = false, accentNote: Boolean = false,
    state: String? = null, end: @Composable () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth()
            .border(2.dp, if (focused) scheme.primary else Color.Transparent, RoundedCornerShape(16.dp))
            .then(if (click != null) Modifier.clickable(source, androidx.compose.material3.ripple(), role = role, onClick = click) else Modifier)
            .semantics(mergeDescendants = true) { if (state != null) contentDescription = "$title, $state" }
            .heightIn(min = 60.dp).padding(horizontal = Space.l, vertical = Space.m),
        Arrangement.spacedBy(Space.m), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (danger) scheme.error else scheme.onSurface)
            if (note.isNotEmpty()) {
                val lines = note.split("\n", limit = 2)
                Text(lines[0], style = MaterialTheme.typography.bodyMedium, color = if (accentNote) scheme.primary else scheme.onSurfaceVariant)
                if (lines.size > 1) Text(lines[1], style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        end()
    }
}

@Composable
private fun RangeRow(s: Setting.Range, set: (Int) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var at by remember(s) { mutableFloatStateOf(s.value.toFloat()) }
    fun snapped() = (s.min + ((at - s.min) / s.step).roundToInt() * s.step).coerceIn(s.min, s.max)
    val done = { snapped().let { if (it != s.value) set(it) } }
    Column(
        Modifier.fillMaxWidth()
            // a controller: left and right move it by one step, and letting go keeps the value
            .onPreviewKeyEvent { e ->
                val step = when (e.key) { Key.DirectionLeft -> -s.step; Key.DirectionRight -> s.step; else -> return@onPreviewKeyEvent false }
                if (e.type == KeyEventType.KeyDown) at = (snapped() + step).coerceIn(s.min, s.max).toFloat() else done()
                true
            }
            .padding(horizontal = Space.l, vertical = Space.m),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Text("${snapped()}${s.unit}", style = MaterialTheme.typography.bodyMedium, color = scheme.primary)
        }
        if (s.note.isNotEmpty()) Text(s.note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        Slider(
            at, { at = it }, Modifier.semantics { contentDescription = s.title },
            valueRange = s.min.toFloat()..s.max.toFloat(), steps = ((s.max - s.min) / s.step - 1).coerceIn(0, 200),
            onValueChangeFinished = done,
        )
    }
}

/** A long text: a licence. */
@Composable
fun ReadingScreen(title: String, text: String, back: () -> Unit) {
    // by paragraphs: a licence is far too long for one Text
    val parts = remember(text) { text.replace("\r\n", "\n").split("\n\n").filter(String::isNotBlank) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PageTitle(title, back)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = Space.xl, end = Space.xl, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            items(parts) { Box(Modifier.fillMaxWidth()) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}
