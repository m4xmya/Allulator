package com.K1rAQu.Machlator

import android.content.Context
import android.os.Build
import android.os.Environment
import com.allulator.core.AddResult
import com.allulator.core.AiFiles
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameEngine
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.LosslessFile
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Mac games as Allulator sees them. The parts: [MacFinder], [MacInstall], [MacLaunch], [MacEnd], [MacPc], [MacGameSettings], [MacAppSettings],
 * [MacDrivers].
 */
object MacBridge : GameEngine {
    override val id = EngineId.MACOS
    override val drivers: GpuDrivers get() = MacDrivers
    override val lossless: LosslessFile get() = MacLossless
    override val ai: AiFiles get() = MacAppSettings.Ai

    private val lock = Any()
    private const val GONE = "This game is not in the library any more. Add it again."
    /** How long removing a game waits for its installation to stop; what was unpacked is deleted in that time. */
    private const val STOP_S = 60L

    /**
     * [work] with the game [id] selected. [GameLibrary.current] is one for the process, and [LiveSettings], [ControlStore] and
     * [LogStorage] read the selected game's files: nothing here may touch them outside of this. Null when the game is not in the library.
     */
    internal fun <T> withGame(ctx: Context, id: String, work: (GameEntry) -> T): T? = synchronized(lock) {
        GameLibrary.select(ctx, id)?.let(work)
    }

    override fun unavailable(ctx: Context): String? =
        if ("arm64-v8a" in Build.SUPPORTED_ABIS) MacProcessor.unavailable() else "Mac games need a phone with a 64-bit ARM processor."

    override fun started(ctx: Context) {
        fun step(name: String, work: () -> Unit) = runCatching(work).onFailure { StoreLog.i("MLR_STORE", "start: $name failed: $it") }
        step("log") { StoreLog.init(ctx) }
        step("language") { L10n.english(ctx) }
        step("old library") { GameLibrary.migrateLegacy(ctx) }
        step("settings") { GameLibrary.load(ctx).forEach { MacPrefs.migrate(ctx, it) } }
        step("installation") { MacInstall.afterRestart(ctx) }
        step("drivers") { MacInbox.look(ctx) }
    }

    override fun games(ctx: Context): List<GameRef> {
        val installing = MacInstall.job  // before the list is read: a game that is done in between shows once more as installing, never not at all
        val all = GameLibrary.refresh(ctx)
        val parts = GameLibrary.hiddenParts(ctx, all)
        return all.filter { it.id !in parts && it.appDir != installing?.plan?.dest?.absolutePath }.map { ref(ctx, it) } +
            listOfNotNull(installing?.let { MacInstall.ref(it) })
    }

    private fun entry(ctx: Context, game: GameRef): GameEntry? = GameLibrary.find(ctx, MacInstall.keyOf(game.key))

    /** Where the game's files are, for the person. */
    internal fun place(ctx: Context, e: GameEntry): String =
        if (e.isNet) listOf(NetHosts.find(ctx, e.netHost)?.name ?: "A PC", e.netRoot, e.netBase).filter { it.isNotEmpty() }.joinToString("/") else e.dataRoot

    internal fun ref(ctx: Context, e: GameEntry): GameRef {
        // Without the permission no file can be seen, and that says nothing about the game: its start asks for it.
        val wrong = if (Environment.isExternalStorageManager()) MacLaunch.problem(ctx, e) else MacLaunch.problemText(e)
        return GameRef(EngineId.MACOS, e.id, MacPrefs.name(ctx, e), place(ctx, e), MacPrefs.lastPlayed(ctx, e.id),
            if (wrong == null) GameStatus.READY else GameStatus.MISSING, GameLibrary.iconFile(ctx, e.id).takeIf { it.isFile }, wrong ?: "")
    }

    override fun find(ctx: Context, picked: File): List<Found> = try {
        MacFinder.find(ctx, picked)
    } catch (t: Throwable) {
        StoreLog.i("MLR_STORE", "find in $picked failed: $t")
        emptyList()
    }

    override fun add(ctx: Context, found: Found, progress: Progress): AddResult = try {
        MacFinder.add(ctx, found, progress)
    } catch (e: Exception) {
        StoreLog.i("MLR_STORE", "adding ${found.path} failed: $e")
        AddResult.failed("The game could not be added. Check that its files can be read and try again.")
    }

    override fun removableFiles(ctx: Context, game: GameRef): String? = entry(ctx, game)?.let { target(ctx, it) }?.path

    /** The game and its further programs, whose tiles are hidden ([GameLibrary.partsOf]): they come and go together. */
    private fun family(ctx: Context, e: GameEntry): Set<String> = GameLibrary.partsOf(GameLibrary.load(ctx)).filterValues { it == e.id }.keys + e.id

    private fun target(ctx: Context, e: GameEntry): File? {
        if (e.isNet) return null
        val parts = family(ctx, e) - e.id
        return runCatching { GameRemoval.targetFor(ctx, e, GameLibrary.load(ctx).filter { it.id !in parts }).dir }.getOrNull()
    }

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        MacInstall.at(game.key)?.let { job ->  // taking it away is the way to cancel it
            MacInstall.stop(job)
            job.done.await(STOP_S, TimeUnit.SECONDS)
            return null
        }
        val e = entry(ctx, game) ?: return null
        val family = family(ctx, e)
        if (GameRemoval.gameRunning(ctx) && MacPrefs.started(ctx) in family) return "This game is running. Quit it first, then remove it."
        val dir = if (deleteFiles) target(ctx, e) ?: return "Its files can't be deleted from here. Remove it from the library only." else null
        if (dir != null) {
            // The checks again, at the moment of the deletion.
            GameRemoval.busy(ctx, dir)?.let { return it }
            GameRemoval.refusal(ctx, dir, listOf(File(e.appDir)), GameLibrary.load(ctx), family)?.let { return "Its files can't be deleted: $it." }
        }
        // With the files go the settings and the shaders; the saves stay for the day the game comes back.
        synchronized(lock) { family.forEach { GameLibrary.remove(ctx, it, deleteData = dir != null, deleteSaves = false) } }
        family.forEach { MacPrefs.forget(ctx, it) }
        val left = dir?.let { GameRemoval.deleteTree(it) } ?: 0
        return if (left == 0) null else "The game was removed, but $left of its files could not be deleted. They are in ${dir?.path}."
    }

    override fun rename(ctx: Context, game: GameRef, name: String): String? {
        if (MacInstall.at(game.key) != null) return "${game.title} is still being installed. Rename it when that is done."
        val e = entry(ctx, game) ?: return GONE
        val typed = name.replace(Regex("\\s+"), " ").trim().take(80).trim()
        MacPrefs.setName(ctx, e.id, typed.takeIf { it.isNotEmpty() && it != e.name })
        return null
    }

    override fun play(ctx: Context, game: GameRef): Launch {
        MacInstall.at(game.key)?.let { return Launch.Blocked("${it.title} is still being installed. You can play it when that is done.") }
        return withGame(ctx, MacInstall.keyOf(game.key)) { MacLaunch.play(ctx, it) } ?: Launch.Blocked(GONE)
    }

    override fun ended(ctx: Context): GameEnd? {
        MacPrefs.takeInstallFailure(ctx)?.let { (title, text) ->
            InstallService.unsay(ctx)
            return GameEnd("$title could not be installed", text)
        }
        return MacEnd.look(ctx)
    }

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> {
        MacInstall.at(game.key)?.let {
            return listOf(SettingsSection(Topic.STORAGE, "Installing",
                listOf(Setting.Info("installing", "${it.title} is still being installed", "Its settings are here when that is done."))))
        }
        return withGame(ctx, MacInstall.keyOf(game.key)) { MacGameSettings(ctx.applicationContext, it).sections() } ?: emptyList()
    }

    override fun settings(ctx: Context): List<SettingsSection> = MacAppSettings.sections(ctx)
}
