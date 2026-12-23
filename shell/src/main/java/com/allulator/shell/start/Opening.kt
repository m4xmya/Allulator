package com.allulator.shell.start

import android.content.Context
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.min
import com.allulator.ui.Accent
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.take

/** Milliseconds, as the design has them. */
internal object OpeningTime {
    /** Android's own start window goes meanwhile. It has the same colour, so nobody sees this. */
    const val HOLD = 120
    /** The logo comes up. */
    const val RISE = 1100
    /** From the logo's first moment to Home. */
    const val ALL = 2300
    /** The same with animations switched off in the phone's settings: the logo only stands there. */
    const val CALM = 900
    /** The end of the ground's gradient comes in, and at the end the whole opening goes. */
    const val FADE = 400
}

/** The person has switched animations off. */
internal fun Context.isCalm(): Boolean = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private val RISING = CubicBezierEasing(0.2f, 1.2f, 0.4f, 1f)
private val VOLUME = setOf(Key.VolumeUp, Key.VolumeDown, Key.VolumeMute)

/**
 * The opening of the app: its logo comes up on the icon's own ground, with the first sound of the set the person chose. It has its own
 * clock, not the phone's animation speed: the sound has one length. A tap or any button ends it.
 *
 * @param settled the logo stands still: what is drawn under it now cannot make it stutter
 * @param done called once it is over or ended, and when its window goes
 */
@Composable
fun Opening(accent: Accent, settled: () -> Unit, done: () -> Unit) {
    val sounds = LocalSounds.current
    val calm = LocalContext.current.isCalm()
    val focus = remember { FocusRequester() }
    var time by remember { mutableLongStateOf(-1) }
    LaunchedEffect(Unit) { focus.take() }
    LaunchedEffect(Unit) {
        sounds.play(Cue.BOOT)
        val start = withFrameMillis { it }
        val end = OpeningTime.HOLD + if (calm) OpeningTime.CALM else OpeningTime.ALL
        do {
            time = withFrameMillis { it } - start
            if (time >= if (calm) 0 else OpeningTime.HOLD + OpeningTime.RISE) settled()
        } while (time < end)
        done()
    }
    DisposableEffect(Unit) { onDispose(done) }
    BackHandler { done() }

    var held by remember { mutableLongStateOf(-1) }
    BoxWithConstraints(
        Modifier.fillMaxSize().semantics { contentDescription = "Allulator" }
            .pointerInput(Unit) { detectTapGestures { done() } }
            .focusRequester(focus)
            .onKeyEvent { e ->
                if (e.key in VOLUME) return@onKeyEvent false
                // when the button is let go: what comes after the opening must not get half of a press
                if (e.type == KeyEventType.KeyDown) held = e.key.keyCode else if (held == e.key.keyCode) done()
                true
            }
            .focusable()
            .drawBehind {
                drawRect(accent.ground)
                // from corner to corner along the diagonal of a square, as the icon's is
                val reach = (size.width + size.height) / 4
                val ground = Brush.linearGradient(listOf(accent.ground, accent.groundEnd), Offset(center.x - reach, center.y - reach), Offset(center.x + reach, center.y + reach))
                drawRect(ground, alpha = if (calm) 1f else (time.toFloat() / OpeningTime.FADE).coerceIn(0f, 1f))
            },
        contentAlignment = Alignment.Center,
    ) {
        // the drawing is the middle 72 of 108, as in the icon on the home screen
        val size = min(maxWidth, maxHeight) * 0.88f * 1.5f
        Image(
            painterResource(accent.front), null,
            Modifier.requiredSize(size).graphicsLayer {
                val up = if (calm) 1f else RISING.transform(((time - OpeningTime.HOLD).toFloat() / OpeningTime.RISE).coerceIn(0f, 1f))
                scaleX = 0.6f + 0.4f * up
                scaleY = scaleX
                alpha = up.coerceIn(0f, 1f)
            },
        )
    }
}
