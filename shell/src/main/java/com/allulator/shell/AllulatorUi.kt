package com.allulator.shell

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.InputDevice
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.GetContent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.allulator.core.ActivityAction
import com.allulator.core.GameEngine
import com.allulator.core.Setting
import com.allulator.shell.add.ANY_FILE
import com.allulator.shell.add.BrowseScreen
import com.allulator.shell.add.Files
import com.allulator.shell.add.FoundSheet
import com.allulator.shell.add.GAME_FILES
import com.allulator.shell.game.ArtScreen
import com.allulator.shell.game.GameSheet
import com.allulator.shell.game.GameStarts
import com.allulator.shell.game.RemoveSheet
import com.allulator.shell.home.HomeActions
import com.allulator.shell.home.HomeFocus
import com.allulator.shell.home.HomeScreen
import com.allulator.shell.settings.PadTestScreen
import com.allulator.shell.settings.PageTitle
import com.allulator.shell.settings.ReadingScreen
import com.allulator.shell.settings.SOUNDS
import com.allulator.shell.settings.TURNS
import com.allulator.shell.settings.SettingsActions
import com.allulator.shell.settings.SettingsPage
import com.allulator.shell.settings.SettingsScreen
import com.allulator.shell.settings.openArt
import com.allulator.shell.settings.openButtons
import com.allulator.shell.settings.openSettings
import com.allulator.shell.start.AgreementPoints
import com.allulator.shell.start.AgreementScreen
import com.allulator.shell.start.ControllerEngaged
import com.allulator.shell.start.EngageStage
import com.allulator.shell.start.Engaged
import com.allulator.shell.start.LOOK
import com.allulator.shell.start.LOOK_TOP
import com.allulator.shell.start.Opening
import com.allulator.shell.start.OpeningTime
import com.allulator.shell.start.SetupScreen
import com.allulator.shell.start.SetupState
import com.allulator.shell.start.engagedWith
import com.allulator.shell.start.pressEnds
import com.allulator.ui.Accent
import com.allulator.ui.AccentPicker
import com.allulator.ui.Colours
import com.allulator.ui.ThemeChoice
import com.allulator.ui.AllulatorTheme
import com.allulator.ui.Cue
import com.allulator.ui.LocalSounds
import com.allulator.shell.ui.AskSheet
import com.allulator.ui.Motion
import com.allulator.shell.ui.NoteSheet
import com.allulator.shell.ui.ProgressSheet
import com.allulator.ui.Radius
import com.allulator.shell.ui.Sheet
import com.allulator.shell.ui.SheetText
import com.allulator.shell.ui.SheetTitle
import com.allulator.ui.OptionRow
import com.allulator.ui.RowActions
import com.allulator.ui.Space
import com.allulator.shell.ui.layer
import com.allulator.shell.ui.readable
import com.allulator.shell.ui.stepsHeard
import java.io.File
import kotlinx.coroutines.delay

/** The whole app: the opening, the agreement, the setup, then Home with its screens and sheets above it. Its English reads left to right on every phone. */
@Composable
fun AllulatorUi(model: Model, refuse: () -> Unit) = AllulatorTheme(model.prefs.theme, model.prefs.accent) { CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, LocalSounds provides model.sounds) {
    val engaged = model.engaged
    val stage = remember(engaged) { EngageStage(if (model.screens.isEmpty() && model.over == null && model.prefs.homeView == HomeView.GRID) LOOK_TOP else LOOK) }
    val front = !model.opening && (engaged == null || stage.home)
    val ground = MaterialTheme.colorScheme.background
    Box(Modifier.fillMaxSize().then(if (engaged == null) Modifier else Modifier.pressEnds(stage, model::disengage)).stepsHeard(model.sounds, on = front).background(ground)) {
        // The library is read while the app opens. What shows it is drawn when the logo stands still, so that it comes up smoothly
        var drawn by remember { mutableStateOf(!model.opening) }
        if (!model.opening) drawn = true
        Box(Modifier.fillMaxSize().then(if (engaged == null) Modifier else Modifier.engagedWith(stage, ground))) {
            if (drawn) when {
                !model.agreed -> AgreementScreen(model::agree, refuse, front)
                model.setup != SetupState.Done -> SetupScreen(model.setup, { model.act(ALL_FILES) }, model::prepare, model::ready, front)
                else -> Main(model, front)
            }
        }
        AnimatedVisibility(model.opening, enter = EnterTransition.None, exit = fadeOut(tween(OpeningTime.FADE)), label = "opening") {
            Opening(model.prefs.accent, settled = { drawn = true }, done = model::opened)
        }
        var last by remember { mutableStateOf<Pair<Engaged, EngageStage>?>(null) }
        if (engaged != null) last = engaged to stage
        AnimatedVisibility(engaged != null, enter = EnterTransition.None, exit = fadeOut(tween(120)), label = "controller engaged") {
            last?.let { (who, its) -> key(who) { ControllerEngaged(who, its, model.prefs.accent, playing = who === engaged) { model.disengage(who) } } }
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
private fun Main(model: Model, opened: Boolean) {
    val app = LocalContext.current.applicationContext as Application
    val covered = model.over != null || model.work != null
    LaunchedEffect(model.anyBusy) { while (model.anyBusy) { delay(3000); model.refresh() } }

    val home = remember { HomeFocus() }
    val front = opened && !covered && model.screens.isEmpty()
    Box(Modifier.fillMaxSize().layer(front, home.games)) {
        HomeScreen(
            model.games, model.prefs.homeView, model.prefs.lastFocused,
            HomeActions(
                play = model::play, more = { model.show(Over.OfGame(it.ref.uid), Cue.SHEET) }, add = model::addGame, settings = { model.openSettings(app) },
                focused = { model.prefs.lastFocused = it.ref.uid },
                extra = { key ->
                    fun colour(by: Int) = model.choose(Accent.entries[(model.prefs.accent.ordinal + by).mod(Accent.entries.size)])
                    when (key) {
                        Key.ButtonL1 -> colour(-1)
                        Key.ButtonR1 -> colour(1)
                        Key.ButtonX -> model.nextSounds()
                        Key.ButtonStart -> model.openAgain()
                    }
                    true
                },
            ),
            home = home, front = front, byPlatform = model.prefs.byPlatform,
        )
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            model.screens.lastOrNull(), contentKey = { it?.hashCode() },
            transitionSpec = { (slideInHorizontally(Motion.fade()) { it / 8 } + fadeIn(Motion.fade())) togetherWith (slideOutHorizontally(Motion.fade()) { it / 8 } + fadeOut(Motion.fade())) },
            label = "screen",
        ) { screen ->
            if (screen != null) {
                BackHandler { model.back() }
                Box(Modifier.fillMaxSize().layer(front = opened && !covered && screen === model.screens.lastOrNull())) { Above(model, app, screen) }
            }
        }
    }
    MessageLine(model)   // under the sheets: it must not hide their buttons
    model.over?.let { OverSheet(model, it) }
    model.work?.let { ProgressSheet(it.title, it.text, it.percent, it.stopping, it::cancel) }
    var last by remember { mutableStateOf(model.leavingFor) }
    model.leavingFor?.let { last = it }
    AnimatedVisibility(model.leavingFor != null, enter = fadeIn(tween(300)), exit = fadeOut(tween(300)), label = "game starts") {
        last?.let { GameStarts(it, model::left) }
    }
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
                hint = if (pick == null) "Pick a game file, or open its folder and add that." else "",
                places = places,
                start = model.prefs.lastFolder.takeIf { it.isNotEmpty() }?.let(::File),
                endings = if (pick == null) GAME_FILES else if (!pick.folder && pick.extensions.isEmpty()) ANY_FILE else pick.extensions,
                folderButton = if (pick == null) "Add this folder" else if (pick.folder) "Use this folder" else null,
                close = { model.back() }, moved = { model.prefs.lastFolder = it?.path.orEmpty() }, pick = screen.then,
                findAll = if (pick == null) model::findGames else null,
            )
        }
        is Screen.Reading -> ReadingScreen(screen.title, screen.text) { model.back() }
        is Screen.Art -> ArtScreen(
            screen.search, model.prefs.steamGridDbKey.isNotEmpty(), { model.back() }, { model.findArt(screen.search) }, { model.openArt() },
        ) { model.takeArt(screen.search, it) }
        is Screen.Pad -> PadTestScreen(screen.test, { model.back() }, { model.openButtons(app) }) { model.message = it }
        Screen.Agreement -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            PageTitle(stringResource(R.string.agreement_own_title)) { model.back() }
            val scroll = rememberScrollState()
            Column(Modifier.readable(scroll).verticalScroll(scroll).padding(horizontal = Space.xl, vertical = Space.l), Arrangement.spacedBy(Space.l)) { AgreementPoints() }
        }
    }
}

private class PageActions(private val model: Model, private val page: SettingsPage) : SettingsActions {
    override fun back() { model.back() }
    override fun of(engine: GameEngine?) = object : RowActions {
        override fun change(set: () -> Unit) = model.change(page, engine, set)
        override val colours get() = if (engine != null) null else Colours(model.prefs.accent) { accent, step ->
            if (step == 0) model.choose(accent) else model.choose(accent, Cue.MOVE, step.toFloat())
        }
        override fun turn(setting: Setting.Choice, by: Int): Boolean {
            // only how Allulator looks and sounds: a game's own settings are not changed in passing
            if (engine != null || setting.key !in TURNS) return false
            val options = setting.options
            val next = options[(options.indexOfFirst { it.value == setting.value } + by).mod(options.size)].value
            model.change(page, null) { setting.set.set(next) }
            if (setting.key != SOUNDS) model.sounds.play(when (next) { ThemeChoice.LIGHT.name -> Cue.ON; ThemeChoice.DARK.name -> Cue.OFF; else -> Cue.SELECT })
            return true
        }
        override fun choose(setting: Setting.Choice) {
            model.show(Over.Options(setting) { value -> model.change(page, engine) { setting.set.set(value) } })
        }
        override fun type(setting: Setting.Text) {
            model.show(Over.Type(setting.title, setting.value, setting.multiline, setting.note) { value -> model.change(page, engine) { setting.set.set(value) } })
        }
        override fun act(action: ActivityAction) {
            // the app's own rows open something of the app's, which is heard already
            if (model.act(action) && engine != null) model.sounds.play(Cue.SELECT)
        }
        override fun task(task: Setting.Task) = model.task(engine, task, this@PageActions.page)
        override fun open(page: Setting.Page) =
            model.open(SettingsPage(page.title, listOf(engine to { page.sections.read(model.context) })))
    }
}

@Composable
private fun OverSheet(model: Model, over: Over) {
    val close = { if (model.over === over) model.over = null }   // with a result, which has a sound of its own
    val leave = { model.dismiss(over) }
    val chosen = { close(); model.sounds.play(Cue.SELECT) }
    when (over) {
        is Over.OfGame -> {
            val game = model.game(over.uid)
            if (game == null) { LaunchedEffect(over) { close() }; return }
            val reader = LocalContext.current.contentResolver
            val picker = rememberLauncherForActivityResult(GetContent()) { uri ->
                if (uri != null) model.setOwnArt(over.uid) { reader.openInputStream(uri)?.use { it.readBytes() } }
                close()
            }
            DisposableEffect(over) { onDispose { model.forgetPreparing() } }
            LaunchedEffect(game) { model.readPreparing(game) }
            GameSheet(
                game, remember(game) { model.hasOwnArt(over.uid) }, leave, play = { model.play(game) }, settings = { model.openGameSettings(game) },
                findArt = { model.openArtSearch(game) }, pickArt = { picker.launch("image/*"); model.sounds.play(Cue.SELECT) }, clearArt = { model.clearOwnArt(over.uid); chosen() }, remove = { model.askRemove(game) },
                rename = { model.rename(game) }, pin = { close(); model.pin(game) },
                prepares = model.prepares(game), preparing = model.preparing, prepare = { model.prepare(game, it) },
                importSave = if (model.keepsFolders(game)) ({ folder -> close(); model.importSave(game, folder) }) else null,
                moveIn = if (remember(game) { model.canMoveIn(game) }) ({ model.moveIn(game) }) else null,
                speed = if (model.hasSpeed(game)) ({ model.speed(game) }) else null,
            )
        }
        is Over.ConfirmRemove -> RemoveSheet(over.game, over.files, leave) { chosen(); model.remove(over.game, it) }
        is Over.Ask -> AskSheet(over.title, over.text, over.yes, over.danger, close = leave, agree = { close(); over.then() })
        is Over.Note -> {
            val then = over.then
            if (over.action != null && then != null) AskSheet(over.title, over.text, over.action, no = "Not now", close = leave, agree = { close(); then() })
            else NoteSheet(over.title, over.text, leave)
        }
        is Over.Choose -> Sheet(over.title, leave) {
            SheetTitle(over.title)
            over.options.forEachIndexed { i, o ->
                val go = { close(); model.launch(over.game, o.run) }
                if (i == 0) Button(go, Modifier.fillMaxWidth()) { Text(o.label) } else FilledTonalButton(go, Modifier.fillMaxWidth()) { Text(o.label) }
            }
        }
        is Over.Pick -> FoundSheet(over.found, over.whole, leave, model::add)
        is Over.Type -> TypeSheet(over, leave) { chosen(); over.then(it) }
        Over.Colours -> ColoursSheet(model, leave)
        is Over.Options -> Sheet(over.setting.title, leave) {
            SheetTitle(over.setting.title)
            if (over.setting.note.isNotEmpty()) SheetText(over.setting.note)
            Column {
                over.setting.options.forEach { o -> OptionRow(o, o.value == over.setting.value) { if (over.setting.key == SOUNDS) close() else chosen(); if (o.value != over.setting.value) over.then(o.value) } }
            }
        }
    }
}

@Composable
private fun ColoursSheet(model: Model, close: () -> Unit) = Sheet("Icon and colour", close) {
    SheetTitle("Icon and colour")
    AccentPicker(model.prefs.accent, { model.choose(it) })   // it stays open: the app changes behind it
    SheetText("The icon on the home screen changes when you leave Allulator.")
}

@Composable
private fun TypeSheet(over: Over.Type, close: () -> Unit, save: (String) -> Unit) {
    var text by rememberSaveable(over) { mutableStateOf(over.value) }
    Sheet(over.title, close) {
        SheetTitle(over.title)
        if (over.note.isNotEmpty()) SheetText(over.note)
        val focus = LocalFocusManager.current
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().onPreviewKeyEvent { e ->
            // the field keeps up and down for itself: a controller would never get out of it
            if (e.key != Key.DirectionDown || over.multiline && e.nativeKeyEvent.source and InputDevice.SOURCE_KEYBOARD == InputDevice.SOURCE_KEYBOARD) return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyDown) focus.moveFocus(FocusDirection.Down)
            true
        }, singleLine = !over.multiline, minLines = if (over.multiline) 4 else 1)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(Space.s, Alignment.End)) {
            TextButton(close) { Text("Cancel") }
            Button({ save(text) }) { Text("Save") }
        }
    }
}

/** A line that is read at a glance goes sooner. */
private const val SHORT = 40

@Composable
private fun MessageLine(model: Model) {
    val message = model.message
    var last by remember { mutableStateOf("") }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        last = message
        delay(if (message.length <= SHORT) 2600 else 4500)
        if (model.message == message) model.message = null
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(Space.l), Alignment.BottomCenter) {
        val above = if (maxWidth <= 460.dp) 72.dp else 2.dp   // the gear and the plus are beside it on a wide screen
        AnimatedVisibility(message != null, Modifier.padding(bottom = above), enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Surface(shape = Radius.cover, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
                Text(
                    message ?: last, Modifier.widthIn(max = 520.dp).padding(horizontal = Space.l, vertical = Space.m).semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}
