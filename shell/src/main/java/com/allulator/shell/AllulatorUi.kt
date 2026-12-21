package com.allulator.shell

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.allulator.core.ActivityAction
import com.allulator.core.GameEngine
import com.allulator.core.Setting
import com.allulator.shell.add.BrowseScreen
import com.allulator.shell.add.Files
import com.allulator.shell.add.FoundSheet
import com.allulator.shell.add.GAME_FILES
import com.allulator.shell.game.GameSheet
import com.allulator.shell.game.RemoveSheet
import com.allulator.shell.home.HomeActions
import com.allulator.shell.home.HomeScreen
import com.allulator.shell.settings.PageTitle
import com.allulator.shell.settings.ReadingScreen
import com.allulator.shell.settings.SettingsActions
import com.allulator.shell.settings.SettingsPage
import com.allulator.shell.settings.SettingsScreen
import com.allulator.shell.settings.openSettings
import com.allulator.shell.start.AgreementPoints
import com.allulator.shell.start.AgreementScreen
import com.allulator.shell.start.SetupScreen
import com.allulator.shell.start.SetupState
import com.allulator.shell.ui.AllulatorTheme
import com.allulator.shell.ui.AskSheet
import com.allulator.shell.ui.Motion
import com.allulator.shell.ui.NoteSheet
import com.allulator.shell.ui.ProgressSheet
import com.allulator.shell.ui.Radius
import com.allulator.shell.ui.Sheet
import com.allulator.shell.ui.SheetText
import com.allulator.shell.ui.SheetTitle
import com.allulator.shell.ui.Space
import java.io.File
import kotlinx.coroutines.delay

/** The whole app: the agreement, the setup, then Home with its screens and sheets above it. Its English reads left to right on every phone. */
@Composable
fun AllulatorUi(model: Model, refuse: () -> Unit) = AllulatorTheme(model.prefs.theme) { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        when {
            !model.agreed -> AgreementScreen(model::agree, refuse)
            model.setup != SetupState.Done -> SetupScreen(model.setup, { model.act(ALL_FILES) }, model::prepare, model::ready)
            else -> Main(model)
        }
    }
} }

/** The system page with Allulator's "All files access" switch. */
private val ALL_FILES = ActivityAction { a ->
    val mine = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${a.packageName}"))
    if (mine.resolveActivity(a.packageManager) != null) a.startActivity(mine)
    else a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))   // some phones only have the list of apps
}

@Composable
private fun Main(model: Model) {
    val app = LocalContext.current.applicationContext as Application
    val covered = model.over != null || model.work != null
    LaunchedEffect(model.anyBusy) { while (model.anyBusy) { delay(3000); model.refresh() } }

    // What a sheet covers cannot be reached: not with a controller, not with a screen reader.
    Box(Modifier.fillMaxSize().then(if (covered) Modifier.focusProperties { onEnter = { cancelFocusChange() } }.clearAndSetSemantics { } else Modifier)) {
        HomeScreen(
            model.games, model.prefs.homeView, model.prefs.lastFocused,
            HomeActions(
                play = model::play, more = { model.over = Over.OfGame(it.ref.uid) }, add = model::addGame, settings = { model.openSettings(app) },
                focused = { model.prefs.lastFocused = it.ref.uid },
            ),
        )
        AnimatedContent(
            model.screens.lastOrNull(), contentKey = { it?.hashCode() },
            transitionSpec = { (slideInHorizontally(Motion.fade()) { it / 8 } + fadeIn(Motion.fade())) togetherWith (slideOutHorizontally(Motion.fade()) { it / 8 } + fadeOut(Motion.fade())) },
            label = "screen",
        ) { screen ->
            if (screen != null) {
                BackHandler { model.back() }
                Above(model, app, screen)
            }
        }
    }
    MessageLine(model)   // under the sheets: it must not hide their buttons
    model.over?.let { OverSheet(model, it) }
    model.work?.let { ProgressSheet(it.title, it.text, it.percent, it.stopping, it::cancel) }
}

@Composable
private fun Above(model: Model, app: Application, screen: Screen) {
    when (screen) {
        is Screen.Page -> SettingsScreen(screen.page, remember(screen) { PageActions(model, screen.page) })
        is Screen.Browse -> {
            val places = remember(screen) { Files.places(app) }
            val pick = screen.pick
            BrowseScreen(
                title = pick?.title ?: "Add a game",
                hint = if (pick == null) "Pick a game file, or open the folder the game is in and add that." else "",
                places = places,
                start = model.prefs.lastFolder.takeIf { it.isNotEmpty() }?.let(::File),
                endings = pick?.extensions ?: GAME_FILES,
                folderButton = if (pick == null) "Add this folder" else if (pick.folder) "Use this folder" else null,
                close = { model.back() }, moved = { model.prefs.lastFolder = it?.path.orEmpty() }, pick = screen.then,
            )
        }
        is Screen.Reading -> ReadingScreen(screen.title, screen.text) { model.back() }
        Screen.Agreement -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            PageTitle(stringResource(R.string.agreement_own_title)) { model.back() }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Space.xl, vertical = Space.l), Arrangement.spacedBy(Space.l)) { AgreementPoints() }
        }
    }
}

private class PageActions(private val model: Model, private val page: SettingsPage) : SettingsActions {
    override fun back() { model.back() }
    override fun change(engine: GameEngine?, set: () -> Unit) = model.change(page, engine, set)
    override fun choose(engine: GameEngine?, setting: Setting.Choice) {
        model.over = Over.Options(setting) { value -> model.change(page, engine) { setting.set.set(value) } }
    }
    override fun type(engine: GameEngine?, setting: Setting.Text) {
        model.over = Over.Type(setting.title, setting.value, setting.multiline) { value -> model.change(page, engine) { setting.set.set(value) } }
    }
    override fun act(action: ActivityAction) = model.act(action)
    override fun task(engine: GameEngine?, task: Setting.Task) = model.task(engine, task, page)
    override fun open(engine: GameEngine?, page: Setting.Page) =
        model.open(SettingsPage(page.title, listOf(engine to { page.sections.read(model.context) })))
}

@Composable
private fun OverSheet(model: Model, over: Over) {
    val close = { if (model.over === over) model.over = null }
    when (over) {
        is Over.OfGame -> {
            val game = model.game(over.uid)
            if (game == null) { LaunchedEffect(over) { close() }; return }
            val reader = LocalContext.current.contentResolver
            val picker = rememberLauncherForActivityResult(GetContent()) { uri ->
                if (uri != null) model.setOwnArt(over.uid) { reader.openInputStream(uri)?.use { it.readBytes() } }
                close()
            }
            GameSheet(
                game, remember(game) { model.hasOwnArt(over.uid) }, close, play = { model.play(game) }, settings = { model.openGameSettings(game) },
                pickArt = { picker.launch("image/*") }, clearArt = { model.clearOwnArt(over.uid); close() }, remove = { model.askRemove(game) },
            )
        }
        is Over.ConfirmRemove -> RemoveSheet(over.game, over.files, close) { model.remove(over.game, it) }
        is Over.Ask -> AskSheet(over.title, over.text, over.yes, over.danger, close = close, agree = over.then)
        is Over.Note -> {
            val then = over.then
            if (over.action != null && then != null) AskSheet(over.title, over.text, over.action, no = "Not now", close = close, agree = then)
            else NoteSheet(over.title, over.text, close)
        }
        is Over.Choose -> Sheet(over.title, close) {
            SheetTitle(over.title)
            over.options.forEach { o -> Button({ close(); model.act(o.run) }, Modifier.fillMaxWidth()) { Text(o.label) } }
        }
        is Over.Pick -> FoundSheet(over.found, close, model::add)
        is Over.Type -> TypeSheet(over, close)
        is Over.Options -> Sheet(over.setting.title, close) {
            SheetTitle(over.setting.title)
            if (over.setting.note.isNotEmpty()) SheetText(over.setting.note)
            Column {
                over.setting.options.forEach { o ->
                    Row(
                        Modifier.fillMaxWidth().clip(Radius.cover).selectable(o.value == over.setting.value, role = Role.RadioButton) { close(); if (o.value != over.setting.value) over.then(o.value) }
                            .heightIn(min = 48.dp).padding(vertical = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(o.value == over.setting.value, null, Modifier.padding(horizontal = Space.m))
                        Column {
                            Text(o.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            if (o.note.isNotEmpty()) Text(o.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TypeSheet(over: Over.Type, close: () -> Unit) {
    var text by rememberSaveable(over) { mutableStateOf(over.value) }
    Sheet(over.title, close) {
        SheetTitle(over.title)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = !over.multiline, minLines = if (over.multiline) 4 else 1)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s, Alignment.End)) {
            TextButton(close) { Text("Cancel") }
            Button({ close(); over.then(text) }) { Text("Save") }
        }
    }
}

@Composable
private fun MessageLine(model: Model) {
    val message = model.message
    var last by remember { mutableStateOf("") }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        last = message
        delay(4500)
        if (model.message == message) model.message = null
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.l).padding(bottom = 72.dp), Alignment.BottomCenter) {
        AnimatedVisibility(message != null, enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Surface(shape = Radius.cover, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
                Text(
                    message ?: last, Modifier.widthIn(max = 520.dp).padding(horizontal = Space.l, vertical = Space.m).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}
