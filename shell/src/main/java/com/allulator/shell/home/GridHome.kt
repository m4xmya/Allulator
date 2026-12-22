package com.allulator.shell.home

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.allulator.shell.ui.CoverCard
import com.allulator.shell.ui.HomeGame
import com.allulator.ui.Space

/** P24: 2:3 covers in as many columns as fit. */
@Composable
fun GridHome(games: List<HomeGame>, focusedUid: String, actions: HomeActions, shared: SharedCovers?) {
    val start = remember { games.indexOfFirst { it.ref.uid == focusedUid }.coerceAtLeast(0) }
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = if (start < 6) 0 else start)
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val sides = WindowInsets.systemBars.asPaddingValues()   // covers may run beside the camera, buttons and text elsewhere do not
    val dir = LocalLayoutDirection.current
    val inputMode = LocalInputModeManager.current
    val first = remember { FocusRequester() }
    // With a controller the last game has the focus at once. With a finger nothing has: a ring would mean nothing.
    LaunchedEffect(inputMode.inputMode) { if (inputMode.inputMode == InputMode.Keyboard) runCatching { first.requestFocus() } }
    LazyVerticalGrid(
        GridCells.Adaptive(116.dp),
        Modifier.fillMaxSize(),
        state,
        contentPadding = PaddingValues(
            start = sides.calculateStartPadding(dir) + Space.l, end = sides.calculateEndPadding(dir) + Space.l,
            top = insets.calculateTopPadding() + Space.l, bottom = insets.calculateBottomPadding() + 96.dp,   // clear of + and ⚙
        ),
        horizontalArrangement = Arrangement.spacedBy(Space.m),
        verticalArrangement = Arrangement.spacedBy(Space.m),
    ) {
        items(games, key = { it.ref.uid }) { game ->
            val interaction = remember { MutableInteractionSource() }
            val focused by interaction.collectIsFocusedAsState()
            LaunchedEffect(focused) { if (focused) actions.focused(game) }
            CoverCard(
                game,
                Modifier.animateItem()
                    .then(shared?.modifier(game.ref.uid) ?: Modifier)
                    .then(if (game.ref.uid == games[start.coerceAtMost(games.lastIndex)].ref.uid) Modifier.focusRequester(first) else Modifier)
                    .moreKey { actions.more(game) },
                interaction,
                onClick = { actions.focused(game); actions.play(game) },
                onMore = { actions.focused(game); actions.more(game) },
            )
        }
    }
}
