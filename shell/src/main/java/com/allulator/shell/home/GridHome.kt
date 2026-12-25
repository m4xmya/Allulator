package com.allulator.shell.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.allulator.shell.ui.CoverCard
import com.allulator.shell.ui.HomeGame
import com.allulator.shell.ui.platform
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.Space
import kotlinx.coroutines.launch

/** Between a cover and its caption: a cover with the focus is a little larger, and its ring lies outside of it. */
private val CAPTION_GAP = 12.dp
private val CAPTION = CAPTION_GAP + 18.dp
/** A platform's name with the space below it. */
private val NAME = 24.dp + Space.l

/**
 * P24: 2:3 covers in as many columns as fit, each with its platform under it, or all of a platform's under its name ([byPlatform]).
 * Below the last row, and after the last game, are the buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GridHome(games: List<HomeGame>, byPlatform: Boolean, focusedUid: String, actions: HomeActions, shared: SharedCovers?, home: HomeFocus, front: Boolean) {
    val shelves = remember(games, byPlatform) { shelves(games, byPlatform) }
    val parted = shelves.size > 1
    val first = remember { (games.firstOrNull { it.ref.uid == focusedUid } ?: shelves.first().games.first()).ref.uid }
    val start = remember { shelves.flatMap { s -> listOfNotNull(s.platform) + s.games.map { it.ref.uid } }.indexOf(first) }   // the names take a place too
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = if (start < 6) 0 else start)
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val sides = WindowInsets.systemBars.asPaddingValues()   // covers may run beside the camera, buttons and text elsewhere do not
    val dir = LocalLayoutDirection.current
    val inputMode = LocalInputModeManager.current
    val sounds = LocalSounds.current
    val focus = remember { FocusRequester() }
    var last by remember { mutableStateOf(first) }
    val at = if (games.any { it.ref.uid == last }) last else shelves.first().games.first().ref.uid
    DisposableEffect(home) { home.games = focus; onDispose { } }   // not a SideEffect: those come after the effect below
    val spots = remember { HashMap<String, FocusRequester>() }
    val scope = rememberCoroutineScope()
    /** Up or down by a row. The search of the list itself knows only what is on the screen, and lands on the first game of a row that is not. */
    fun row(shelf: Int, game: Int, down: Boolean): Boolean {
        val next = nextRow(shelves.map { it.games.size }, state.layoutInfo.maxSpan.coerceAtLeast(1), shelf to game, down) ?: return false
        val to = shelves[next.first].games[next.second].ref.uid
        scope.launch {
            val bit = state.layoutInfo.viewportSize.height / 8f
            repeat(16) { if (state.layoutInfo.visibleItemsInfo.none { it.key == to }) state.scrollBy(if (down) bit else -bit) }
            spots[to]?.let { runCatching { it.requestFocus() } }   // and that brings it all into sight
        }
        return true
    }
    // With a controller the last game has the focus at once. With a finger nothing has: a ring would mean nothing.
    LaunchedEffect(inputMode.inputMode, front) { if (front && inputMode.inputMode == InputMode.Keyboard && !home.open) home.toGames() }
    // What gets the focus comes into sight with its ring and its caption, and the last row clear of the buttons that lie over it
    val above = with(LocalDensity.current) { (insets.calculateTopPadding() + Space.l + if (parted) NAME else 0.dp).toPx() }
    val below = with(LocalDensity.current) { (insets.calculateBottomPadding() + 96.dp + CAPTION).toPx() }
    val whole = remember(above, below) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
                (offset - above).let { up -> if (up < 0) up else (offset + size + below - containerSize).coerceIn(0f, up) }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides whole) { LazyVerticalGrid(
        GridCells.Adaptive(116.dp),
        Modifier.fillMaxSize(),
        state,
        contentPadding = PaddingValues(
            start = sides.calculateStartPadding(dir) + Space.l, end = sides.calculateEndPadding(dir) + Space.l,
            top = insets.calculateTopPadding() + Space.l, bottom = insets.calculateBottomPadding() + 96.dp,   // clear of + and ⚙
        ),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalArrangement = Arrangement.spacedBy(Space.l),
    ) {
      shelves.forEachIndexed { s, shelf ->
        if (shelf.platform != null) item(shelf.platform, { GridItemSpan(maxLineSpan) }) {
            Text(shelf.name, Modifier.animateItem().semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
        }
        itemsIndexed(shelf.games, key = { _, it -> it.ref.uid }) { i, game ->
            val end = s == shelves.lastIndex && i == shelf.games.lastIndex
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            LaunchedEffect(focused) { if (focused) { home.open = false; last = game.ref.uid; actions.focused(game) } }
            Column(Modifier.animateItem().zIndex(if (focused) 1f else 0f), Arrangement.spacedBy(CAPTION_GAP), Alignment.CenterHorizontally) {
                CoverCard(
                    game,
                    Modifier
                        .then(shared?.modifier(game.ref.uid) ?: Modifier)
                        .then(if (game.ref.uid == at) Modifier.focusRequester(focus) else Modifier)
                        .focusRequester(spots.getOrPut(game.ref.uid) { FocusRequester() })
                        .onKeyEvent { e ->
                            if (e.key != Key.DirectionDown && e.key != Key.DirectionUp && !(e.key == Key.DirectionRight && end)) return@onKeyEvent false
                            if (e.type != KeyEventType.KeyDown) return@onKeyEvent true
                            if (e.key != Key.DirectionRight && row(s, i, e.key == Key.DirectionDown)) return@onKeyEvent true
                            // a held direction stops at the end, and says so once
                            if (e.nativeKeyEvent.repeatCount == 0 && !(e.key != Key.DirectionUp && home.toButtons())) sounds.play(Cue.EDGE)
                            true
                        }
                        .moreKey { actions.more(game) },
                    interaction,
                    resting = home.onButtons && game.ref.uid == at,
                    onClick = { actions.focused(game); actions.play(game) },
                    onMore = { actions.focused(game); actions.more(game) },
                )
                if (!parted) Text(game.ref.platform, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
      }
    } }
}
