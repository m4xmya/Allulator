package com.allulator.shell.add

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

private fun about(f: Found) = listOf(f.note, File(f.path).name).filter(String::isNotEmpty).distinct().joinToString("\n")

/**
 * What was found in the picked file or folder. Usually one game: then this is only a last look before it is added. A folder of games adds all that are ticked.
 *
 * @param whole the whole phone was looked through: nothing is ticked, for the person has not pointed at any of them
 */
@Composable
fun FoundSheet(found: List<Found>, whole: Boolean, close: () -> Unit, add: (List<Found>) -> Unit) {
    val playable = found.filter { it.problem == null }
    var chosen by remember(found) { mutableStateOf(if (whole && playable.size > 1) emptySet<Int>() else setOf(0)) }
    val sounds = LocalSounds.current
    Sheet("Add a game", close) {
        if (playable.size == 1) {
            SheetTitle(playable[0].title)
            SheetText(about(playable[0]))
        } else {
            SheetTitle("Which ones do you want to add?")
            Column {
                playable.forEachIndexed { i, f ->
                    Row(
                        Modifier.fillMaxWidth().clip(Radius.cover).toggleable(i in chosen, role = Role.Checkbox) { on -> chosen = if (on) chosen + i else chosen - i; sounds.play(Cue.SELECT) }.padding(vertical = Space.s),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(i in chosen, null, Modifier.padding(horizontal = Space.m))
                        Column {
                            Text(f.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                            Text(about(f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        found.filter { it.problem != null }.forEach { SheetText("${it.title}: ${it.problem}") }
        Row(Modifier.fillMaxWidth().padding(top = Space.s), Arrangement.spacedBy(Space.s, Alignment.End)) {
            if (playable.size > 1) {
                val all = chosen.size == playable.size
                TextButton({ chosen = if (all) emptySet() else playable.indices.toSet() }) { Text(if (all) "Select none" else "Select all") }
                Spacer(Modifier.weight(1f))
            }
            TextButton(close) { Text("Cancel") }
            Button({ add(playable.filterIndexed { i, _ -> i in chosen }) }, enabled = chosen.isNotEmpty()) { Text("Add to library") }
        }
    }
}
