package com.K1rAQu.Machlator

import android.content.Context
import android.os.Build
import android.os.Environment
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEngine
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.LosslessFile
import com.allulator.core.Progress
import com.allulator.core.SettingsSection
import java.io.File

/** Mac games as Allulator sees them. The parts: [MacFinder], [MacInstall], [MacLaunch], [MacGameSettings], [MacAppSettings], [MacDrivers]. */
object MacBridge : GameEngine {
    override val id = EngineId.MACOS
    override val drivers: GpuDrivers get() = MacDrivers
    override val lossless: LosslessFile get() = MacLossless

    private val lock = Any()

    /**
     * [work] with the game [id] selected. [GameLibrary.current] is one for the process, and [LiveSettings], [ControlStore] and
     * [LogStorage] read the selected game's files: nothing here may touch them outside of this. Null when the game is not in the library.
     */
    internal fun <T> withGame(ctx: Context, id: String, work: (GameEntry) -> T): T? = synchronized(lock) {
        GameLibrary.select(ctx, id)?.let(work)
    }

    override fun unavailable(ctx: Context): String? =
        if ("arm64-v8a" in Build.SUPPORTED_ABIS) null else "Mac games need a phone with a 64-bit ARM processor."

    override fun started(ctx: Context) {
        fun step(name: String, work: () -> Unit) = runCatching(work).onFailure { StoreLog.i("MLR_STORE", "start: $name failed: $it") }
        step("log") { StoreLog.init(ctx) }
        step("language") { L10n.english() }
        step("old library") { GameLibrary.migrateLegacy(ctx) }
        step("settings") { GameLibrary.load(ctx).forEach { MacPrefs.migrate(ctx, it) } }
        step("installation") { MacInstall.afterRestart(ctx) }
        step("drivers") { MacInbox.look(ctx) }
    }

    override fun games(ctx: Context): List<GameRef> {
        val all = GameLibrary.refresh(ctx)
        val parts = GameLibrary.hiddenParts(ctx, all)
        return all.filter { it.id !in parts }.map { ref(ctx, it) }
    }

    internal fun ref(ctx: Context, e: GameEntry): GameRef {
        // Without the permission no file can be seen, and that says nothing about the game: its start asks for it.
        val wrong = if (Environment.isExternalStorageManager()) MacLaunch.problem(ctx, e) else MacLaunch.problemText(e)
        return GameRef(EngineId.MACOS, e.id, e.name, e.dataRoot, MacPrefs.lastPlayed(ctx, e.id),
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

    override fun removableFiles(ctx: Context, game: GameRef): String? = GameLibrary.find(ctx, game.key)?.let { target(ctx, it) }?.path

    /** The game and its further programs, whose tiles are hidden ([GameLibrary.partsOf]): they come and go together. */
    private fun family(ctx: Context, e: GameEntry): Set<String> = GameLibrary.partsOf(GameLibrary.load(ctx)).filterValues { it == e.id }.keys + e.id

    private fun target(ctx: Context, e: GameEntry): File? {
        if (e.isNet) return null
        val parts = family(ctx, e) - e.id
        return runCatching { GameRemoval.targetFor(ctx, e, GameLibrary.load(ctx).filter { it.id !in parts }).dir }.getOrNull()
    }

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        val e = GameLibrary.find(ctx, game.key) ?: return null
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

    override fun play(ctx: Context, game: GameRef): Launch =
        withGame(ctx, game.key) { MacLaunch.play(ctx, it) } ?: Launch.Blocked("This game is not in the library any more. Add it again.")

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> =
        withGame(ctx, game.key) { MacGameSettings(ctx.applicationContext, it).sections() } ?: emptyList()

    override fun settings(ctx: Context): List<SettingsSection> = MacAppSettings.sections(ctx)
}
