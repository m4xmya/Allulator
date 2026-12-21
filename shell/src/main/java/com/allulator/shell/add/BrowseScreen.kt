package com.allulator.shell.add

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.allulator.shell.settings.PageTitle
import com.allulator.shell.ui.Space
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The phone's files, with only folders and files that can be meant. A file is picked with one press. A folder opens; the button at the
 * bottom takes the folder that is open.
 *
 * @param endings the files to show, empty to pick a folder
 * @param folderButton the button that takes the open folder, or null when only a file will do
 */
@Composable
fun BrowseScreen(
    title: String, hint: String, places: List<Entry>, start: File?, endings: List<String>, folderButton: String?,
    close: () -> Unit, moved: (File?) -> Unit, pick: (File) -> Unit, reader: CoroutineDispatcher = Dispatchers.IO,
) {
    var at by rememberSaveable { mutableStateOf(start?.takeIf(File::isDirectory)?.path) }
    val dir = at?.let(::File)
    val entries by produceState<List<Entry>?>(null, at) {
        value = null
        value = if (dir == null) places else withContext(reader) { Files.list(dir, endings) }
    }
    fun go(to: File?) { at = to?.path; moved(to) }
    BackHandler { if (dir == null) close() else go(Files.above(dir, places)) }
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(scheme.background), horizontalAlignment = Alignment.CenterHorizontally) {
        PageTitle(title) { if (dir == null) close() else go(Files.above(dir, places)) }
        Text(
            dir?.let { shortPath(it, places) } ?: hint, Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(bottom = Space.s),
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.StartEllipsis,
        )
        val list = rememberLazyListState()
        LaunchedEffect(at) { list.scrollToItem(0) }
        LazyColumn(Modifier.widthIn(max = 720.dp).weight(1f).fillMaxWidth(), list, PaddingValues(horizontal = Space.m)) {
            val shown = entries
            if (shown != null && shown.isEmpty()) item {
                Text(
                    if (endings.isEmpty()) "No folders in here." else "No folders or matching files in here.",
                    Modifier.padding(Space.l), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant,
                )
            }
            items(shown.orEmpty(), key = { it.label + it.file.path }) { e -> Row(e) { if (e.folder) go(e.file) else pick(e.file) } }
        }
        if (folderButton != null && dir != null) {
            Button({ pick(dir) }, Modifier.navigationBarsPadding().padding(Space.l).widthIn(max = 480.dp).fillMaxWidth()) {
                Text(folderButton, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** "Phone storage/Games/Mine" for /storage/emulated/0/Games/Mine. */
internal fun shortPath(dir: File, places: List<Entry>): String {
    val place = places.filter { dir.path == it.file.path || dir.path.startsWith(it.file.path + File.separator) }.minByOrNull { it.file.path.length } ?: return dir.path
    return place.label + dir.path.removePrefix(place.file.path).replace(File.separatorChar, '/')
}

@Composable
private fun Row(e: Entry, click: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Row(
        Modifier.fillMaxWidth().border(2.dp, if (focused) scheme.primary else Color.Transparent, RoundedCornerShape(14.dp))
            .clickable(source, androidx.compose.material3.ripple(), role = Role.Button, onClick = click)
            .heightIn(min = 56.dp).padding(horizontal = Space.m, vertical = Space.s),
        Arrangement.spacedBy(Space.l), Alignment.CenterVertically,
    ) {
        val game = !e.folder && GAME_FILES.any { e.file.name.endsWith(it, ignoreCase = true) }
        Icon(
            when { e.folder -> Icons.Rounded.Folder; game -> Icons.Rounded.SportsEsports; else -> Icons.AutoMirrored.Rounded.InsertDriveFile }, null,
            tint = if (game) scheme.primary else scheme.onSurfaceVariant,
        )
        Text(e.label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
    }
}
