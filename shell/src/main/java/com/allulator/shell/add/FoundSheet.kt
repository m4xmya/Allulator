package com.allulator.shell.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.core.Found
import com.allulator.ui.Radius
import com.allulator.shell.ui.Sheet
import com.allulator.shell.ui.SheetText
import com.allulator.shell.ui.SheetTitle
import com.allulator.ui.Space
import java.io.File

/** What was found in the picked file or folder. Usually one game: then this is only a last look before it is added. */
@Composable
fun FoundSheet(found: List<Found>, close: () -> Unit, add: (Found) -> Unit) {
    val playable = found.filter { it.problem == null }
    var chosen by remember(found) { mutableIntStateOf(0) }
    val sounds = LocalSounds.current
    Sheet("Add a game", close) {
        if (playable.size == 1) {
            SheetTitle(playable[0].title)
            SheetText(listOf(playable[0].note, File(playable[0].path).name).filter(String::isNotEmpty).distinct().joinToString("\n"))
        } else {
            SheetTitle("Which one is the game?")
            Column {
                playable.forEachIndexed { i, f ->
                    Row(
                        Modifier.fillMaxWidth().clip(Radius.cover).selectable(i == chosen, role = Role.RadioButton) { chosen = i; sounds.play(Cue.SELECT) }.padding(vertical = Space.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(i == chosen, null, Modifier.padding(horizontal = Space.m))
                        Column {
                            Text(f.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(listOf(f.note, File(f.path).name).filter(String::isNotEmpty).distinct().joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        found.filter { it.problem != null }.forEach { SheetText("${it.title}: ${it.problem}") }
        Row(Modifier.fillMaxWidth().padding(top = Space.s), Arrangement.spacedBy(Space.s, Alignment.End)) {
            TextButton(close) { Text("Cancel") }
            Button({ add(playable[chosen]) }) { Text("Add to library") }
        }
    }
}
