package com.allulator.shell.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.allulator.ui.PlatformLook
import com.allulator.ui.PlatformPattern

/** The same dark ground for every game, in a light theme too: a cover does not change with the theme. */
private val GROUND = Color(0xFF1E1F25)
private val GROUND_LOW = Color(0xFF0D0E11)

/**
 * The card of a game that has no picture. All of them are made alike: the ground and pattern of its platform (as beside a running game),
 * the game's own icon on a tile at the lower left with its light behind it, the name below, the platform's mark in the corner.
 */
@Composable
internal fun PlainCover(game: HomeGame, widthPx: Int) {
    val look = PlatformLook.of(game.ref.engine)
    val icon = rememberPicture(game.ref.icon, widthPx)
    val own = Color(look.color)
    val light = remember(icon) { icon?.let(::lightOf) ?: own }
    val pattern = remember(look) { PlatformPattern(look) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(GROUND, GROUND_LOW)))) {
        val w = maxWidth
        val small = w < 90.dp   // beside the title, on a game's sheet
        val edge = w * 0.09f
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Brush.radialGradient(listOf(own.copy(alpha = 0.24f), own.copy(alpha = 0f)), Offset(size.width, 0f), size.width * 1.1f))
            drawIntoCanvas { pattern.draw(it.nativeCanvas, 0f, 0f, size.width, size.height, size.width / PATTERN_W, GROUND.toArgb()) }
            // the pattern gives way to the name
            drawRect(Brush.verticalGradient(0.35f to GROUND_LOW.copy(alpha = 0f), 0.95f to GROUND_LOW.copy(alpha = 0.92f)))
            drawRect(Brush.radialGradient(listOf(light.copy(alpha = 0.50f), light.copy(alpha = 0f)), Offset(size.width * 0.27f, size.height * (if (small) 0.5f else 0.62f)), size.width * 0.78f))
        }
        if (small) {
            Tile(look, icon, w * 0.62f, Modifier.align(Alignment.Center))
            return@BoxWithConstraints
        }
        Mark(look, own, w * 0.13f, Modifier.align(Alignment.TopEnd).padding(edge))
        Column(Modifier.align(Alignment.BottomStart).padding(start = edge, end = edge, bottom = edge + if (game.ref.statusLabel() != null) STATUS_H else 0.dp)) {
            Tile(look, icon, w * 0.38f)
            Spacer(Modifier.height(w * 0.07f))
            val letters = (w.value * 0.105f).coerceIn(13f, 27f)
            Text(
                game.ref.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = letters.sp, lineHeight = (letters * 1.18f).sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The game's icon as a square with round corners, whatever its own shape is. Without one, the platform's mark. */
@Composable
private fun Tile(look: PlatformLook, icon: ImageBitmap?, side: Dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(side * 0.24f)
    val own = Color(look.color)
    val ground = if (icon != null) Color.White.copy(alpha = 0.13f) else own.copy(alpha = 0.20f)
    Box(
        modifier.size(side).clip(shape).background(GROUND_LOW.copy(alpha = 0.55f)).background(ground).border(1.dp, Color.White.copy(alpha = 0.16f), shape),
        Alignment.Center,
    ) {
        if (icon == null) Mark(look, own, side * 0.56f)
        else Image(icon, null, Modifier.fillMaxSize().padding(if (remember(icon) { fills(icon) }) 0.dp else side * 0.13f), contentScale = ContentScale.Fit)
    }
}

@Composable
private fun Mark(look: PlatformLook, color: Color, side: Dp, modifier: Modifier = Modifier) {
    val pen = remember { Paint().asFrameworkPaint() }
    Box(modifier.size(side).drawBehind { drawIntoCanvas { look.mark.draw(it.nativeCanvas, size.width / 2f, size.height / 2f, size.width, color.toArgb(), pen) } })
}

/** Whether a picture has something in its corners. An icon with a shape of its own does not. */
internal fun fills(icon: ImageBitmap): Boolean {
    val p = icon.asAndroidBitmap()
    val inset = { n: Int -> (n * 0.03f).toInt() }
    val x = inset(p.width)
    val y = inset(p.height)
    return p.width == p.height && listOf(x to y, p.width - 1 - x to y, x to p.height - 1 - y, p.width - 1 - x to p.height - 1 - y).all { (a, b) -> p.getPixel(a, b) ushr 24 > 200 }
}

/** The strongest colour of an icon, bright enough to be a light. Null for one without any colour. */
internal fun lightOf(icon: ImageBitmap): Color? {
    val few = Bitmap.createScaledBitmap(icon.asAndroidBitmap(), 12, 12, true)
    val weight = FloatArray(HUES)
    val sat = FloatArray(HUES)
    val hsv = FloatArray(3)
    for (y in 0 until few.height) for (x in 0 until few.width) {
        val c = few.getPixel(x, y)
        android.graphics.Color.colorToHSV(c, hsv)
        val strong = (c ushr 24) / 255f * hsv[1] * hsv[2]
        val at = (hsv[0] / 360f * HUES).toInt().coerceAtMost(HUES - 1)
        weight[at] += strong
        sat[at] += strong * hsv[1]
    }
    val best = weight.indices.maxBy { weight[it] }
    if (weight[best] < 4f) return null
    return Color.hsv((best + 0.5f) * 360f / HUES, (sat[best] / weight[best]).coerceIn(0.35f, 0.8f), 0.95f)
}

private const val HUES = 18
/** The pattern is as large on every card as on one of this many dp. */
private const val PATTERN_W = 170f
/** The line that says why a game cannot start, over the lower end of its card. */
private val STATUS_H = 24.dp
