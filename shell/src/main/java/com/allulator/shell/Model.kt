package com.allulator.shell

import android.app.Activity
import android.app.Application
import android.os.Environment
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.allulator.core.ActivityAction
import com.allulator.core.AddResult
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.GameEngine
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.LibraryIndex
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.shell.art.ArtKind
import com.allulator.shell.art.ArtStore
import com.allulator.shell.art.Http
import com.allulator.shell.art.HttpError
import com.allulator.shell.art.SteamGridDb
import com.allulator.shell.art.WebHttp
import com.allulator.shell.settings.SettingsPage
import com.allulator.shell.start.AGREEMENT_VERSION
import com.allulator.shell.start.SetupState
import com.allulator.shell.ui.HomeGame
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
    class Choose(val title: String, val options: List<Launch.Pick>) : Over
    /** What was found in a picked file or folder. */
    class Pick(val found: List<Found>) : Over
    class Type(val title: String, val value: String, val multiline: Boolean, val then: (String) -> Unit) : Over
    class Options(val setting: Setting.Choice, val then: (String) -> Unit) : Over
}

/** The screens above Home, in the order they were opened. */
sealed interface Screen {
    class Page(val page: SettingsPage) : Screen
    /** The phone's files. [pick] null: add a game. */
    class Browse(val pick: FilePick?, val then: (File) -> Unit) : Screen
    class Reading(val title: String, val text: String) : Screen
    data object Agreement : Screen
}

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

    // ---- first start ----

    private var preparing = false

    /** At every return to the app: storage access, the engines' files, then the library. */
    fun prepare() {
        if (!agreed || preparing) return
        if (!hasAccess()) { setup = SetupState.NeedsAccess; return }
        if (setup == SetupState.Done) { refresh(); return }
        preparing = true
        setup = SetupState.Checking
        on(null, {
            val todo = running.filter { it.needsSetup(app) }
            for ((i, engine) in todo.withIndex()) {
                val progress = object : Progress {
                    override fun step(text: String, percent: Int) = workers.main.execute {
                        setup = SetupState.Working(text, if (percent < 0) -1 else (i * 100 + percent) / todo.size)
                    }
                    override fun cancelled() = false
                }
                FutureTask { engine.setUp(app, progress) }.also { workers.of(engine).execute(it) }.answer()?.let { return@on it }
            }
            null
        }) { result ->
            preparing = false
            val problem = result.fold({ it }, { words(it) })
            if (problem == null) ready() else setup = SetupState.Failed(problem)
        }
    }

    /** Goes on although the setup failed. Games that need it say so when they are started. */
    fun ready() {
        setup = SetupState.Done
        if (games == null) on(null, { index.loadCached(); index.games.map(::home) }) { cached ->
            if (games == null) cached.getOrNull()?.takeIf { it.isNotEmpty() }?.let { games = it }
        }
        refresh()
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
        if (game.ref.status == GameStatus.BUSY) { message = game.ref.detail.ifEmpty { "This game is still being prepared." }; return }
        starting = true
        over = null
        on(engine, { engine.play(app, game.ref) }) { result ->
            starting = false
            result.onFailure { over = Over.Note(game.ref.title, words(it)) }.onSuccess { launch ->
                when (launch) {
                    is Launch.Start -> act(launch.run)
                    is Launch.Ask -> over = Over.Ask(game.ref.title, launch.question, launch.yes, false) { act(launch.run) }
                    is Launch.Choose -> over = Over.Choose(launch.title, launch.options)
                    is Launch.Blocked -> over = Over.Note(game.ref.title, launch.reason, launch.fix?.title, launch.fix?.let { fix -> { task(engine, fix, null) } })
                }
            }
        }
    }

    /** Runs something that needs the activity in front. */
    fun act(action: ActivityAction) {
        val a = activity ?: return
        try {
            action.run(a)
        } catch (e: RuntimeException) {
            Log.e(TAG, "action", e)
            over = Over.Note("That did not work", words(e))
        }
    }

    // ---- adding ----

    fun addGame() { screens += Screen.Browse(null, ::look) }

    /** Asks every engine what the picked file or folder is. */
    private fun look(picked: File) {
        run("Looking at ${picked.name}", null, { work ->
            work.step("Finding out what this is", -1)
            running.map { engine -> FutureTask { engine.find(app, picked) }.also { workers.of(engine).execute(it) } }
                .flatMap { f -> runCatching { f.answer() }.onFailure { Log.w(TAG, "find", it) }.getOrDefault(emptyList()) }
                .sortedWith(compareBy({ it.problem != null }, { it.rank }))
        }) { found ->
            val playable = found.filter { it.problem == null }
            over = when {
                found.isEmpty() -> Over.Note("No game found", "\"${picked.name}\" is not a game Allulator can run. Pick the game's own file, or the folder the game is in.")
                playable.isEmpty() -> Over.Note(found.first().title, found.first().problem.orEmpty())
                else -> Over.Pick(found)
            }
        }
    }

    fun add(found: Found) {
        val engine = running.firstOrNull { it.id == found.engine } ?: return
        over = null
        run("Adding ${found.title}", engine, { engine.add(app, found, it) }) { result: AddResult ->
            val game = result.game
            when {
                game != null -> {
                    screens.clear()
                    prefs.lastFocused = game.uid
                    message = if (game.status == GameStatus.BUSY) "${game.title} is being prepared. You can keep using the app." else "${game.title} was added."
                    refresh()
                }
                result.error != null -> over = Over.Note(found.title, result.error!!)
            }
        }
    }

    // ---- one game ----

    fun askRemove(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        on(engine, { engine.removableFiles(app, game.ref) }) { over = Over.ConfirmRemove(game, it.getOrNull()) }
    }

    fun remove(game: HomeGame, files: Boolean) {
        val engine = engineOf(game.ref) ?: return
        over = null
        run("Removing ${game.ref.title}", engine, {
            it.step(if (files) "Deleting its files" else "", -1)
            engine.remove(app, game.ref, files)
        }) { problem ->
            if (problem == null) on(null, { art.remove(game.ref.uid) }) { refresh() }
            else { over = Over.Note(game.ref.title, problem); refresh() }
        }
    }

    fun openGameSettings(game: HomeGame) {
        val engine = engineOf(game.ref) ?: return
        over = null
        open(SettingsPage(game.ref.title, listOf(engine to { engine.gameSettings(app, game.ref) }), topics = true))
    }

    /** @param read the picture's bytes, read on the app's worker */
    fun setOwnArt(uid: String, read: () -> ByteArray?) = on(null, { read()?.let { art.keepOwn(uid, ArtKind.COVER, it) } == true }) {
        if (it.getOrDefault(false)) refresh() else message = "That picture could not be read."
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
                    problem = if (e.code == 401 || e.code == 403) "SteamGridDB does not accept your key. Check it in Settings, Game art." else null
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

    // ---- settings ----

    fun open(page: SettingsPage) {
        screens += Screen.Page(page)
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
        result.onFailure { message = words(it) }
        page?.let(::load)
    }

    /** Asks for what the task needs, one after the other, and runs it. */
    fun task(engine: GameEngine?, task: Setting.Task, page: SettingsPage?) {
        fun go(text: String, file: File?) = run(task.title, engine, { task.run.run(app, TaskInput(text, file?.path), it) }) { result ->
            if (result.ok) message = result.message.ifEmpty { null } else over = Over.Note(task.title, result.message)
            page?.let(::load)
            refresh()
        }
        fun confirm(text: String, file: File?) {
            val question = task.confirm ?: return go(text, file)
            over = Over.Ask(task.title, question, task.title, task.danger) { go(text, file) }
        }
        fun pick(text: String) {
            val what = task.pick ?: return confirm(text, null)
            screens += Screen.Browse(what) { screens.removeLastOrNull(); confirm(text, it) }
        }
        val input = task.input ?: return pick("")
        over = Over.Type(input, task.inputValue, false) { pick(it) }
    }

    // ---- helpers ----

    /** Back: closes what is on top. @return false when only Home is left */
    fun back(): Boolean {
        if (over != null) { over = null; return true }
        return screens.removeLastOrNull() != null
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
            result.onSuccess { if (!w.stopping || it is AddResult) then(it) else refresh() }.onFailure { over = Over.Note(title, words(it)) }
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

    private companion object {
        const val TAG = "Allulator"
        const val BUSY = "busy"
    }
}

/** A section and the engine whose worker its rows run on (null: the app's own). */
class Owned(val engine: GameEngine?, val section: SettingsSection)
