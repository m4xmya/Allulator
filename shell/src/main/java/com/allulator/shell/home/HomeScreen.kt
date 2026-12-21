package com.allulator.shell.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.allulator.shell.HomeView
import com.allulator.shell.ui.HomeGame
import com.allulator.shell.ui.Motion
import com.allulator.shell.ui.Space
import kotlinx.coroutines.delay

/** What the person can do on Home. */
class HomeActions(
    val play: (HomeGame) -> Unit,
    val more: (HomeGame) -> Unit,
    val add: () -> Unit,
    val settings: () -> Unit,
    val focused: (HomeGame) -> Unit,
)

/**
 * P23: Home has three things, the games, + and ⚙ (docs/ALLULATOR_PLAN.md, section 5).
 *
 * P26: the view is changed in Settings, so Home comes back in the view it last had and then moves to the new one, with the covers
 * travelling to their new places.
 *
 * @param games null while the first list is being read (nothing cached yet)
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HomeScreen(games: List<HomeGame>?, view: HomeView, focusedUid: String, actions: HomeActions, modifier: Modifier = Modifier) {
    var shown by rememberSaveable { mutableStateOf(view) }
    LaunchedEffect(view) {
        if (shown != view) {
            delay(260)   // the way back from Settings ends first
            shown = view
        }
    }
    Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            games == null -> Unit
            games.isEmpty() -> EmptyHome(actions.add)
            else -> SharedTransitionLayout {
                AnimatedContent(shown, transitionSpec = { fadeIn(Motion.slowFade()) togetherWith fadeOut(Motion.fade()) }, label = "home view") { v ->
                    val shared = SharedCovers(this@SharedTransitionLayout, this)
                    when (v) {
                        HomeView.GRID -> GridHome(games, focusedUid, actions, shared)
                        HomeView.CAROUSEL -> CarouselHome(games, focusedUid, actions, shared)
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(Space.l),
            horizontalArrangement = Arrangement.spacedBy(Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledTonalIconButton(actions.settings, Modifier.size(52.dp)) { Icon(Icons.Rounded.Settings, "Settings") }
            if (games == null || games.isNotEmpty()) {
                FilledIconButton(actions.add, Modifier.size(60.dp)) { Icon(Icons.Rounded.Add, "Add a game", Modifier.size(28.dp)) }
            }
        }
    }
}

/** Lets one game's cover be the same object in both views. */
@OptIn(ExperimentalSharedTransitionApi::class)
class SharedCovers(private val transition: SharedTransitionScope, private val visibility: AnimatedVisibilityScope) {
    @Composable
    fun modifier(uid: String): Modifier = with(transition) {
        Modifier.sharedElement(rememberSharedContentState(uid), visibility, boundsTransform = { _, _ -> Motion.focus() })
    }
}

@Composable
private fun EmptyHome(add: () -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No games yet", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Text(
            "Pick a game file or folder on this phone. Allulator works out what it is.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp),
        )
        Button(add, Modifier.padding(top = Space.s)) {
            Icon(Icons.Rounded.Add, null, Modifier.padding(end = Space.s))
            Text("Add a game")
        }
    }
}
