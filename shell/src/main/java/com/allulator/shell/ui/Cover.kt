package com.allulator.shell.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.ui.Motion
import com.allulator.ui.Radius
import com.allulator.ui.Space
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

const val COVER_RATIO = 2f / 3f
private val COVER_SIZES = intArrayOf(256, 600, 1200)

/** Pictures from files, decoded near the size they are drawn at. The key has the file's time, so new art replaces old art. */
object Pictures {
    /** Where files are read. The screen tests read them at once instead. */
    internal var reader: CoroutineDispatcher = Dispatchers.IO

    private val cache = object : LruCache<String, ImageBitmap>(64 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4 / 1024
    }

    private fun key(file: File, width: Int) = "${file.path}:${file.lastModified()}:$width"

    fun cached(file: File, width: Int): ImageBitmap? = cache.get(key(file, width))

    /** Blocking. Null when the file is not a picture. */
    fun load(file: File, width: Int): ImageBitmap? {
        val key = key(file, width)
        cache.get(key)?.let { return it }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (width > 0 && bounds.outWidth / (inSampleSize * 2) >= width) inSampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap() ?: return null
        cache.put(key, bitmap)
        return bitmap
    }
}

/** @param hold keep the last file's picture until the new one is read, for a background that fades from one to the other */
@Composable
fun rememberPicture(file: File?, widthPx: Int, hold: Boolean = false): ImageBitmap? {
    // the file's time is part of the key: the same path gets a new picture when art is replaced
    val stamp = remember(file) { file?.lastModified() ?: 0 }
    val state = if (hold) remember { mutableStateOf<ImageBitmap?>(null) }
    else remember(file, stamp, widthPx) { mutableStateOf(file?.let { Pictures.cached(it, widthPx) }) }
    LaunchedEffect(file, stamp, widthPx) {
        state.value = file?.let { Pictures.cached(it, widthPx) ?: withContext(Pictures.reader) { Pictures.load(it, widthPx) } }
    }
    return state.value
}

/** What Home draws of a game: the library's entry and its artwork. */
data class HomeGame(val ref: GameRef, val cover: File?, val banner: File?)

/** The picture of a cover: the art, or a plain card with the engine's icon and the title. No input, no frame. */
@Composable
fun CoverArt(game: HomeGame, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.clip(Radius.cover).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        // one of a few sizes, so the grid's and the carousel's cover is the same picture and does not fade in again on the way
        val width = with(LocalDensity.current) { maxWidth.roundToPx() }.let { w -> COVER_SIZES.firstOrNull { w <= it } ?: COVER_SIZES.last() }
        val art = rememberPicture(game.cover, width)
        Crossfade(art, animationSpec = Motion.fade(), label = "cover") { picture ->
            if (picture != null) {
                Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                PlainCover(game, width)
            }
        }
    }
}

@Composable
private fun PlainCover(game: HomeGame, widthPx: Int) {
    val icon = rememberPicture(game.ref.icon, widthPx)
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    // a colour of its own for each game, always the same one
    val hue = remember(game.ref.uid) { (game.ref.uid.hashCode() and 0x7fffffff) % 360f }
    val top = Color.hsv(hue, 0.42f, if (dark) 0.40f else 0.88f)
    val low = Color.hsv((hue + 24f) % 360f, 0.55f, if (dark) 0.16f else 0.66f)
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, low)))) {
        val small = maxWidth < 90.dp   // beside the title, on a game's sheet
        if (icon != null) {
            Image(
                icon, null, contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.Center).fillMaxWidth(0.52f).aspectRatio(1f).padding(bottom = Space.s).clip(Radius.cover),
            )
        } else if (small) {
            Icon(Icons.Rounded.SportsEsports, null, Modifier.align(Alignment.Center), tint = Color.White)
        }
        if (!small) Text(
            game.ref.title,
            style = MaterialTheme.typography.titleSmall,
            color = Color.White,
            textAlign = TextAlign.Center,
            maxLines = if (icon != null) 2 else 5,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(if (icon != null) Alignment.BottomCenter else Alignment.Center).fillMaxWidth().padding(Space.m),
        )
    }
}

/** What a game that cannot start right now says on its cover. */
fun GameRef.statusLabel(): String? = when (status) {
    GameStatus.READY -> null
    GameStatus.NEEDS_SETUP -> "Set up"
    GameStatus.BUSY -> "Preparing"
    GameStatus.MISSING -> "Files missing"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CoverCard(
    game: HomeGame,
    modifier: Modifier = Modifier,
    interaction: MutableInteractionSource = remember { MutableInteractionSource() },
    /** Drawn as focused whatever has the focus: the carousel's middle card. */
    selected: Boolean = false,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val focused by interaction.collectIsFocusedAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        when { pressed -> 0.965f; focused && !selected -> 1.045f; else -> 1f },
        if (pressed) Motion.press() else Motion.focus(), label = "scale",
    )
    val ring by animateFloatAsState(if (focused || selected) 1f else 0f, Motion.fade(), label = "ring")
    val status = game.ref.statusLabel()
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .aspectRatio(COVER_RATIO)
            .semantics(mergeDescendants = true) {
                contentDescription = listOfNotNull(game.ref.title, status).joinToString(", ")
            }
            .border(2.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = ring), Radius.cover)
            .clip(Radius.cover)
            .combinedClickable(interaction, indication = null, onLongClick = onMore, onLongClickLabel = "Game options", onClickLabel = "Play", onClick = onClick),
    ) {
        CoverArt(game, Modifier.fillMaxSize().padding(if (ring > 0f) (3.5.dp * ring) else 0.dp).graphicsLayer {
            alpha = if (game.ref.status == GameStatus.MISSING) 0.45f else 1f
        })
        if (status != null) {
            Text(
                status,
                style = MaterialTheme.typography.labelMedium,
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC0B0C10)).padding(vertical = 6.dp),
            )
        }
    }
}

@Composable
fun SmallCover(game: HomeGame, modifier: Modifier = Modifier) = CoverArt(game, modifier.size(width = 64.dp, height = 96.dp))
