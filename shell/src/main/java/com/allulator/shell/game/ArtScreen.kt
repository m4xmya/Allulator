package com.allulator.shell.game

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.allulator.shell.art.ArtSearch
import com.allulator.shell.art.FoundCover
import com.allulator.shell.settings.PageTitle
import com.allulator.shell.ui.COVER_CORNER
import com.allulator.shell.ui.COVER_RATIO
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.Motion
import com.allulator.ui.Radius
import com.allulator.ui.Ringed
import com.allulator.ui.Space
import com.allulator.ui.focusRing
import com.allulator.ui.take

/**
 * Covers for one game from the net, under any text: a game whose name says little, or whose art is another game's. The first search is
 * for the game's own name.
 *
 * @param key there is a key for the site that has the covers. Without one there is only the way to set it
 */
@Composable
fun ArtScreen(search: ArtSearch, key: Boolean, back: () -> Unit, find: () -> Unit, setKey: () -> Unit, take: (FoundCover) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(key) { if (key && search.covers == null && !search.busy) find() }
    Column(Modifier.fillMaxSize().background(scheme.background).imePadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        PageTitle("Find a cover", back)
        if (!key) {
            Column(Modifier.fillMaxSize().padding(Space.xl), Arrangement.spacedBy(Space.l, Alignment.CenterVertically), Alignment.CenterHorizontally) {
                Text("Covers come from SteamGridDB. It needs a key, which is free.", style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
                Button(setKey) { Text("Set the key") }
            }
            return@Column
        }
        val focus = LocalFocusManager.current
        val mode = LocalInputModeManager.current.inputMode
        val first = remember { FocusRequester() }
        val sounds = LocalSounds.current
        val start = { focus.clearFocus(); sounds.play(Cue.SELECT); find() }
        Row(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = Space.l), Arrangement.spacedBy(Space.m), Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                search.text, { search.text = it },
                Modifier.weight(1f).onPreviewKeyEvent { e ->
                    // the field keeps up and down for itself: a controller would never get out of it
                    if (e.key != Key.DirectionDown) return@onPreviewKeyEvent false
                    if (e.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Down)
                    true
                },
                label = { Text("Name of the game") }, singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { if (search.text.isNotBlank()) start() }),
            )
            Button(start, Modifier.padding(top = Space.s), enabled = search.text.isNotBlank()) { Text("Search") }
        }
        Box(Modifier.fillMaxWidth().height(Space.l), Alignment.Center) { if (search.busy) LinearProgressIndicator(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = Space.l)) }
        val covers = search.covers.orEmpty()
        // with a controller the first cover has the focus once there is one
        LaunchedEffect(search.covers, mode) { if (covers.isNotEmpty() && mode == InputMode.Keyboard) first.take() }
        if (search.problem.isNotEmpty()) {
            Text(search.problem, Modifier.padding(Space.xl), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant)
        } else LazyVerticalGrid(
            GridCells.Adaptive(104.dp), Modifier.widthIn(max = 960.dp).weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(Space.l, Space.s, Space.l, WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + Space.xl),
            horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            covers.groupBy { it.at.game }.values.forEachIndexed { g, its ->
                item("game $g", { GridItemSpan(maxLineSpan) }) {
                    Text(its[0].at.name, Modifier.padding(top = Space.s).semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = scheme.onBackground)
                }
                itemsIndexed(its, key = { i, _ -> "$g $i" }) { i, cover -> Choice(cover, if (g == 0 && i == 0) Modifier.focusRequester(first) else Modifier) { take(cover) } }
            }
        }
    }
}

@Composable
private fun Choice(cover: FoundCover, modifier: Modifier, click: () -> Unit) = Ringed {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Box(
        modifier.fillMaxWidth().aspectRatio(COVER_RATIO).focusRing(if (focused) 1f else 0f, COVER_CORNER, MaterialTheme.colorScheme.background)
            .clip(Radius.cover).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(source, null, onClickLabel = "Use this cover", role = Role.Button, onClick = click)
            .semantics { contentDescription = cover.at.name },
    ) {
        Crossfade(cover.picture, animationSpec = Motion.fade(), label = "cover") { if (it != null) Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
