package com.allulator.shell.game

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.ImageSearch
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.allulator.core.Preparing
import com.allulator.core.Setting
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.shell.home.moreKey
import com.allulator.shell.ui.HomeGame
import com.allulator.ui.Radius
import com.allulator.shell.ui.Sheet
import com.allulator.shell.ui.SheetText
import com.allulator.shell.ui.SheetTitle
import com.allulator.shell.ui.SmallCover
import com.allulator.ui.Space
import com.allulator.ui.Ringed
import com.allulator.ui.focusRing
import com.allulator.shell.ui.statusLabel

/** P28: one game: play it, set it up, change its picture, take it away. */
@Composable
fun GameSheet(
    game: HomeGame, ownArt: Boolean, close: () -> Unit, play: () -> Unit, settings: () -> Unit, findArt: () -> Unit, pickArt: () -> Unit, clearArt: () -> Unit, remove: () -> Unit,
    rename: () -> Unit, pin: () -> Unit, prepares: Boolean = false, preparing: Preparing? = null, prepare: (Setting.Task) -> Unit = {},
    importSave: ((folder: Boolean) -> Unit)? = null, moveIn: (() -> Unit)? = null, speed: (() -> Unit)? = null,
) {
    Sheet(game.ref.title, close, Modifier.moreKey(close)) {   // Y opened it, and Y closes it
        Row(horizontalArrangement = Arrangement.spacedBy(Space.l), verticalAlignment = Alignment.CenterVertically) {
            SmallCover(game)
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                SheetTitle(game.ref.title)
                val status = game.ref.detail.ifEmpty { game.ref.statusLabel().orEmpty() }
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                SheetText(game.ref.engine.title)
                if (game.ref.source.isNotEmpty()) SheetText(game.ref.source)
            }
        }
        val source = remember { MutableInteractionSource() }
        val focused by source.collectIsFocusedAsState()
        Ringed {
            Button(play, Modifier.fillMaxWidth().padding(vertical = 2.dp).heightIn(min = 52.dp).focusRing(if (focused) 1f else 0f, gap = MaterialTheme.colorScheme.surfaceContainer), interactionSource = source) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.padding(end = Space.s))
                Text("Play")
            }
        }
        if (prepares) Prepare(preparing, prepare)
        if (importSave != null) Halves("Import save", { importSave(false) }, "Find save in folder", { importSave(true) })
        Column {
            Line(Icons.Rounded.Tune, "Game settings", settings)
            if (speed != null) Line(Icons.Rounded.Speed, "Speed or stability", speed)
            if (moveIn != null) Line(Icons.AutoMirrored.Rounded.DriveFileMove, "Move to its own folder", moveIn)
            Line(Icons.Rounded.Edit, "Rename", rename)
            Line(Icons.Rounded.ImageSearch, "Find a cover", findArt)
            Line(Icons.Rounded.Image, "Choose a picture as cover", pickArt)
            if (ownArt) Line(Icons.Rounded.Undo, "Go back to the original cover", clearArt)
            Line(Icons.Rounded.AddToHomeScreen, "Put on the home screen", pin)
            Line(Icons.Rounded.Delete, "Remove from library", remove, danger = true)
        }
    }
}

/** Prepare the game, or take what was prepared before out of a folder. Its place is there before the engine has answered. */
@Composable
private fun Prepare(now: Preparing?, run: (Setting.Task) -> Unit) {
    val make = now?.make
    val alone = now != null && make == null   // this phone cannot prepare it
    Halves(if (alone) null else make?.title ?: "Prepare", make?.let { { run(it) } }, now?.find?.title ?: "Find in a folder", now?.let { { run(it.find) } })
}

/** One button in two halves. Without a click a half cannot be used yet. */
@Composable
private fun Halves(first: String?, onFirst: (() -> Unit)?, second: String, onSecond: (() -> Unit)?) = Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(3.dp)) {
    if (first != null) Half(first, RoundedCornerShape(ROUND, INNER, INNER, ROUND), onFirst)
    Half(second, if (first == null) RoundedCornerShape(ROUND) else RoundedCornerShape(INNER, ROUND, ROUND, INNER), onSecond)
}

private val ROUND = 26.dp
private val INNER = 6.dp

@Composable
private fun RowScope.Half(text: String, shape: Shape, click: (() -> Unit)?) = Ringed {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    FilledTonalButton(
        click ?: {}, Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp), enabled = click != null, shape = shape, interactionSource = source,
        border = if (focused) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary) else null, contentPadding = PaddingValues(horizontal = Space.m, vertical = Space.s),
    ) { Text(text, textAlign = TextAlign.Center) }
}

@Composable
private fun Line(icon: ImageVector, text: String, click: () -> Unit, danger: Boolean = false) = Ringed {
    val color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().border(2.5.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape).clip(shape)
            .clickable(source, ripple(), role = Role.Button, onClick = click).heightIn(min = 52.dp).padding(horizontal = Space.m),
        Arrangement.spacedBy(Space.l), Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color)
        Text(text, style = MaterialTheme.typography.titleMedium, color = color)
    }
}

/** @param files what else can be deleted, or null when only the entry goes */
@Composable
fun RemoveSheet(game: HomeGame, files: String?, close: () -> Unit, remove: (Boolean) -> Unit) {
    var also by remember { mutableStateOf(false) }
    val sounds = LocalSounds.current
    Sheet("Remove ${game.ref.title}", close) {
        SheetTitle("Remove ${game.ref.title} from the library?")
        SheetText(if (files == null) "Its files stay on your phone." else "Its files stay on your phone, unless you also delete them.")
        if (files != null) {
            Row(
                Modifier.fillMaxWidth().clip(Radius.cover).toggleable(also, role = Role.Checkbox) { also = it; sounds.play(if (it) Cue.ON else Cue.OFF) }.padding(vertical = Space.s),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(also, null, Modifier.padding(horizontal = Space.m))
                Column {
                    Text("Also delete its files. This cannot be undone.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(files, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s, Alignment.End)) {
            TextButton(close) { Text("Cancel") }
            Button({ remove(also) }, colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)) { Text(if (also) "Remove and delete" else "Remove") }
        }
    }
}
