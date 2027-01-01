package com.allulator.shell

import android.app.Activity
import android.app.Application
import android.app.GameManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Environment
import android.util.Log
import android.view.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.allulator.core.ActivityAction
import com.allulator.core.AddResult
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.EngineId
import com.allulator.core.GameEngine
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.LibraryIndex
import com.allulator.core.PhoneSearch
import com.allulator.core.Preparing
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.shell.art.ArtKind
import com.allulator.shell.art.ArtSearch
import com.allulator.shell.art.ArtStore
import com.allulator.shell.add.placesOfGames
import com.allulator.shell.art.FoundCover
import com.allulator.shell.art.Http
import com.allulator.shell.art.HttpError
import com.allulator.shell.art.SteamGridDb
import com.allulator.shell.art.WebHttp
import com.allulator.shell.settings.PadTest
import com.allulator.shell.settings.SettingsPage
import com.allulator.shell.start.AGREEMENT_VERSION
import androidx.compose.ui.graphics.asImageBitmap
import com.allulator.shell.start.Engaged
import com.allulator.shell.start.SetupState
import com.allulator.shell.ui.HomeGame
import com.allulator.shell.update.Release
import com.allulator.shell.update.Updates
import com.allulator.ui.Accent
import com.allulator.ui.Cue
import com.allulator.ui.SoundSet
import com.allulator.ui.Sounds
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.FutureTask

/** The threads: one worker for each engine (their code is not made for two callers), one for the app, and the main thread. */
class Workers(val main: Executor, private val make: (String) -> Executor) {
    private val all = ConcurrentHashMap<String, Executor>()
    fun of(engine: GameEngine?): Executor = named(engine?.id?.key ?: "app")
    fun named(name: String): Executor = all.getOrPut(name) { make(name) }
}

/** Long work the person waits for. */
class Work(val title: String) : Progress {
    var text by mutableStateOf("")
        private set
    var percent by mutableIntStateOf(-1)
        private set
    var stopping by mutableStateOf(false)
        private set

    override fun step(text: String, percent: Int) { this.text = text; this.percent = percent.coerceIn(-1, 100) }
    override fun cancelled(): Boolean = stopping
    fun cancel() { stopping = true }
}

/** What covers the screen now. */
sealed interface Over {
    class OfGame(val uid: String) : Over
    class ConfirmRemove(val game: HomeGame, val files: String?) : Over
    class Ask(val title: String, val text: String, val yes: String, val danger: Boolean, val then: () -> Unit) : Over
    class Note(val title: String, val text: String, val action: String? = null, val then: (() -> Unit)? = null) : Over
    class Choose(val title: String, val options: List<Launch.Pick>, val game: HomeGame) : Over
    /** What was found in a picked file or folder. */
    /** @param whole found by looking through the whole phone */
    class Pick(val found: List<Found>, val whole: Boolean = false) : Over
    class Type(val title: String, val value: String, val multiline: Boolean, val note: String = "", val then: (String) -> Unit) : Over
    class Options(val setting: Setting.Choice, val then: (String) -> Unit) : Over
    /** The icon and its colour. */
    data object Colours : Over
}

/** The screens above Home, in the order they were opened. */
sealed interface Screen {
    class Page(val page: SettingsPage) : Screen
    /** The phone's files. [pick] null: add a game. */
    class Browse(val pick: FilePick?, val then: (File) -> Unit) : Screen
    class Reading(val title: String, val text: String) : Screen
    data object Agreement : Screen
    class Pad(val test: PadTest) : Screen
    class Art(val search: ArtSearch) : Screen
}

internal const val PERFORMANCE_OFF = "Performance mode is off"
internal const val PERFORMANCE_HOW = "Your phone may hold the processor back while you play. Turn performance mode on for Allulator in the phone's game panel, which opens over a running game."

class LegalText(val title: String, val about: String, val asset: String)

/** What only the app module knows. */
class About(val version: String, val source: String, val licences: List<LegalText>)

/**
 * Everything Allulator's screens show and do. The engines are only called from here, each on its own worker. State changes happen on the
 * main thread.
 */
class Model(
    private val app: Application,
    val engines: List<GameEngine>,
    val about: About,
    private val workers: Workers,
    private val http: Http = WebHttp,
    private val updates: Updates = Updates(app, about.source, http),
    val sounds: Sounds = Sounds.None,
    private val gameMode: () -> Int = { runCatching { app.getSystemService(GameManager::class.java)?.gameMode }.getOrNull() ?: GameManager.GAME_MODE_UNSUPPORTED },
    private val hasAccess: () -> Boolean = Environment::isExternalStorageManager,
) {
    val context: Application get() = app
    val prefs = AppPrefs(app)
    private val art = ArtStore(File(app.filesDir, "art"))
    private val index = LibraryIndex(File(app.filesDir, "library"))

    /** The activity in front, for work that needs one. */
    var activity: Activity? = null

    var setup by mutableStateOf<SetupState>(SetupState.Checking)
        private set
    /** null until there is a list to draw */
    var games by mutableStateOf<List<HomeGame>?>(null)
        private set
    val screens = mutableStateListOf<Screen>()
    var over by mutableStateOf<Over?>(null)
    var work by mutableStateOf<Work?>(null)
        private set
    /** A line shown for a moment. */
    var message by mutableStateOf<String?>(null)

    val agreed: Boolean get() = prefs.agreement >= AGREEMENT_VERSION
    val running: List<GameEngine> by lazy { engines.filter { it.unavailable(app) == null } }

    fun agree() {
        prefs.agreement = AGREEMENT_VERSION
        prepare()
    }

    // ---- what comes up and goes, and how it sounds: one sound for each thing the person does ----

    fun show(next: Over, cue: Cue = Cue.SELECT) {
        over = next
        sounds.play(cue)
    }

    /** Closed with no result. */
    fun dismiss(what: Over) {
        if (over !== what) return
        over = null
        sounds.play(Cue.BACK)
    }

    fun go(screen: Screen) {
        screens += screen
        sounds.play(Cue.SELECT)
    }

    private fun failed(title: String, text: String, action: String? = null, then: (() -> Unit)? = null) = show(Over.Note(title, text, action, then), Cue.ERROR)

    /** As [failed], for what one line can say. */
    private fun sorry(text: String) {
        message = text
        sounds.play(Cue.ERROR)
    }

    /**
     * The opening is on the screen: once for each time the app is started, before anything else. Not on the way back from a game, for
     * which Android or [com.allulator.shell.android.Rest] had closed the app, and not when a shortcut starts a game.
     */
    var opening by mutableStateOf(!prefs.away)
        private set

    /** The opening is over, or was ended. */
    fun opened() { opening = false }

    /** Shows it once more. */
    fun openAgain() { opening = true }

    /** A controller was connected just now, and its animation is on the screen. */
    var engaged by mutableStateOf<Engaged?>(null)
        private set

    /** A controller was connected while the app is in front. It is only greeted where it does not get in the way. */
    fun engage(id: Int, name: String) {
        val typing = activity?.window?.decorView?.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true   // it would take the focus out of the text
        if (!agreed || setup != SetupState.Done || opening || leavingFor != null || engaged != null || typing) return
        if (screens.lastOrNull() is Screen.Pad) return   // that page shows each press at once
        engaged = Engaged(id, name)
    }

    /** It is over, or was ended. @param who null: whichever */
    fun disengage(who: Engaged? = null) { if (who == null || engaged === who) engaged = null }

    /** The next set of sounds. It answers by itself, in the new one. */
    fun nextSounds() {
        val sets = SoundSet.entries - SoundSet.NONE
        prefs.sounds = sets[(sets.indexOf(prefs.sounds) + 1) % sets.size]
    }

    fun loud(percent: Int) {
        prefs.loud = percent
        workers.main.execute { sounds.loud(percent); sounds.play(Cue.MOVE) }
    }

    // ---- first start ----

    private var settingUp = false

    /** At every return to the app: storage access, the engines' files, then the library. */
    fun prepare() {
        leavingFor = null
        if (!agreed || settingUp) return
        if (!hasAccess()) { setup = SetupState.NeedsAccess; return }
        if (setup == SetupState.Done) { arrived(); return }
        settingUp = true
        setup = SetupState.Checking
        on(null, {
            val todo = running.filter { it.needsSetup(app) }
            var problem: String? = null
            for ((i, engine) in todo.withIndex()) {
                val progress = object : Progress {
                    override fun step(text: String, percent: Int) = workers.main.execute {
                        setup = SetupState.Working(text, if (percent < 0) -1 else (i * 100 + percent) / todo.size)
                    }
                    override fun cancelled() = false
                }
                FutureTask { engine.setUp(app, progress) }.also { workers.of(engine).execute(it) }.answer()?.let { if (problem == null) problem = it }
            }
            problem   // the engines after the one that failed are ready all the same
        }) { result ->
            settingUp = false
            val failed = result.fold({ it }, { words(it) })
            if (failed == null) ready() else setup = SetupState.Failed(failed)
        }
    }

    /** Goes on although the setup failed. Games that need it say so when they are started. */
    fun ready() {
        setup = SetupState.Done
        if (games == null) on(null, { index.loadCached(); index.games.map(::home) }) { cached ->
            if (games == null) cached.getOrNull()?.takeIf { it.isNotEmpty() }?.let { games = it }
        }
        arrived()
    }

    /** The person came to Allulator, or back to it. */
    private fun arrived() {
        prefs.away = false
        refresh()
        for (engine in running) on(engine, { engine.ended(app) }) { result -> result.getOrNull()?.let(::tellEnd) }
        val today = (System.currentTimeMillis() / 86_400_000).toInt()
        if (prefs.updates && prefs.updateDay != today && about.source.startsWith("https://github.com/")) {
            prefs.updateDay = today
            lookForUpdate(asked = false)
        }
    }

    private fun tellEnd(end: GameEnd) {
        if (over != null || work != null) { message = "${end.title}."; return }
        val share = end.share
        over = Over.Note(end.title, end.text, if (share == null) null else "Send the log", share?.let { { act(it) } })
    }

    // ---- the library ----

    private var refreshing = false
    private var refreshAgain = false
    private val started = ConcurrentHashMap.newKeySet<GameEngine>()
    /** Engines with long work on their worker: they are not asked for their games meanwhile. */
    private val busy = ConcurrentHashMap.newKeySet<GameEngine>()

    fun refresh() {
        if (setup != SetupState.Done) return
        if (refreshing) { refreshAgain = true; return }
        refreshing = true
        on(null, {
            val asked = running.filter { it !in busy }.associateWith { engine ->
                FutureTask {
                    if (started.add(engine)) runCatching { engine.started(app) }.onFailure { Log.e(TAG, "${engine.id} start", it) }
                    engine.games(app)
                }.also { workers.of(engine).execute(it) }
            }
            index.refresh(running.associate { engine -> engine.id to { asked[engine]?.answer() ?: throw Busy() } })
            index.games.map(::home)
        }) { result ->
            refreshing = false
            result.onSuccess { list ->
                games = list
                wanted?.let { uid -> wanted = null; playFromOutside(uid) }
                index.errors.values.firstOrNull { it != BUSY }?.let { message = "Some games could not be read: $it" }
                fetchArt()
            }.onFailure { message = words(it) }
            if (refreshAgain) { refreshAgain = false; refresh() }
        }
    }

    /** A game is being prepared: Home asks again every few seconds. */
    val anyBusy: Boolean get() = games.orEmpty().any { it.ref.status == GameStatus.BUSY }

    fun game(uid: String): HomeGame? = games.orEmpty().firstOrNull { it.ref.uid == uid }

    private fun home(ref: GameRef) = HomeGame(ref, art.file(ref.uid, ArtKind.COVER), art.file(ref.uid, ArtKind.BANNER))

    private fun engineOf(game: GameRef): GameEngine? = running.firstOrNull { it.id == game.engine }

    // ---- playing ----

    private var starting = false

    fun play(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        if (starting) return
        if (game.ref.status == GameStatus.BUSY) { sorry(game.ref.detail.ifEmpty { "This game is still being prepared." }); return }
        starting = true
        over = null
        on(engine, { engine.play(app, game.ref) }) { result ->
            starting = false
            result.onFailure { failed(game.ref.title, words(it)) }.onSuccess { launch ->
                when (launch) {
                    is Launch.Start -> launch(game, launch.run)
                    is Launch.Ask -> show(Over.Ask(game.ref.title, launch.question, launch.yes, false) { launch(game, launch.run) })
                    is Launch.Choose -> show(Over.Choose(launch.title, launch.options, game))
                    is Launch.Blocked -> failed(game.ref.title, launch.reason, launch.fix?.title, launch.fix?.let { fix -> { task(engine, fix, null) } })
                }
            }
        }
    }

    /** The game whose window is on its way: its cover fills the screen until then. */
    var leavingFor by mutableStateOf<HomeGame?>(null)
        private set

    fun left() { leavingFor = null }

    /**
     * The phone's performance mode for games is off for Allulator. Some phones then hold the processor back although they are cool (a OnePlus 15: 1.1 GHz of 3.6).
     * Only the person can turn it on, no app can.
     */
    val performanceOff: Boolean get() = gameMode() in listOf(GameManager.GAME_MODE_STANDARD, GameManager.GAME_MODE_BATTERY)

    /** Said once before a game, and again when it was on in between. @return whether the game waits for the answer */
    private fun tellPerformance(play: () -> Unit): Boolean {
        val off = performanceOff
        if (off && prefs.performanceTold) return false
        prefs.performanceTold = off
        if (off) show(Over.Ask(PERFORMANCE_OFF, PERFORMANCE_HOW, "Play", false, play))
        return off
    }

    /** A game starts. */
    fun launch(game: HomeGame, run: ActivityAction) {
        // an Android game is an app of its own, with a mode of its own
        if (game.ref.engine != EngineId.ANDROID && tellPerformance { launch(game, run) }) return
        if (!act(run)) return
        prefs.away = true
        opening = false
        engaged = null
        leavingFor = game
        // the game is starting already; only its window waits for the cover
        @Suppress("DEPRECATION") activity?.overridePendingTransition(R.anim.allulator_game_in, R.anim.allulator_home_stays)
        sounds.play(Cue.LAUNCH)
    }

    private var wanted: String? = null

    /** A home-screen shortcut: starts the game as soon as there is a library to find it in. */
    fun playFromOutside(uid: String) {
        opening = false
        if (setup != SetupState.Done || refreshing || games == null) { wanted = uid; return }
        val game = game(uid)
        if (game == null) sorry("That game is not in the library any more.") else play(game)
    }

    /** Asks the phone's launcher to put the game on the home screen. */
    fun pin(game: HomeGame) {
        val shortcuts = app.getSystemService(ShortcutManager::class.java)
        // Allulator's window by its own name: what opens the app from the home screen changes with the icon's colour (LauncherIcon in :app)
        val window = activity ?: return
        if (!shortcuts.isRequestPinShortcutSupported) { sorry("This phone's home screen does not take shortcuts from apps."); return }
        val open = Intent(Intent.ACTION_VIEW).setComponent(ComponentName(app.packageName, window.javaClass.name))
        sounds.play(Cue.SELECT)
        on(null, { game.cover?.let(::square) ?: game.ref.icon?.let(::square) }) { picture ->
            val icon = picture.getOrNull()?.let(Icon::createWithBitmap) ?: Icon.createWithResource(app, app.applicationInfo.icon)
            shortcuts.requestPinShortcut(
                ShortcutInfo.Builder(app, game.ref.uid).setShortLabel(game.ref.title).setIcon(icon)
                    .setIntent(open.putExtra(EXTRA_GAME, game.ref.uid).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).build(), null,
            )
        }
    }

    /** The upper part of a cover is where the game's picture is. */
    private fun square(file: File): Bitmap? {
        val all = BitmapFactory.decodeFile(file.path) ?: return null
        val side = minOf(all.width, all.height)
        return Bitmap.createScaledBitmap(Bitmap.createBitmap(all, (all.width - side) / 2, (all.height - side) / 4, side, side), 256, 256, true)
    }

    /** Runs something that needs the activity in front. @return whether it went well */
    fun act(action: ActivityAction): Boolean {
        val a = activity ?: return false
        try {
            action.run(a)
            return true
        } catch (e: RuntimeException) {
            Log.e(TAG, "action", e)
            failed("That did not work", words(e))
            return false
        }
    }

    // ---- adding ----

    fun addGame() = go(Screen.Browse(null, ::look))

    /** Asks every engine what the picked file or folder is. */
    private fun look(picked: File) {
        run("Looking at ${picked.name}", null, { work ->
            work.step("Finding out what this is", -1)
            ask(picked).sortedWith(compareBy({ it.problem != null }, { it.rank }))
        }) { found ->
            val playable = found.filter { it.problem == null }
            when {
                found.isEmpty() -> failed("No game found", "\"${picked.name}\" is not a game Allulator can run. Pick the game's own file, or the folder the game is in.")
                playable.isEmpty() -> failed(found.first().title, found.first().problem.orEmpty())
                // A PlayStation program is called .exe too: what Windows says about it is no news when another engine plays that very file
                else -> show(Over.Pick(found.filter { f -> f.problem == null || playable.none { it.path == f.path } }))
            }
        }
    }

    private fun ask(picked: File): List<Found> = running.map { engine -> FutureTask { engine.find(app, picked) }.also { workers.of(engine).execute(it) } }
        .flatMap { f -> runCatching { f.answer() }.onFailure { Log.w(TAG, "find", it) }.getOrDefault(emptyList()) }

    /** Every game on the phone and its cards that is not in the library. */
    fun findGames() {
        val names = games.orEmpty().mapTo(HashSet()) { it.ref.engine to PhoneSearch.plain(it.ref.title) }
        val folders = games.orEmpty().mapNotNull { GameFolders.of(app, it.ref.uid)?.path }
        run("Looking for games", null, { work ->
            val end = System.nanoTime() + SCAN_MS * 1_000_000
            val places = placesOfGames()
            val found = LinkedHashMap<String, Found>()
            for ((i, place) in places.withIndex()) {
                if (work.cancelled() || System.nanoTime() > end) break
                if (folders.any { it == place.path }) continue
                work.step(place.name, i * 100 / places.size)
                // the tools and launchers beside a game stay out
                for (f in ask(place).sortedBy { it.rank }) if (f.problem == null && f.rank < BESIDE && f.engine to PhoneSearch.plain(f.title) !in names && folders.none { File(f.path).startsWith(it) }) found.putIfAbsent(f.path, f)
            }
            found.values.sortedBy { it.title.lowercase() }
        }) { found -> if (found.isEmpty()) failed("No new games found", "Every game that Allulator recognised is in the library.") else show(Over.Pick(found, whole = true)) }
    }

    fun add(found: List<Found>) {
        over = null
        add(found, emptyList(), emptyList())
    }

    /** One after the other: each moves its files. @param wrong the titles of those that were not added, and why */
    private fun add(left: List<Found>, added: List<GameRef>, wrong: List<Pair<String, String>>) {
        val next = left.firstOrNull() ?: return added(added, wrong)
        val engine = running.firstOrNull { it.id == next.engine } ?: return add(left.drop(1), added, wrong)
        run("Adding ${next.title}", engine, {
            // A second program out of a folder that has just moved
            if (added.isNotEmpty() && !File(next.path).exists()) AddResult.failed("It is in the same folder as ${added.last().title}, which has its own place now. Add it from there.")
            else try { GameFolders.add(app, engine, next, it) } catch (e: Exception) { Log.e(TAG, "add", e); AddResult.failed(words(e)) }
        }) { result: AddResult ->
            val game = result.game
            when {
                game != null -> add(left.drop(1), added + game, wrong)
                result.error != null -> add(left.drop(1), added, wrong + (next.title to result.error!!))
                else -> added(added, wrong)   // cancelled
            }
        }
    }

    private fun added(games: List<GameRef>, wrong: List<Pair<String, String>>) {
        games.lastOrNull()?.let { last ->
            screens.clear()
            prefs.lastFocused = last.uid
            message = if (games.size > 1) "${games.size} games were added." else if (last.status == GameStatus.BUSY) "${last.title} is being prepared. You can keep using the app." else "${last.title} was added."
            sounds.play(Cue.DONE)
            refresh()
        }
        if (wrong.size == 1) failed(wrong[0].first, wrong[0].second)
        else if (wrong.isNotEmpty()) failed("${wrong.size} games were not added", wrong.joinToString("\n") { "${it.first}: ${it.second}" })
    }

    // ---- one game ----

    fun rename(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        show(Over.Type("Name of the game", game.ref.title, false) { name ->
            on(engine, { engine.rename(app, game.ref, name.trim()) }) { result ->
                result.fold({ it }, ::words)?.let { failed(game.ref.title, it) }
                refresh()
            }
        })
    }

    fun askRemove(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        on(engine, { engine.removableFiles(app, game.ref) }) { show(Over.ConfirmRemove(game, it.getOrNull())) }
    }

    fun remove(game: HomeGame, files: Boolean) {
        val engine = engineOf(game.ref) ?: return
        over = null
        run("Removing ${game.ref.title}", engine, {
            it.step(if (files) "Deleting its files" else "", -1)
            engine.remove(app, game.ref, files).also { problem ->
                val folder = GameFolders.of(app, game.ref.uid)
                if (problem == null && folder != null) {
                    GameFolders.forget(app, game.ref.uid)
                    if (files) GameFolders.unmake(folder)   // saves in it stay, and the folder with them
                }
            }
        }) { problem ->
            if (problem == null) on(null, {
                art.remove(game.ref.uid)
                app.getSystemService(ShortcutManager::class.java)?.let { s -> s.disableShortcuts(pinned(s, game.ref.uid).map { it.id }, "This game is not in Allulator any more.") }
            }) { refresh() }
            else { failed(game.ref.title, problem); refresh() }
        }
    }

    /** The game's shortcuts on the home screen. The id of one is the uid the game had when it was made. */
    private fun pinned(all: ShortcutManager, uid: String) = all.pinnedShortcuts.filter { (it.intent?.getStringExtra(EXTRA_GAME) ?: it.id) == uid }

    /** Whether the game's sheet can bring saves in, and can put the game into a folder of its own. */
    fun keepsFolders(game: HomeGame): Boolean = engineOf(game.ref)?.hasFolders == true
    fun canMoveIn(game: HomeGame): Boolean = engineOf(game.ref)?.let { GameFolders.offers(app, it, game.ref) } == true

    /** Asks for a save, or for a folder of them, and puts it where the game reads it. */
    fun importSave(game: HomeGame, folder: Boolean) {
        val engine = engineOf(game.ref) ?: return
        on(engine, { engine.importSave(app, game.ref, folder) }) { r ->
            val task = r.getOrNull()
            if (task != null) task(engine, task, null) else failed(game.ref.title, r.exceptionOrNull()?.let(::words) ?: "Saves can't be brought into this game.")
        }
    }

    fun hasSpeed(game: HomeGame): Boolean = engineOf(game.ref)?.hasSpeed == true

    fun speed(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        on(engine, { engine.speed(app, game.ref) }) { r ->
            val row = r.getOrNull()
            if (row != null) show(Over.Options(row) { value -> change(null, engine) { row.set.set(value) } }) else r.exceptionOrNull()?.let { failed(game.ref.title, words(it)) }
        }
    }

    /** Puts a game of the library into a folder of its own, with its saves and shaders. Never without being asked. */
    fun moveIn(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        show(Over.Ask("Move to its own folder", "The files, saves and shaders of ${game.ref.title} go into one folder, in Games on your phone.", "Move", false) {
            run("Moving ${game.ref.title}", engine, { GameFolders.moveIn(app, engine, game.ref, it).also { (now, _) -> if (now != null) follow(game.ref, now) } }) { (now, problem) ->
                val folder = now?.let { GameFolders.of(app, it.uid) }
                if (problem != null) failed(game.ref.title, problem)
                else if (folder != null) { message = "${game.ref.title} has its folder now: ${folder.parentFile?.name}/${folder.name}."; sounds.play(Cue.DONE) }
                refresh()
            }
        })
    }

    /** An engine may know a game by its place: what the app keeps under the old uid goes with it. */
    private fun follow(old: GameRef, now: GameRef) {
        if (old.uid == now.uid) return
        art.move(old.uid, now.uid)
        if (prefs.lastFocused == old.uid) prefs.lastFocused = now.uid
        val shortcuts = app.getSystemService(ShortcutManager::class.java) ?: return
        val changed = pinned(shortcuts, old.uid).mapNotNull { s ->
            s.intent?.let { ShortcutInfo.Builder(app, s.id).setIntent(Intent(it).putExtra(EXTRA_GAME, now.uid)).build() }
        }
        if (changed.isNotEmpty()) runCatching { shortcuts.updateShortcuts(changed) }.onFailure { Log.w(TAG, "shortcuts", it) }
    }

    /** What the open game's sheet offers about its preparation. null: not known yet, or nothing. */
    var preparing by mutableStateOf<Preparing?>(null)
        private set

    /** Whether the game's sheet has a place for that. */
    fun prepares(game: HomeGame): Boolean = engineOf(game.ref)?.prepares == true

    /** Reads it, now that the sheet is open or the game changed behind it. */
    fun readPreparing(game: HomeGame) {
        val engine = engineOf(game.ref)?.takeIf { it.prepares } ?: return
        on(engine, { engine.preparing(app, game.ref) }) { r -> if ((over as? Over.OfGame)?.uid == game.ref.uid) preparing = r.getOrNull() }
    }

    fun forgetPreparing() { preparing = null }

    fun prepare(game: HomeGame, task: Setting.Task) {
        over = null
        task(engineOf(game.ref), task, null)
    }

    fun openGameSettings(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        over = null
        open(SettingsPage(game.ref.title, listOf(engine to { engine.gameSettings(app, game.ref) }), topics = true))
    }

    /** @param read the picture's bytes, read on the app's worker */
    fun setOwnArt(uid: String, read: () -> ByteArray?) = on(null, { read()?.let { art.keepOwn(uid, ArtKind.COVER, it) } == true }) {
        if (it.getOrDefault(false)) refresh() else sorry("That picture could not be read.")
    }

    fun clearOwnArt(uid: String) = on(null, { art.removeOwn(uid) }) { refresh() }

    fun hasOwnArt(uid: String): Boolean = art.hasOwn(uid, ArtKind.COVER)

    // ---- artwork ----

    private var fetching = false

    private fun fetchArt() {
        val key = prefs.steamGridDbKey
        if (fetching || key.isEmpty() || !prefs.fetchArt) return
        val wanted = games.orEmpty().filter { it.cover == null && it.ref.status != GameStatus.MISSING }.map { it.ref }
        if (wanted.isEmpty()) return
        fetching = true
        workers.named("art").execute {
            val site = SteamGridDb(key, http)
            var news = false
            var problem: String? = null
            for (game in wanted) {
                if (art.wasSearched(game.uid, game.title)) continue
                try {
                    val found = site.find(game.title)
                    if (found.cover != null && art.keepFound(game.uid, ArtKind.COVER, found.cover)) news = true
                    if (found.banner != null && art.keepFound(game.uid, ArtKind.BANNER, found.banner)) news = true
                    art.markSearched(game.uid, game.title)
                } catch (e: HttpError) {
                    problem = if (e.badKey) BAD_KEY else null
                    break
                } catch (e: IOException) {
                    break   // no network: the next refresh tries again
                }
            }
            workers.main.execute {
                fetching = false
                problem?.let { message = it }
                if (news) games = games?.map { home(it.ref) }
            }
        }
    }

    /** Looks for art again, after a new key. */
    fun searchArtAgain() = on(null, { art.forgetSearches() }) { fetchArt() }

    /** The search under any text, for a game whose art is not the right one. */
    fun openArtSearch(game: HomeGame) {
        over = null
        go(Screen.Art(ArtSearch(game.ref.uid, game.ref.title)))
    }

    fun findArt(search: ArtSearch) {
        val turn = ++search.turn
        val site = SteamGridDb(prefs.steamGridDbKey, http)
        val text = search.text
        search.busy = true
        fun answer(what: () -> Unit) = workers.main.execute { if (turn == search.turn) what() }
        fun gone() = turn != search.turn || screens.none { it is Screen.Art && it.search === search }
        workers.named("art search").execute {
            if (turn != search.turn) return@execute
            val covers = try { site.covers(text).map(::FoundCover) } catch (e: IOException) {
                Log.w(TAG, "covers: $e")
                return@execute answer { search.busy = false; search.covers = emptyList(); search.problem = if (e is HttpError && e.badKey) BAD_KEY else "SteamGridDB cannot be reached now." }
            }
            answer { search.covers = covers; search.problem = if (covers.isEmpty()) "No covers for \u201c${text.trim()}\u201d." else "" }
            for (cover in covers) {
                if (gone()) break
                val picture = try { site.load(cover.at.small).let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() } } catch (e: IOException) { null }
                answer { cover.picture = picture }
            }
            answer { search.busy = false }
        }
    }

    /** The cover, and the banner of the same game, take the place of what the game has. "Go back to the original cover" undoes it. */
    fun takeArt(search: ArtSearch, cover: FoundCover) {
        val site = SteamGridDb(prefs.steamGridDbKey, http)
        run("Getting the cover", null, {
            try {
                val bytes = site.load(cover.at.url)
                val banner = try { site.banner(cover.at.game) } catch (e: IOException) { null }
                if (!art.keepOwn(search.uid, ArtKind.COVER, bytes)) "That picture could not be read."
                else { art.keepOwn(search.uid, ArtKind.BANNER, banner ?: bytes); null }   // the banner of the wrong game must not stay behind the right cover
            } catch (e: IOException) { "The cover could not be downloaded." }
        }) { problem ->
            if (problem != null) return@run sorry(problem)
            search.turn++
            if ((screens.lastOrNull() as? Screen.Art)?.search === search) screens.removeAt(screens.lastIndex)
            sounds.play(Cue.DONE)
            refresh()
        }
    }

    // ---- settings ----

    /** The colour of the icon and the app. The app has it at once, the icon when the person leaves (LauncherIcon in :app). */
    fun choose(accent: Accent, cue: Cue = Cue.SELECT, pan: Float = 0f) {
        prefs.accent = accent
        sounds.play(cue, pan)
        (screens.lastOrNull() as? Screen.Page)?.page?.let(::load)   // its row says the colour's name
    }

    /** The controller test, while it is what the person sees: it gets everything a controller does. */
    val padTest: PadTest? get() = (screens.lastOrNull() as? Screen.Pad)?.test?.takeIf { over == null && work == null }

    fun open(page: SettingsPage) {
        go(Screen.Page(page))
        load(page)
    }

    /** Reads the page's rows. Each engine's part appears when that engine has answered. */
    fun load(page: SettingsPage) {
        val parts = arrayOfNulls<List<Owned>>(page.sources.size)
        val turn = page.nextTurn()
        page.sources.forEachIndexed { i, (engine, read) ->
            on(engine, read) { result ->
                if (page.turn != turn) return@on   // read again since
                parts[i] = result.getOrElse { Log.e(TAG, "settings", it); emptyList() }.map { Owned(engine, it) }
                page.show(parts.filterNotNull().flatten(), complete = parts.none { it == null })
            }
        }
    }

    /** Runs a setter where its engine reads, then draws the page anew. */
    fun change(page: SettingsPage?, engine: GameEngine?, set: () -> Unit) = on(engine, set) { result ->
        result.onFailure { sorry(words(it)) }
        page?.let(::load)
    }

    /** Asks for what the task needs, one after the other, and runs it. */
    fun task(engine: GameEngine?, task: Setting.Task, page: SettingsPage?) {
        fun go(text: String, file: File?) = run(task.title, engine, { task.run.run(app, TaskInput(text, file?.path), it) }) { result ->
            val next = result.open
            when {
                next != null -> {
                    open(SettingsPage(next.title, listOf(engine to { next.sections.read(app) })))
                    sounds.play(Cue.SELECT)
                }
                result.ok -> { message = result.message.ifEmpty { null }; sounds.play(Cue.DONE) }
                else -> failed(task.title, result.message)
            }
            page?.let(::load)
            refresh()
        }
        fun confirm(text: String, file: File?) {
            val question = task.confirm ?: return go(text, file)
            show(Over.Ask(task.title, question, task.title, task.danger) { go(text, file) })
        }
        fun pick(text: String) {
            val what = task.pick ?: return confirm(text, null)
            go(Screen.Browse(what) { screens.removeLastOrNull(); confirm(text, it) })
        }
        val input = task.input ?: return pick("")
        show(Over.Type(input, task.inputValue, false) { pick(it) })
    }

    // ---- new versions of Allulator ----

    /** @param asked the person is waiting for the answer. By itself it only speaks when there is something new, once for each version. */
    fun lookForUpdate(asked: Boolean) {
        if (asked) { message = "Looking for a new version…"; sounds.play(Cue.SELECT) }
        workers.named("update").execute {
            val result = runCatching { updates.tidy(); updates.newer(about.version) }.onFailure { Log.w(TAG, "update", it) }
            workers.main.execute {
                val release = result.getOrNull()
                when {
                    release != null && (asked || prefs.updateTold != release.version && over == null && work == null && screens.isEmpty()) -> {
                        message = null
                        prefs.updateTold = release.version
                        val notes = release.notes.take(700).let { if (it.isEmpty()) "" else "\n\n$it" }
                        over = Over.Ask("Allulator ${release.version}", "A new version is there. You have ${about.version}. Your games, saves and settings stay. The download has ${release.size shr 20} MB.$notes", "Update", false) { update(release) }
                    }
                    asked && result.isFailure -> { message = null; failed("Update", "GitHub could not be asked. Check the connection and try again.") }
                    asked && release == null -> message = "You have the newest version."
                }
            }
        }
    }

    private fun update(release: Release) {
        over = null
        run("Allulator ${release.version}", null, { updates.fetch(release, it) }) { file -> if (file != null) act { Updates.install(it, file) } }
    }

    // ---- helpers ----

    /** Back: closes what is on top. @return false when only Home is left */
    fun back(): Boolean {
        if (over != null) over = null else {
            if (screens.removeLastOrNull() == null) return false
            (screens.lastOrNull() as? Screen.Page)?.page?.let(::load)   // its rows show what was changed on the page above it
        }
        sounds.play(Cue.BACK)
        return true
    }

    private fun <T> run(title: String, engine: GameEngine?, job: (Work) -> T, then: (T) -> Unit) {
        if (work != null) return
        val w = Work(title)
        work = w
        engine?.let(busy::add)
        on(engine, { job(w) }) { result ->
            engine?.let(busy::remove)
            work = null
            // cancelled: what it had done by then may still have changed the library
            result.onSuccess { if (!w.stopping || it is AddResult) then(it) else refresh() }.onFailure { failed(title, words(it)) }
        }
    }

    private fun <T> on(engine: GameEngine?, job: () -> T, then: (Result<T>) -> Unit) = workers.of(engine).execute {
        val result = runCatching(job).onFailure { Log.e(TAG, "work", it) }
        workers.main.execute { then(result) }
    }

    private fun words(t: Throwable): String = t.message?.takeIf(String::isNotBlank) ?: "Something went wrong (${t.javaClass.simpleName})."

    /** The task's own failure, not the wrapper's. */
    private fun <T> FutureTask<T>.answer(): T = try {
        get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    private class Busy : Exception(BUSY)

    companion object {
        /** In the intent that opens Allulator: the uid of the game to start. */
        const val EXTRA_GAME = "com.allulator.game"
        private const val TAG = "Allulator"
        private const val BUSY = "busy"
        private const val SCAN_MS = 120_000L
        /** From this rank on, what an engine found is a program beside a game. */
        private const val BESIDE = 10
        private const val BAD_KEY = "SteamGridDB does not accept your key. Check it in Settings, Game art."
    }
}

/** A section and the engine whose worker its rows run on (null: the app's own). */
class Owned(val engine: GameEngine?, val section: SettingsSection)
