package com.allulator.shell.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.allulator.shell.ui.platform
import com.allulator.ui.focusRing
import kotlin.math.absoluteValue
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private const val SIDE_SCALE = 0.78f

/** How a platform's row looks while it is not the one in the middle. */
private const val AWAY_SCALE = 0.88f
private const val AWAY_ALPHA = 0.35f

/**
 * P25: one row of covers. The middle one is the game: larger, lifted, its title below and its banner behind everything. The row
 * itself has the focus, so left and right move it, A plays and Y opens the sheet. Down, and right after the last game, lead to the
 * buttons: the row fills the screen, so a search for something below it would find nothing.
 *
 * With [byPlatform] each platform has a row of its own, and up and down (or a finger) go from one to the next: the rows glide by, the
 * one that leaves grows small and dim. Each keeps its place. Down on the last one leads to the buttons.
 */
@Composable
fun CarouselHome(games: List<HomeGame>, byPlatform: Boolean, focusedUid: String, actions: HomeActions, shared: SharedCovers?, home: HomeFocus, front: Boolean) {
    val shelves = remember(games, byPlatform) { shelves(games, byPlatform) }
    val down = rememberPagerState(remember { shelves.indexOfFirst { s -> s.games.any { it.ref.uid == focusedUid } }.coerceAtLeast(0) }) { shelves.size }
    val across = shelves.map { shelf ->
        key(shelf.platform) { rememberPagerState(remember { shelf.games.indexOfFirst { it.ref.uid == focusedUid }.coerceAtLeast(0) }) { shelf.games.size } }
    }
    fun shelf() = down.targetPage.coerceIn(0, shelves.lastIndex)
    fun game(shelf: Int) = shelves[shelf].games.let { it[across[shelf].targetPage.coerceIn(0, it.lastIndex)] }
    val current = game(shelf())
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val sounds = LocalSounds.current
    val focus = remember { FocusRequester() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl

    DisposableEffect(home) { home.games = focus; onDispose { } }   // not a SideEffect: those come after the effect below
    // with a finger too: the first press of a controller then already moves the row
    LaunchedEffect(front) { if (front && !home.open) home.toGames() }
    val resting by animateFloatAsState(if (home.onButtons) 1f else 0f, Motion.fade(), label = "ring at rest")
    LaunchedEffect(shelves) {
        var last = shelf() to across[shelf()].targetPage
        snapshotFlow { shelf().let { it to across[it].targetPage } }.drop(1).collect { at ->
            val (platform, page) = at
            // a little higher with each game; up and down sound in the middle
            sounds.play(Cue.MOVE, if (platform != last.first) 0f else if (page > last.second) 1f else -1f, (1f + (page - 3) * 0.012f).coerceIn(0.94f, 1.08f))
            last = at
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
            actions.focused(game(platform))
        }
    }
    fun move(by: Int) = across[shelf()].let { row ->
        scope.launch { row.animateScrollToPage((row.targetPage + by).coerceIn(0, row.pageCount - 1), animationSpec = Motion.focus()) }
    }
    fun platform(by: Int) = scope.launch { down.animateScrollToPage((down.targetPage + by).coerceIn(0, shelves.lastIndex), animationSpec = Motion.focus()) }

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
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent true
                        val at = shelf()
                        if (across[at].targetPage + step in shelves[at].games.indices) move(step)
                        else if (pressed && !(step > 0 && home.toButtons())) sounds.play(Cue.EDGE, step.toFloat())
                        true
                    }
                    e.key == Key.DirectionDown || e.key == Key.DirectionUp -> {
                        val by = if (e.key == Key.DirectionDown) 1 else -1
                        if (e.type != KeyEventType.KeyDown) return@onKeyEvent true
                        if (down.targetPage + by in shelves.indices) platform(by)
                        else if (pressed && !(by > 0 && home.toButtons())) sounds.play(Cue.EDGE)
                        true
                    }
                    e.key in PLAY_KEYS -> { if (e.type == KeyEventType.KeyUp) actions.play(game(shelf())); true }
                    e.key in MORE_KEYS -> { if (e.type == KeyEventType.KeyUp) actions.more(game(shelf())); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        // Tall screens are limited by the width, wide ones by the height (the title and the buttons need theirs).
        val high = min(maxHeight * 0.62f, (maxWidth * 0.58f) / COVER_RATIO)
        val low = maxHeight < 350.dp && maxWidth >= 400.dp
        val narrow = maxWidth <= 460.dp
        val wide = maxWidth
        if (shelves.size == 1) Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
            Covers(shelves[0].games, across[0], high, wide, { 0f }, true, resting, shared, actions) { move(it - across[0].targetPage) }
            Title(current, low, narrow, platform = true)
        } else {
            val letters = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val name = 28.dp * letters
            val title = (if (low) 28.dp else 52.dp) * letters
            val hint = 32.dp
            val coverHeight = min(high, maxHeight - Space.xl * 2 - name - title - hint * 2)
            val rowHeight = coverHeight + Space.xl * 2 + name + title
            val room = (maxHeight - rowHeight) / 2
            val seen = room >= 96.dp   // the rows above and below look in. Otherwise their names say what is there
            VerticalPager(
                down,
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(vertical = room),
                pageSize = PageSize.Fixed(rowHeight),
                beyondViewportPageCount = 1,
                key = { shelves.getOrNull(it)?.platform ?: it },
                flingBehavior = PagerDefaults.flingBehavior(down, PagerSnapDistance.atMost(1), snapAnimationSpec = Motion.focus()),
            ) { p ->
                val shelf = shelves.getOrNull(p) ?: return@VerticalPager
                fun away() = (down.currentPage - p + down.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                Column(
                    Modifier.fillMaxWidth().height(rowHeight).graphicsLayer { alpha = lerp(1f, if (seen) AWAY_ALPHA else 0f, away()) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.height(name), Alignment.Center) {
                        Text(shelf.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1)
                    }
                    Covers(shelf.games, across[p], coverHeight, wide, ::away, p == shelf(), resting, shared, actions) {
                        if (p == shelf()) move(it - across[p].targetPage) else platform(p - shelf())
                    }
                    Box(Modifier.height(title).graphicsLayer { alpha = 1f - (away() * 2).coerceAtMost(1f) }) { Title(game(p), low, narrow, platform = false) }
                }
            }
            if (!seen) {
                Beyond(shelves.getOrNull(shelf() - 1), true, Modifier.align(Alignment.TopCenter).height(hint)) { platform(-1) }
                Beyond(shelves.getOrNull(shelf() + 1), false, Modifier.align(Alignment.BottomCenter).height(hint)) { platform(1) }
            }
        }
    }
}

/** The name of the platform above or below, for a screen with no room for its row. */
@Composable
private fun Beyond(shelf: Shelf?, above: Boolean, modifier: Modifier, go: () -> Unit) =
    AnimatedContent(shelf, modifier, { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, contentKey = { it?.platform }, label = "beyond") { s ->
        if (s != null) Row(
            Modifier.fillMaxHeight().clip(Radius.cover).focusProperties { canFocus = false }.clickable(onClick = go).padding(horizontal = Space.m),
            Arrangement.spacedBy(Space.xs), Alignment.CenterVertically,
        ) {
            Icon(if (above) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            Text(s.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }

/**
 * @param off how far the row is from the middle of the screen, 0 to 1: its covers grow small, and not the row, which would end before the screen does
 * @param active the row in the middle: one of its covers has the ring
 * @param go to the page of a cover that is not the one in the middle
 */
@Composable
private fun Covers(
    games: List<HomeGame>, pager: PagerState, coverHeight: Dp, width: Dp, off: () -> Float, active: Boolean, resting: Float, shared: SharedCovers?, actions: HomeActions, go: (Int) -> Unit,
) {
    val coverWidth = coverHeight * COVER_RATIO
    val back = MaterialTheme.colorScheme.background
    HorizontalPager(
        pager,
        Modifier.fillMaxWidth().height(coverHeight + Space.xl * 2),
        contentPadding = PaddingValues(horizontal = (width - coverWidth) / 2),
        pageSize = PageSize.Fixed(coverWidth),
        beyondViewportPageCount = 2,
        verticalAlignment = Alignment.CenterVertically,
        key = { games.getOrNull(it)?.ref?.uid ?: it },
        flingBehavior = PagerDefaults.flingBehavior(pager, PagerSnapDistance.atMost(6), snapAnimationSpec = Motion.focus()),
    ) { page ->
        val game = games.getOrNull(page) ?: return@HorizontalPager
        val chosen = active && page == pager.targetPage
        val ring by animateFloatAsState(if (chosen) 1f else 0f, Motion.fade(), label = "ring")
        CoverCard(
            game,
            Modifier
                .graphicsLayer {
                    val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                    val s = lerp(1f, SIDE_SCALE, away) * lerp(1f, AWAY_SCALE, off())
                    scaleX = s
                    scaleY = s
                }
                // outside of the two layers below: they end at the cover's edges, and would cut the shadow off as a square behind its round corners
                .shadow(if (shared?.flying == true) 0.dp else if (chosen) 24.dp else 6.dp, Radius.cover, clip = false)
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
            onClick = { if (chosen) actions.play(game) else go(page) },
            onMore = { actions.more(game) },
        )
    }
}

/** @param low there is little height: all of it on one line. @param platform says the platform too, which stands above a row of its own already */
@Composable
private fun Title(game: HomeGame, low: Boolean, narrow: Boolean, platform: Boolean) {
    AnimatedContent(game, transitionSpec = { fadeIn(Motion.fade()) togetherWith fadeOut(Motion.fade()) }, contentKey = { it.ref.uid }, label = "title") { g ->
        val name = MaterialTheme.typography.titleLarge.let { if (low) it.copy(fontSize = 16.sp) else if (narrow) it.copy(fontSize = 19.sp) else it }
        val title = @Composable { modifier: Modifier ->
            Text(
                g.ref.title, modifier, style = name, color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
        }
        // the platform, and what there is to say about the game now. That it cannot start is on its cover already
        val line = @Composable { modifier: Modifier ->
            Row(modifier, Arrangement.spacedBy(Space.m)) {
                if (platform) Text(g.ref.platform, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                if (g.ref.detail.isNotEmpty()) Text(g.ref.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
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
