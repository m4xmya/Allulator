package com.allulator.shell.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.core.GameEngine
import com.allulator.core.Topic
import com.allulator.shell.ui.readable
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.RowActions
import com.allulator.ui.SectionCard
import com.allulator.ui.Space
import com.allulator.ui.rememberShowing
import com.allulator.ui.take
import kotlinx.coroutines.launch

interface SettingsActions {
    fun back()
    /** What the rows of [engine]'s sections do (null: Allulator's own). */
    fun of(engine: GameEngine?): RowActions
}

/** Draws any page of settings: Allulator's own, an engine's, one game's. */
@Composable
fun SettingsScreen(page: SettingsPage, actions: SettingsActions) {
    val sections = page.sections
    val topics = if (page.topics) sections.orEmpty().map { it.section.topic }.distinct().sorted() else emptyList()
    val topic = page.topic?.takeIf { it in topics } ?: topics.firstOrNull()
    val scope = rememberCoroutineScope()
    val rows = remember { FocusRequester() }
    val showing = rememberShowing(page.place)
    val mode = LocalInputModeManager.current.inputMode
    // a controller starts on the first row, not on the back arrow
    LaunchedEffect(sections != null, topic, mode) { if (sections != null && mode == InputMode.Keyboard && !showing.take()) rows.take() }
    val sounds = LocalSounds.current
    fun turnTo(to: Topic) {
        if (to == topic) return
        page.topic = to
        sounds.play(Cue.SELECT)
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
                items(shown) { SectionCard(it.section, remember(it.engine) { actions.of(it.engine) }, showing) }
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

/** A long text: a licence. */
@Composable
fun ReadingScreen(title: String, text: String, back: () -> Unit) {
    // by paragraphs: a licence is far too long for one Text
    val parts = remember(text) { text.replace("\r\n", "\n").split("\n\n").filter(String::isNotBlank) }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        PageTitle(title, back)
        val list = rememberLazyListState()
        LazyColumn(
            Modifier.fillMaxSize().readable(list), list,
            contentPadding = PaddingValues(start = Space.xl, end = Space.xl, bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Space.xl),
            verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            items(parts) { Box(Modifier.fillMaxWidth()) { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}
