package com.allulator.shell.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.allulator.shell.ui.COVER_CORNER
import com.allulator.shell.ui.COVER_RATIO
import com.allulator.shell.ui.CoverCard
import com.allulator.shell.ui.HomeGame
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.Motion
import com.allulator.ui.Radius
import com.allulator.ui.Space
import com.allulator.shell.ui.rememberPicture
import com.allulator.shell.ui.line
import com.allulator.ui.focusRing
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val SIDE_SCALE = 0.78f

/**
 * P25: one row of covers. The middle one is the game: larger, lifted, its title below and its banner behind everything. The row
 * itself has the focus, so left and right move it, A plays and Y opens the sheet. Down, and right after the last game, lead to the
 * buttons: the row fills the screen, so a search for something below it would find nothing.
 */
@Composable
fun CarouselHome(games: List<HomeGame>, focusedUid: String, actions: HomeActions, shared: SharedCovers?, home: HomeFocus, front: Boolean) {
    val pager = rememberPagerState(initialPage = remember { games.indexOfFirst { it.ref.uid == focusedUid }.coerceAtLeast(0) }) { games.size }
    val current = games[pager.targetPage.coerceIn(0, games.lastIndex)]
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val sounds = LocalSounds.current
    val focus = remember { FocusRequester() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    DisposableEffect(home) { home.games = focus; onDispose { } }   // not a SideEffect: those come after the effect below
    // with a finger too: the first press of a controller then already moves the row
    LaunchedEffect(front) { if (front && !home.open) home.toGames() }
    val resting by animateFloatAsState(if (home.onButtons) 1f else 0f, Motion.fade(), label = "ring at rest")
    LaunchedEffect(pager, games) {
        var last = pager.targetPage
        snapshotFlow { pager.targetPage }.drop(1).collect {
            sounds.play(Cue.MOVE, if (it > last) 1f else -1f, (1f + (it - 3) * 0.012f).coerceIn(0.94f, 1.08f))   // a little higher with each game
            last = it
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            games.getOrNull(it)?.let(actions.focused)
        }
    }
    fun move(by: Int) = scope.launch {
        pager.animateScrollToPage((pager.targetPage + by).coerceIn(0, games.lastIndex), animationSpec = Motion.focus())
    }

    Banner(current)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) home.open = false }
            .onKeyEvent { e ->
                val pressed = e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0   // a held direction stops at an end, and says so once
                val step = when (e.key) {
                    Key.DirectionLeft -> if (rtl) 1 else -1
                    Key.DirectionRight -> if (rtl) -1 else 1
                    else -> 0
                }
                when {
                    step != 0 -> {
                        val target = pager.targetPage + step
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent true
                        if (target in games.indices) move(step)
                        else if (pressed && !(step > 0 && home.toButtons())) sounds.play(Cue.EDGE, step.toFloat())
                        true
                    }
                    e.key == Key.DirectionDown || e.key == Key.DirectionUp -> {
                        if (pressed && !(e.key == Key.DirectionDown && home.toButtons())) sounds.play(Cue.EDGE)
                        true
                    }
                    e.key in PLAY_KEYS -> { if (e.type == KeyEventType.KeyUp) actions.play(current); true }
                    e.key in MORE_KEYS -> { if (e.type == KeyEventType.KeyUp) actions.more(current); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        // Tall screens are limited by the width, wide ones by the height (the title and the buttons need theirs).
        val coverHeight = min(maxHeight * 0.62f, (maxWidth * 0.58f) / COVER_RATIO)
        val coverWidth = coverHeight * COVER_RATIO
        val sidePadding = (maxWidth - coverWidth) / 2
        val low = maxHeight < 350.dp && maxWidth >= 400.dp
        val narrow = maxWidth <= 460.dp
        val back = MaterialTheme.colorScheme.background
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HorizontalPager(
                pager,
                Modifier.fillMaxWidth().height(coverHeight + Space.xl * 2),
                contentPadding = PaddingValues(horizontal = sidePadding),
                pageSize = PageSize.Fixed(coverWidth),
                beyondViewportPageCount = 2,
                verticalAlignment = Alignment.CenterVertically,
                key = { games.getOrNull(it)?.ref?.uid ?: it },
                flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(6), snapAnimationSpec = Motion.focus()),
            ) { page ->
                val game = games.getOrNull(page) ?: return@HorizontalPager
                val ring by animateFloatAsState(if (page == pager.targetPage) 1f else 0f, Motion.fade(), label = "ring")
                CoverCard(
                    game,
                    Modifier
                        .graphicsLayer {
                            val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                            val s = lerp(1f, SIDE_SCALE, away)
                            scaleX = s
                            scaleY = s
                        }
                        // outside of the two layers below: they end at the cover's edges, and would cut the shadow off as a square behind its round corners
                        .shadow(if (shared?.flying == true) 0.dp else if (page == pager.targetPage) 24.dp else 6.dp, Radius.cover, clip = false)
                        .focusRing(if (shared?.flying == true) 0f else ring, COVER_CORNER, back, resting)
                        .graphicsLayer {
                            val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue
                            alpha = lerp(1f, 0f, (away - 3f).coerceIn(0f, 1f))
                        }
                        .background(if (shared?.flying == true) Color.Transparent else back, Radius.cover)   // or the shadow shows through the cover
                        .graphicsLayer {
                            val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue
                            alpha = lerp(1f, 0.62f, away.coerceAtMost(1f))
                        }
                        .then(shared?.modifier(game.ref.uid) ?: Modifier)
                        .width(coverWidth)
                        .focusProperties { canFocus = false },   // the row has the focus, not one of its covers
                    onClick = { if (page == pager.targetPage) actions.play(game) else move(page - pager.targetPage) },
                    onMore = { actions.more(game) },
                )
            }
            Title(current, low, narrow)
        }
    }
}

/** @param low there is little height: the name and the platform on one line */
@Composable
private fun Title(game: HomeGame, low: Boolean, narrow: Boolean) {
    AnimatedContent(game, transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, contentKey = { it.ref.uid }, label = "title") { g ->
        val name = MaterialTheme.typography.titleLarge.let { if (low) it.copy(fontSize = 16.sp) else if (narrow) it.copy(fontSize = 19.sp) else it }
        val title = @Composable { modifier: Modifier ->
            Text(
                g.ref.title, modifier, style = name, color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
        }
        val line = @Composable { modifier: Modifier ->
            Text(
                g.ref.line, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (low) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
        }
        // clear of the gear and the plus at the side when they are beside it
        val sides = if (narrow) Space.xl else 144.dp
        if (low) Row(Modifier.fillMaxWidth().padding(horizontal = sides), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            title(Modifier.weight(1f, fill = false))
            line(Modifier)
        } else Column(Modifier.fillMaxWidth().padding(horizontal = sides), horizontalAlignment = Alignment.CenterHorizontally) {
            title(Modifier)
            line(Modifier.padding(top = 2.dp))
        }
    }
}

/** The game's banner, or its cover, blurred behind the row and dark enough to read on. */
@Composable
private fun Banner(game: HomeGame) {
    val back = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize()) {
        val picture = rememberPicture(game.banner ?: game.cover ?: game.ref.icon, 480, hold = true)
        Crossfade(picture, animationSpec = Motion.slowFade(), label = "banner") {
            if (it != null) Image(it, null, Modifier.fillMaxSize().blur(36.dp), contentScale = ContentScale.Crop, alpha = 0.55f)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to back.copy(alpha = 0.35f), 0.55f to back.copy(alpha = 0.58f), 1f to back)))
    }
}
