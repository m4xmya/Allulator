package com.winlator.cmod

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameEngine
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.LosslessFile
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import java.io.File

/** The Windows engine as Allulator sees it. Each part of the work is in a file of its own beside this one. */
object WineBridge : GameEngine {
    override val id = EngineId.WINDOWS

    override fun unavailable(ctx: Context): String? =
        if ("arm64-v8a" in Build.SUPPORTED_ABIS) null else "Windows games need a phone with a 64-bit ARM processor."

    override fun needsSetup(ctx: Context) = WineSetup.needed(ctx)
    override fun setUp(ctx: Context, progress: Progress): String? = WineSetup.setUp(ctx, progress)

    override fun started(ctx: Context) = try {
        WineSetup.started(ctx)
    } catch (e: Exception) {
        Log.e("WineBridge", "started", e)
        Unit
    }

    override fun games(ctx: Context): List<GameRef> = WineLibrary.games(ctx)
    override fun find(ctx: Context, picked: File): List<Found> = WineFinder.find(ctx, picked)
    override fun add(ctx: Context, found: Found, progress: Progress): AddResult = WineLibrary.add(ctx, found, progress)
    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? = WineRemoval.remove(ctx, game, deleteFiles)
    override fun removableFiles(ctx: Context, game: GameRef): String? = WineRemoval.removableFiles(ctx, game)

    override fun rename(ctx: Context, game: GameRef, name: String): String? = try {
        WineLibrary.rename(ctx, game.key, name)
        null
    } catch (e: IllegalStateException) { e.message }

    override fun play(ctx: Context, game: GameRef): Launch = WineLaunch.play(ctx, game)

    /** The app's icon and the game's notification lead back to a running game. */
    override fun homeShown(home: Activity, opened: Intent?): Boolean = opened != null && WineLaunch.showRunning(home)

    override fun ended(ctx: Context): GameEnd? {
        WineLaunch.afterGame(ctx)
        return WineEnded.take(ctx)
    }

    override val hasFolders get() = true
    override fun filesOf(ctx: Context, found: Found): List<File>? = WineHome.files(ctx, File(found.path))
    override fun filesOf(ctx: Context, game: GameRef): List<File> = WineLibrary.open(ctx, game.key)?.let { WineHome.files(ctx, it) }.orEmpty()
    override fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef? =
        WineHome.moved(ctx, game.key, moved)?.let { WineLibrary.ref(it, WineLibrary.containers(ctx).size > 1) }
    override fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? = WineHome.settle(ctx, game.key, progress)
    override fun importSave(ctx: Context, game: GameRef, folder: Boolean): Setting.Task? =
        WineSaves.importing(ctx, game.key, folder) { c, work -> WineLibrary.work(c, game.key, work) }

    override val hasSpeed get() = true
    override fun speed(ctx: Context, game: GameRef): Setting.Choice? = WineGameSettings.speed(ctx, game)

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> = WineGameSettings.read(ctx, game)
    override fun settings(ctx: Context): List<SettingsSection> = WineSettings.read(ctx)
    override val drivers: GpuDrivers get() = WineDrivers
    override val lossless: LosslessFile get() = WineLossless
}
