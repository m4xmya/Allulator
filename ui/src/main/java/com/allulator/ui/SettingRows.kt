package com.allulator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.core.ActivityAction
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import kotlin.math.roundToInt

/** What a row can ask for. */
interface RowActions {
    /** Writes a value where its engine reads it, and draws the page again. */
    fun change(set: () -> Unit)
    fun choose(setting: Setting.Choice)
    fun type(setting: Setting.Text)
    fun act(action: ActivityAction)
    fun task(task: Setting.Task)
    fun open(page: Setting.Page)
    /** Left (-1) or right (1) on a row of choices: the next value at once, without its list. false: this one has its list only. */
    fun turn(setting: Setting.Choice, by: Int): Boolean = false
    /** For the row of the app's own colour. null: no such row here. */
    val colours: Colours? get() = null
}

/** Left and right, for a row that has the focus. A held button turns it once. */
internal fun Modifier.turns(turn: (Int) -> Boolean): Modifier = onKeyEvent { e ->
    val by = when (e.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> return@onKeyEvent false }
    e.type != KeyEventType.KeyDown || e.nativeKeyEvent.repeatCount > 0 || turn(by)
}

/** A title, its rows on one card, and a note. */
@Composable
fun SectionCard(section: SettingsSection, actions: RowActions, showing: Showing? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (section.title.isNotEmpty()) {
            Text(section.title, Modifier.padding(start = Space.s).semantics { heading() }, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
        }
        if (section.items.isNotEmpty()) {
            Column(Modifier.clip(Radius.card).background(MaterialTheme.colorScheme.surfaceContainer)) {
                section.items.forEach { Column(showing?.of("${section.title}/${it.key}") ?: Modifier) { SettingRow(it, actions) } }
            }
        }
        if (section.note.isNotEmpty()) {
            Text(section.note, Modifier.padding(horizontal = Space.s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun SettingRow(s: Setting, actions: RowActions) {
    when (s) {
        is Setting.Toggle -> {
            // moves at once; the page that is read afterwards has the last word
            var on by remember(s) { mutableStateOf(s.value) }
            val sounds = LocalSounds.current
            val flip = { val next = !on; on = next; sounds.play(if (next) Cue.ON else Cue.OFF); actions.change { s.set.set(next) } }
            RowOf(s.title, s.note, flip, Role.Switch, state = if (on) "On" else "Off") { Switch(on, null) }
        }
        is Setting.Choice -> RowOf(s.title, listOf(s.label, s.warning).filter(String::isNotEmpty).joinToString("\n"), { actions.choose(s) }, turn = { actions.turn(s, it) })
        is Setting.Range -> RangeRow(s) { v -> actions.change { s.set.set(v) } }
        is Setting.Text -> RowOf(s.title, if (s.value.isEmpty()) "Not set" else if (s.secret) "Set" else s.value, { actions.type(s) }, noteLines = 2)
        is Setting.Action -> actions.colours?.takeIf { s.key == ACCENT_ROW }?.let { AccentRow(s, it) { actions.act(s.run) } } ?: RowOf(s.title, noteOf(s.value, s.note), { actions.act(s.run) }, danger = s.danger) { Value(s.value); Arrow() }
        is Setting.Page -> RowOf(s.title, noteOf(s.value, s.note), { actions.open(s) }) { Value(s.value); Arrow() }
        is Setting.Task -> RowOf(s.title, noteOf(s.value, s.note), { actions.task(s) }, danger = s.danger) { Value(s.value) }
        is Setting.Info -> RowOf(s.title, s.note, null)
    }
}

/** A longer value, such as a folder, stands under the title: beside it there is no room for both. */
private const val BESIDE = 16

private fun noteOf(value: String, note: String) = if (value.length > BESIDE) listOf(value, note).filter(String::isNotEmpty).joinToString("\n") else note

@Composable
private fun Value(text: String) {
    if (text.length in 1..BESIDE) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
}

@Composable
private fun Arrow() = Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun RowOf(
    title: String, note: String, click: (() -> Unit)?, role: Role = Role.Button, danger: Boolean = false, noteLines: Int = Int.MAX_VALUE,
    state: String? = null, turn: ((Int) -> Boolean)? = null, end: @Composable () -> Unit = {},
) = Ringed {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth()
            .then(if (turn != null) Modifier.turns(turn) else Modifier)
            .border(2.dp, if (focused) scheme.primary else Color.Transparent, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .then(if (click != null) Modifier.clickable(source, androidx.compose.material3.ripple(), role = role, onClick = click) else Modifier)
            .semantics(mergeDescendants = true) { if (state != null) contentDescription = "$title, $state" }
            .heightIn(min = 60.dp).padding(horizontal = Space.l, vertical = Space.m),
        Arrangement.spacedBy(Space.m), Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (danger) scheme.error else scheme.onSurface)
            if (note.isNotEmpty()) Text(note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = noteLines, overflow = TextOverflow.Ellipsis)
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
    var focused by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus }
            .border(2.dp, if (focused) scheme.primary else Color.Transparent, RoundedCornerShape(16.dp))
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
            Text("${snapped()}${s.unit}", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
        if (s.note.isNotEmpty()) Text(s.note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        Slider(
            at, { at = it }, Modifier.semantics { contentDescription = s.title },
            valueRange = s.min.toFloat()..s.max.toFloat(), steps = ((s.max - s.min) / s.step - 1).coerceIn(0, 200),
            onValueChangeFinished = done,
        )
    }
}

/** One of a list to choose from. */
@Composable
fun OptionRow(option: Option, chosen: Boolean, choose: () -> Unit) = Ringed {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth().border(2.dp, if (focused) scheme.primary else Color.Transparent, Radius.cover).clip(Radius.cover)
            .selectable(chosen, source, androidx.compose.material3.ripple(), role = Role.RadioButton, onClick = choose)
            .heightIn(min = 48.dp).padding(vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(chosen, null, Modifier.padding(horizontal = Space.m))
        Column(Modifier.padding(end = Space.m)) {
            Text(option.label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
            if (option.note.isNotEmpty()) Text(option.note, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
