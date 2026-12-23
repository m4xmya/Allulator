package com.allulator.shell.game

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.allulator.shell.start.isCalm
import com.allulator.shell.ui.CoverArt
import com.allulator.shell.ui.HomeGame

private val ZOOM = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)
private const val ZOOM_MS = 1500
/** By then the game's window is there. If it is not, Home is back. */
private const val GONE_MS = 3000

/** A game starts: its cover comes up to the whole screen, until the game's own window is over it. Only a picture: it takes no press. */
@Composable
fun GameStarts(game: HomeGame, done: () -> Unit) {
    val calm = LocalContext.current.isCalm()
    var time by remember { mutableLongStateOf(0) }
    LaunchedEffect(Unit) {
        val start = withFrameMillis { it }
        do time = withFrameMillis { it } - start while (time < GONE_MS)
        done()
    }
    Box(Modifier.fillMaxSize().clearAndSetSemantics { }.background(Color(0xFF07080A))) {
        CoverArt(
            game,
            Modifier.fillMaxSize().graphicsLayer {
                val near = if (calm) 1f else ZOOM.transform((time.toFloat() / ZOOM_MS).coerceIn(0f, 1f))
                scaleX = 0.35f + 0.65f * near
                scaleY = scaleX
                alpha = near
            },
            RectangleShape,
        )
        Text(
            "Starting ${game.ref.title}",
            Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 18.dp).background(Color(0xB8000000), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
            color = Color.White, fontSize = 15.sp,
        )
    }
}
