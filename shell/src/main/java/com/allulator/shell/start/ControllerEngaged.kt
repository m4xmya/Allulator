package com.allulator.shell.start

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import com.allulator.ui.Accent
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.ui.take

/** A controller that was connected just now. @param id Android's, for as long as it stays */
class Engaged(val id: Int, val name: String)

/** What the animation and the app under it both follow. */
internal class EngageStage(private val look: Float = LOOK) {
    /** Where it is, as in [EngageTime]. Read while drawing only, so that nothing is composed anew for it. */
    var time by mutableFloatStateOf(0f)
    /** The app is there again and has the controller. */
    var home by mutableStateOf(false)
    /** The button that is held down. */
    var held: Key? = null
    /** A button ended it, so the ring has to be on something. */
    var byKey = false
    private var hole: EngageHole? = null

    fun hole(size: Size, dp: Float): EngageHole = hole?.takeIf { it.camera.size == size && it.camera.dp == dp } ?: EngageHole(EngageCamera(size, dp, look)).also { hole = it }
}

/**
 * The app while a controller is engaged: a little smaller until the two halves hit, then inside the A's screen, where the camera dives into it.
 * It is the real app, whatever is open in it.
 */
internal fun Modifier.engagedWith(stage: EngageStage, ground: Color): Modifier = this
    .layout { app, room -> app.measure(room).let { layout(it.width, it.height) { it.place(0, 0, if (EngageHole.inside(stage.time)) 1f else 0f) } } }
    .drawWithContent {
        val t = stage.time
        if (!EngageHole.inside(t)) drawContent()
        else if (EngageHole.seen(t) > 0) clipPath(stage.hole(size, density).at(t)) { this@drawWithContent.drawContent() }
    }
    .graphicsLayer {
        val t = stage.time
        transformOrigin = TransformOrigin(0f, 0f)
        clip = true
        alpha = EngageHole.seen(t)
        val camera = stage.hole(size, density).camera
        if (EngageHole.inside(t)) {
            camera.at(t)
            scaleX = camera.appScale
            translationX = camera.appAt.x
            translationY = camera.appAt.y
        } else {
            scaleX = EngageHole.back(t)
            translationX = size.width / 2 * (1 - scaleX)
            translationY = size.height / 2 * (1 - scaleX)
        }
        scaleY = scaleX
    }
    .background(ground)
    .then(if (stage.home) Modifier else Modifier.clearAndSetSemantics { })

/**
 * A tap anywhere or any button ends it, and does nothing else. This is asked before the app is: the app may lie over the animation, and a
 * sheet never lets go of the focus. From [EngageStage.home] on the buttons are the app's again.
 */
internal fun Modifier.pressEnds(stage: EngageStage, end: () -> Unit): Modifier = onPreviewKeyEvent { e ->
    if (stage.home || e.key in VOLUME) return@onPreviewKeyEvent false
    // when the button is let go: the app must not get half of a press
    if (e.type == KeyEventType.KeyDown) stage.held = e.key else if (stage.held == e.key) { stage.byKey = true; end() }
    true
}.pointerInput(stage) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).consume()
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        end()
    }
}

private val VOLUME = setOf(Key.VolumeUp, Key.VolumeDown, Key.VolumeMute)

/**
 * A controller was connected: the two halves of one close over the app, its buttons are pressed one after the other, and the camera flies back
 * from what turns out to be Allulator's own icon, and into its screen, where the app is. It has its own clock, not the phone's animation speed:
 * the sound has one length. A tap or any button ends it.
 *
 * @param playing false once it is over or was ended: what is left of the picture only fades
 * @param done called once it is over or ended, and when its window goes
 */
@Composable
internal fun ControllerEngaged(who: Engaged, stage: EngageStage, accent: Accent, playing: Boolean, done: () -> Unit) {
    val ctx = LocalContext.current
    val sounds = LocalSounds.current
    val modes = LocalInputModeManager.current
    val texts = rememberTextMeasurer()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.take() }
    LaunchedEffect(playing) {
        if (!playing) { if (stage.byKey) modes.requestInputMode(InputMode.Keyboard); return@LaunchedEffect }
        if (ctx.isCalm()) {
            stage.time = EngageTime.STILL
            sounds.play(Cue.DONE)   // the blows of the other one have nothing to go with here
            val start = withFrameMillis { it }
            while (withFrameMillis { it } - start < EngageTime.CALM_MS) Unit
        } else {
            val feel = EngageFeel(ctx, who.id)
            var whole = false
            try {
                sounds.play(Cue.ENGAGE)
                feel.start()
                val start = withFrameMillis { it }
                do {
                    val t = (withFrameMillis { it } - start) / 1000f * EngageTime.SPEED
                    stage.time = t.coerceAtMost(EngageTime.OVER)
                    feel.at(t)
                    // on the last beat, not at the end: the ring is on the game then, also for someone who touched the screen before
                    if (t >= EngageTime.HOME && !stage.home) { modes.requestInputMode(InputMode.Keyboard); stage.home = true }
                } while (t < EngageTime.OVER)
                whole = true
            } finally {
                if (!whole) { sounds.stop(Cue.ENGAGE); feel.stop() }
            }
        }
        modes.requestInputMode(InputMode.Keyboard)
        done()
    }
    DisposableEffect(Unit) { onDispose(done) }
    BackHandler(playing) { done() }

    Box(
        Modifier.fillMaxSize()
            .semantics { contentDescription = listOf("Controller engaged", who.name).filter(String::isNotEmpty).joinToString(", "); liveRegion = LiveRegionMode.Polite }
            .focusRequester(focus)
            .focusable()   // a button is heard only while something has the focus
            .drawWithCache {
                val camera = EngageCamera(size, density)
                val picture = EngagePicture(accent, camera, texts.words(camera, this), texts.name(who.name, camera, this))
                onDrawBehind { with(picture) { draw(stage.time) } }
            },
    )
}

private fun TextMeasurer.words(camera: EngageCamera, density: Density) = listOf("Controller", "engaged").map {
    measure(it, with(density) { TextStyle(fontSize = camera.letters.toSp(), fontWeight = FontWeight.SemiBold, letterSpacing = (-0.025).em) }, softWrap = false, maxLines = 1, density = density)
}

/** On one line. A long one ends in "…". */
private fun TextMeasurer.name(name: String, camera: EngageCamera, density: Density) = if (name.isEmpty()) null else measure(
    name, with(density) { TextStyle(fontSize = camera.small.toSp(), fontWeight = FontWeight.Medium) }, TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
    constraints = Constraints(maxWidth = (camera.size.width * 0.92f).toInt()), density = density,
)
