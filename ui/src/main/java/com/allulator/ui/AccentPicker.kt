package com.allulator.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The icon as a launcher with round icons shows it: the middle 72 of the drawing's 108. */
@Composable
fun AccentIcon(accent: Accent, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape), Alignment.Center) {
        Image(painterResource(accent.back), null, Modifier.requiredSize(size * 1.5f))
        Image(painterResource(accent.front), null, Modifier.requiredSize(size * 1.5f))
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
private fun Choice(accent: Accent, chosen: Boolean, modifier: Modifier, choose: () -> Unit) {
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
