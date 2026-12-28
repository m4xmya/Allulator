package com.allulator.core

import android.app.Activity
import android.content.Context
import android.content.Intent
import java.io.File

/**
 * One engine as Allulator sees it: a service behind the one library. The app never shows an engine's own screens or asks which
 * engine a game needs. It hands a picked file or folder to all of them ([find]) and the one that knows it takes it.
 *
 * Each engine has one bridge in its own package (so it reaches package-private classes) that implements this. Everything here is
 * blocking and runs on a worker thread, unless it says otherwise. Text a method returns is shown to the person as it is.
 */
interface GameEngine {
    val id: EngineId

    /** False-y reason when this phone cannot run the engine at all, or null. Quick, any thread. */
    fun unavailable(ctx: Context): String? = null

    // ---- first start ----

    /** True while the engine's own files are not on the phone yet, or are from an older version of the app. Quick, any thread. */
    fun needsSetup(ctx: Context): Boolean = false

    /** Puts the engine's files in place. @return why it did not work, or null */
    fun setUp(ctx: Context, progress: Progress): String? = null

    /** Once in every start of the app, before the first [games]: moves old data, reads the GPU. Must not fail the start. */
    fun started(ctx: Context) = Unit

    // ---- the library ----

    /** The engine's games, in any order. */
    fun games(ctx: Context): List<GameRef>

    /** The games in [picked], which is a file or a folder. Empty when it is nothing this engine knows. */
    fun find(ctx: Context, picked: File): List<Found>

    /** Adds one of the games from [find]. Work that takes long (Switch 2's Prepare) may go on afterwards: the game is then [GameStatus.BUSY]. */
    fun add(ctx: Context, found: Found, progress: Progress): AddResult

    /** Takes the game out of the library. [deleteFiles] also deletes what [removableFiles] named. @return why it did not work, or null */
    fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String?

    /** What [remove] with deleteFiles would delete, for the question, or null when only the entry can go. */
    fun removableFiles(ctx: Context, game: GameRef): String? = null

    /** Another name for the game; "" gives it its own one back. @return why it did not work, or null */
    fun rename(ctx: Context, game: GameRef, name: String): String? = "This game can't be renamed."

    /** Every check before a start. Nothing is started here: the answer says what the app should do. */
    fun play(ctx: Context, game: GameRef): Launch

    /**
     * Allulator's window comes to the front. Main thread, quick.
     *
     * @param opened the intent when the window was just opened (the app's icon), null when the person only came back to it
     * @return true when one of the engine's games still runs and its screen was put in front again
     */
    fun homeShown(home: Activity, opened: Intent?): Boolean = false

    /** The game that stopped by itself since this was last asked, or null. Each end is told once. Asked when Allulator comes to the front. */
    fun ended(ctx: Context): GameEnd? = null

    /** Whether games of this engine are made ready for the phone before they start: [preparing]. Quick, any thread. */
    val prepares: Boolean get() = false

    /** What can be done about that for one game now, for the game's own sheet. null: nothing on this phone. */
    fun preparing(ctx: Context, game: GameRef): Preparing? = null

    /**
     * Takes a save the person has, for the game's own sheet: the task asks for a file, or with [folder] for a folder, and keeps the save of now.
     * null: this game's saves cannot be brought in.
     */
    fun importSave(ctx: Context, game: GameRef, folder: Boolean): Setting.Task? = null

    /** Whether a game can be run faster or with more care: [speed]. Quick, any thread. */
    val hasSpeed: Boolean get() = false

    /** That choice, for the game's own sheet: it is the first thing to try when a game freezes or crashes. */
    fun speed(ctx: Context, game: GameRef): Setting.Choice? = null

    // ---- the game's own folder ([GameFolders]) ----

    /** Whether this engine can keep a game's things in one folder. Quick, any thread. */
    val hasFolders: Boolean get() = false

    /**
     * All files and folders that are this new game and nothing else. Empty when it has to stay where it is, or is in the library already; null when
     * the engine makes the game's files itself and puts them into a folder on its own.
     */
    fun filesOf(ctx: Context, found: Found): List<File>? = emptyList()

    /** The same for a game of the library. Throws an IOException with words for the person when it cannot be moved now. */
    fun filesOf(ctx: Context, game: GameRef): List<File> = emptyList()

    /** The game's files are at another place now. @return the game as it is known from now on, or null when the engine cannot follow */
    fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef? = null

    /** The game keeps its saves, shaders and logs in [folder] from now on, and what it has of them moves there. @return what did not work, or null */
    fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? = null

    // ---- settings ----

    /** One game's settings, with their current values. */
    fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection>

    /** The engine's part of Allulator's settings. The app sorts them by [SettingsSection.topic], among the other engines'. */
    fun settings(ctx: Context): List<SettingsSection> = emptyList()

    /** The engine's GPU drivers, or null when it has none of its own. */
    val drivers: GpuDrivers? get() = null

    /** The engine's copy of Lossless.dll, or null when it adds no frames with it. */
    val lossless: LosslessFile? get() = null

    /** What the engine needs from the person to use the phone's AI processor, or null. */
    val ai: AiFiles? get() = null
}

/**
 * The two ways to a game that is ready to start.
 *
 * @param make makes it on this phone, goes on with that, or pauses it; null when this phone cannot
 * @param find takes what was prepared before out of a folder the person picks
 */
class Preparing(val make: Setting.Task?, val find: Setting.Task)

/** Told about the steps of long work, on that work's own thread. */
interface Progress {
    /** @param percent 0..100, or -1 when the step cannot say */
    fun step(text: String, percent: Int)

    /** True once the person cancelled: stop at the next safe place. */
    fun cancelled(): Boolean

    /** For work nobody watches. */
    object None : Progress {
        override fun step(text: String, percent: Int) = Unit
        override fun cancelled() = false
    }
}

/**
 * A game that an engine recognised in what was picked.
 *
 * @param path what [GameEngine.add] gets: the program, the image, the game folder
 * @param rank which of several is most likely the game itself (0 = surely). Extra programs beside a game (a launcher, a tool) come later.
 * @param problem why it cannot be played (the wrong kind of processor, an encrypted file), or null
 */
class Found @JvmOverloads constructor(
    val engine: EngineId, val path: String, val title: String, val note: String = "", val rank: Int = 0, val problem: String? = null,
) {
    /** The same game at another place. */
    fun at(path: String) = Found(engine, path, title, note, rank, problem)
}

class AddResult private constructor(val game: GameRef?, val error: String?, val cancelled: Boolean) {
    companion object {
        @JvmStatic fun added(game: GameRef) = AddResult(game, null, false)
        @JvmStatic fun failed(error: String) = AddResult(null, error, false)
        @JvmStatic fun cancelled() = AddResult(null, null, true)
    }
}

/**
 * A game that stopped without the person asking for it.
 *
 * @param title the headline, with the game's name: "Glass Garden stopped"
 * @param text what is known about it, and what helps, in sentences
 * @param share hands the game's log to another app, or null when there is none
 */
class GameEnd @JvmOverloads constructor(val title: String, val text: String, val share: ActivityAction? = null)

/** What the checks before a start say. [Start.run], and the ones inside the others, run on the main thread. */
sealed class Launch {
    class Start(val run: ActivityAction) : Launch()

    /** Something to agree to first: "This version is untested. Play anyway?" */
    class Ask(val question: String, val yes: String, val run: ActivityAction) : Launch()

    /** One of several to pick: a game with two programs. */
    class Choose(val title: String, val options: List<Pick>) : Launch()

    class Pick(val label: String, val run: ActivityAction)

    /** It cannot start. [fix] is work that would help ("Prepare"), or null. */
    class Blocked(val reason: String, val fix: Setting.Task? = null) : Launch()
}

/** An engine's GPU drivers. The app shows one list for all engines and installs a driver into every engine that takes it. Blocking. */
interface GpuDrivers {
    /** Without the phone's own driver, which is always there as [SYSTEM]. */
    fun list(ctx: Context): List<GpuDriver>

    /** The driver that games without one of their own use: a [GpuDriver.id] or [SYSTEM]. */
    fun default(ctx: Context): String
    fun setDefault(ctx: Context, id: String)

    /** @param zip an AdrenoTools driver package. @return why the engine does not take it, or null */
    fun install(ctx: Context, zip: File): String?

    /** @return why it did not work, or null */
    fun delete(ctx: Context, id: String): String?

    /** Whether it knows places on the internet with drivers: [offers]. */
    val online: Boolean get() = false

    /** Asks those places. */
    fun offers(ctx: Context): List<DriverOffer> = emptyList()

    companion object { const val SYSTEM = "system" }
}

/** A driver that can be downloaded. @param source whose it is. @param fetch writes its package to the file, or throws an IOException */
class DriverOffer(val source: String, val name: String, val fetch: (Context, File, Progress) -> Unit)

/** Files for the phone's AI processor, which no app may bring along. Blocking. */
interface AiFiles {
    /** Shows them, adds and deletes them. null: this phone has nothing to use them with. */
    fun page(ctx: Context): Setting.Page?

    fun install(ctx: Context, file: File, progress: Progress): TaskResult
}

/** Lossless.dll, from the person's own copy of the program Lossless Scaling. The app asks for it once and gives it to every engine. Blocking. */
interface LosslessFile {
    fun added(ctx: Context): Boolean

    /** @return why the engine does not take it, or null */
    fun install(ctx: Context, dll: File): String?

    /** @return why it did not work, or null */
    fun delete(ctx: Context): String?
}

/** @param bundled comes with the app and cannot be deleted */
class GpuDriver @JvmOverloads constructor(val id: String, val name: String, val version: String = "", val bundled: Boolean = false)
