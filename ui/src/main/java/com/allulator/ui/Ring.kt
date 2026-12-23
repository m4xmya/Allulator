package com.allulator.ui

import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * What a controller is on: a ring around the thing, with a gap between them, so that it is seen on any picture and in any colour. It is
 * drawn outside of the thing and takes no room. Put it before what clips.
 *
 * @param strength 0 not there, 1 there
 * @param corner the thing's own corners. [Dp.Infinity]: a circle or a pill
 * @param gap the colour of the gap, where something else could be behind it
 * @param rest 1: the focus is elsewhere, and will come back to this one
 */
@Composable
fun Modifier.focusRing(strength: Float, corner: Dp = Dp.Infinity, gap: Color = Color.Transparent, rest: Float = 0f): Modifier {
    val color = MaterialTheme.colorScheme.primary
    return if (strength <= 0f) this else drawBehind {
        ring(0.dp, RING_GAP, corner, gap.copy(alpha = gap.alpha * strength))
        ring(RING_GAP, lerp(RING.value, REST_RING.value, rest).dp, corner, color.copy(alpha = strength * lerp(1f, REST_ALPHA, rest)))
    }
}

/**
 * For what shows the focus with a ring or a border: the strong shade that the theme lays over everything else with the focus would only
 * make its colours and its words hard to see.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Ringed(content: @Composable () -> Unit) = CompositionLocalProvider(LocalRippleConfiguration provides LIGHT, content = content)

@OptIn(ExperimentalMaterial3Api::class)
private val LIGHT = RippleConfiguration(rippleAlpha = RippleAlpha(draggedAlpha = 0.16f, focusedAlpha = 0.08f, hoveredAlpha = 0.08f, pressedAlpha = 0.12f))

private val RING = 3.dp
private val RING_GAP = 3.dp
private val REST_RING = 2.dp
private const val REST_ALPHA = 0.45f

private fun DrawScope.ring(away: Dp, width: Dp, corner: Dp, color: Color) {
    if (color.alpha == 0f) return
    val out = (away + width / 2).toPx()   // to the middle of the line
    val area = Size(size.width + out * 2, size.height + out * 2)
    val round = if (corner == Dp.Infinity) minOf(area.width, area.height) / 2 else corner.toPx() + out
    drawRoundRect(color, Offset(-out, -out), area, CornerRadius(round), Stroke(width.toPx()))
}
