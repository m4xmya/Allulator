package com.allulator.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.allulator.core.Setting

/** The icon as a launcher with round icons shows it: the middle 72 of the drawing's 108. */
@Composable
fun AccentIcon(accent: Accent, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape), Alignment.Center) {
        Image(painterResource(accent.back), null, Modifier.requiredSize(size * 1.5f))
        Image(painterResource(accent.front), null, Modifier.requiredSize(size * 1.5f))
    }
}

/** The key of the row that has the six icons in it. */
const val ACCENT_ROW = "accent"

/**
 * What the row of the app's colour needs.
 *
 * @param choose the colour, and how it was reached: -1 or 1 with left or right on the row, 0 by a tap
 */
class Colours(val chosen: Accent, val choose: (Accent, Int) -> Unit)

/** The row in Settings: the six icons are in it. A tap on one takes it, left and right go to the next one, and the row itself opens the list. */
@Composable
internal fun AccentRow(s: Setting.Action, colours: Colours, open: () -> Unit) = Ringed {
    val scheme = MaterialTheme.colorScheme
    val sounds = LocalSounds.current
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    fun turn(by: Int): Boolean {
        val next = Accent.entries.getOrNull(colours.chosen.ordinal + by)
        if (next == null) sounds.play(Cue.EDGE, by.toFloat()) else colours.choose(next, by)
        return true
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().turns(::turn).border(2.dp, if (focused) scheme.primary else Color.Transparent, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp))
            .clickable(source, androidx.compose.material3.ripple(), role = Role.Button, onClick = open).padding(horizontal = Space.l, vertical = Space.m),
    ) {
        val narrow = maxWidth < 460.dp
        val name = @Composable { modifier: Modifier ->
            Column(modifier) {
                Text(s.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(s.note, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
        val icons = @Composable {
            Row(horizontalArrangement = Arrangement.spacedBy(if (narrow) Space.xs else Space.s)) {
                Accent.entries.forEach { a ->
                    Box(
                        // tapped by a finger only: a controller has the row, not six things in it
                        Modifier.focusProperties { canFocus = false }.clip(CircleShape)
                            .selectable(a == colours.chosen, role = Role.RadioButton) { colours.choose(a, 0) }
                            .border(2.5.dp, if (a == colours.chosen) scheme.primary else Color.Transparent, CircleShape).padding(5.5.dp)
                            .semantics { contentDescription = a.label },
                    ) { AccentIcon(a, if (narrow) 34.dp else 40.dp) }
                }
            }
        }
        if (narrow) Column(verticalArrangement = Arrangement.spacedBy(Space.s)) { name(Modifier); icons() }
        else Row(verticalAlignment = Alignment.CenterVertically) { name(Modifier.weight(1f)); icons() }
    }
}

/** The six icons to choose from, three in a row, so that a controller's four directions reach every one. */
@Composable
fun AccentPicker(chosen: Accent, choose: (Accent) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
        Accent.entries.chunked(3).forEach { line ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s)) {
                line.forEach { a -> Choice(a, a == chosen, Modifier.weight(1f)) { choose(a) } }
            }
        }
    }
}

@Composable
private fun Choice(accent: Accent, chosen: Boolean, modifier: Modifier, choose: () -> Unit) = Ringed {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(
        modifier.border(2.dp, if (focused) scheme.primary else Color.Transparent, Radius.card).clip(Radius.card)
            .selectable(chosen, source, androidx.compose.material3.ripple(), role = Role.RadioButton, onClick = choose).padding(vertical = Space.m),
        Arrangement.spacedBy(Space.s), Alignment.CenterHorizontally,
    ) {
        // a gap between the icon and its ring: some grounds are close to the ring's colour
        Box(Modifier.border(2.5.dp, if (chosen) scheme.primary else Color.Transparent, CircleShape).padding(5.dp)) { AccentIcon(accent, 60.dp) }
        Text(accent.label, style = MaterialTheme.typography.bodyMedium, color = if (chosen) scheme.primary else scheme.onSurface)
    }
}
