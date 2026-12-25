package com.allulator.shell.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.allulator.shell.HomeView
import com.allulator.shell.ui.HomeGame
import com.allulator.shell.ui.Plus
import com.allulator.shell.ui.Sliders
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.Motion
import com.allulator.ui.Space
import com.allulator.ui.Ringed
import com.allulator.ui.focusRing
import kotlinx.coroutines.delay

/** What the person can do on Home. */
class HomeActions(
    val play: (HomeGame) -> Unit,
    val more: (HomeGame) -> Unit,
    val add: () -> Unit,
    val settings: () -> Unit,
    val focused: (HomeGame) -> Unit,
    /** A button that is Home's own: L1 and R1, X, Start. @return whether it means something */
    val extra: (Key) -> Boolean = { false },
)

/**
 * P23: Home has three things, the games, + and ⚙ (docs/ALLULATOR_PLAN.md, section 5).
 *
 * P26: the view is changed in Settings, so Home comes back in the view it last had and then moves to the new one, with the covers
 * travelling to their new places.
 *
 * @param games null while the first list is being read (nothing cached yet)
 * @param front nothing lies over Home: it may take the focus
 * @param byPlatform the games of each platform stand together: under their name in the grid, or in a row of their own with the others above and below it
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun HomeScreen(games: List<HomeGame>?, view: HomeView, focusedUid: String, actions: HomeActions, modifier: Modifier = Modifier, home: HomeFocus = remember { HomeFocus() }, front: Boolean = true, byPlatform: Boolean = false) {
    val wanted = view to byPlatform
    var shown by rememberSaveable { mutableStateOf(wanted) }
    LaunchedEffect(wanted) {
        if (shown != wanted) {
            delay(260)   // the way back from Settings ends first
            shown = wanted
        }
    }
    val sounds = LocalSounds.current
    BackHandler(front && home.onButtons) { sounds.play(Cue.BACK); home.toGames() }
    Box(
        modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).steady().onKeyEvent { e ->
            // a keyboard's Tab goes everywhere
            if (e.key == Key.Tab) home.open = true
            e.key in EXTRA_KEYS && (e.type != KeyEventType.KeyUp || actions.extra(e.key))
        },
    ) {
        when {
            games == null -> Unit
            games.isEmpty() -> EmptyHome(actions.add, home, front)
            else -> SharedTransitionLayout {
                AnimatedContent(shown, transitionSpec = { fadeIn(Motion.slowFade()) togetherWith fadeOut(Motion.fade()) }, label = "home view") { (v, parted) ->
                    val shared = SharedCovers(this@SharedTransitionLayout, this)
                    when (v) {
                        HomeView.GRID -> GridHome(games, parted, focusedUid, actions, shared, home, front)
                        HomeView.CAROUSEL -> CarouselHome(games, parted, focusedUid, actions, shared, home, front)
                    }
                }
            }
        }
        val adds = games == null || games.isNotEmpty()
        var onPlus by remember { mutableStateOf(false) }
        Row(
            Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(Space.l)
                .onFocusChanged { home.onButtons = it.hasFocus }
                .onKeyEvent { e ->
                    val to = when (e.key) {
                        Key.DirectionUp -> home::toGames
                        Key.DirectionLeft -> if (onPlus) home::toButtons else null
                        Key.DirectionRight -> if (!onPlus && adds) home::toPlus else null
                        Key.DirectionDown -> null
                        else -> return@onKeyEvent false
                    }
                    val side = when (e.key) { Key.DirectionLeft -> -1f; Key.DirectionRight -> 1f; else -> 0f }
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 && to?.invoke() != true) sounds.play(Cue.EDGE, side)
                    true
                },
            horizontalArrangement = Arrangement.spacedBy(Space.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val scheme = MaterialTheme.colorScheme
            RoundButton(home, home.gear, 52.dp, scheme.secondaryContainer, scheme.onBackground, actions.settings) { Icon(Sliders, "Settings") }
            if (adds) {
                RoundButton(home, home.plus, 60.dp, scheme.primary, scheme.onPrimary, actions.add, Modifier.onFocusChanged { onPlus = it.isFocused }) {
                    Icon(Plus, "Add a game", Modifier.size(28.dp))
                }
            }
        }
    }
}

/** The gear or the plus. */
@Composable
private fun RoundButton(home: HomeFocus, focus: FocusRequester, size: Dp, ground: Color, ink: Color, click: () -> Unit, modifier: Modifier = Modifier, icon: @Composable () -> Unit) = Ringed {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ring by animateFloatAsState(if (focused) 1f else 0f, Motion.fade(), label = "ring")
    FilledIconButton(
        click, modifier.size(size).focusRequester(focus).focusProperties { if (!home.open) canFocus = false }.focusRing(ring),
        colors = IconButtonDefaults.filledIconButtonColors(ground, ink), interactionSource = source, content = icon,
    )
}

/** The buttons of a controller that only Home has. */
private val EXTRA_KEYS = setOf(Key.ButtonL1, Key.ButtonR1, Key.ButtonX, Key.ButtonStart)

/** A held direction goes on every [HELD_MS], not twenty times a second as Android repeats it: a person can stop where they want to. */
private fun Modifier.steady(): Modifier = composed {
    val last = remember { longArrayOf(0) }
    onPreviewKeyEvent { e ->
        val native = e.nativeKeyEvent
        if (e.key !in DIRECTIONS || e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        val early = native.repeatCount > 0 && native.eventTime - last[0] < HELD_MS
        if (!early) last[0] = native.eventTime
        early
    }
}

private const val HELD_MS = 120L

/** Lets one game's cover be the same object in both views. */
@OptIn(ExperimentalSharedTransitionApi::class)
class SharedCovers(private val transition: SharedTransitionScope, private val visibility: AnimatedVisibilityScope) {
    /** A cover is on its way from one view to the other: it is not where its place is. */
    val flying: Boolean get() = transition.isTransitionActive

    @Composable
    fun modifier(uid: String): Modifier = with(transition) {
        Modifier.sharedElement(rememberSharedContentState(uid), visibility, boundsTransform = { _, _ -> Motion.focus() })
    }
}

@Composable
private fun EmptyHome(add: () -> Unit, home: HomeFocus, front: Boolean) = Ringed {
    val sounds = LocalSounds.current
    val mode = LocalInputModeManager.current.inputMode
    val focus = remember { FocusRequester() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val ring by animateFloatAsState(if (focused || home.onButtons) 1f else 0f, Motion.fade(), label = "ring")
    val rest by animateFloatAsState(if (home.onButtons) 1f else 0f, Motion.fade(), label = "ring at rest")
    DisposableEffect(home) { home.games = focus; onDispose { } }   // not a SideEffect: those come after the effect below
    LaunchedEffect(front, mode) { if (front && mode == InputMode.Keyboard && !home.open) home.toGames() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(Space.xl),
        verticalArrangement = Arrangement.spacedBy(Space.m, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("No games yet", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Text(
            "Pick a game file or folder on this phone.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp),
        )
        Button(
            add,
            Modifier.padding(top = Space.s).focusRequester(focus).onFocusChanged { if (it.isFocused) home.open = false }
                .onKeyEvent { e ->
                    if (e.key !in DIRECTIONS) return@onKeyEvent false
                    val leaves = e.key == Key.DirectionDown || e.key == Key.DirectionRight
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0 && !(leaves && home.toButtons())) sounds.play(Cue.EDGE)
                    true
                }
                .focusRing(ring, rest = rest),
            interactionSource = source,
        ) {
            Icon(Icons.Rounded.Add, null, Modifier.padding(end = Space.s))
            Text("Add a game")
        }
    }
}
