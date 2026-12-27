package com.winlator.cmod

import android.app.Activity
import android.content.Context
import android.content.Intent
import com.allulator.core.ActivityAction
import com.allulator.core.FilePick
import com.allulator.core.GameRef
import com.allulator.core.Launch
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import com.winlator.cmod.container.Container
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.GameProcess
import com.winlator.cmod.core.ProtonPackageManager
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRuntimeGuard
import java.io.File

/** The checks before a start. The game's activity makes none of them: it closes without a word, or shows a black screen. */
internal object WineLaunch {
    private const val LAST_KEY = "last_key"
    private const val LAST_TITLE = "last_title"
    /** The files that a game was started without. */
    private const val WITHOUT = "allulatorWithout"

    private class Session(val key: String, val title: String)

    /** What was started last. Kept in a file too: Android may end this process while a game runs in its own. */
    @Volatile private var last: Session? = null

    private val running: Session? get() = last.takeIf { ContainerSessionGate.hasActiveSessions() && !GameProcess.isEnding() }

    private fun started(ctx: Context, key: String, title: String) {
        last = Session(key, title)
        turned = null
        WineLibrary.prefs(ctx).edit().putString(LAST_KEY, key).putString(LAST_TITLE, title).apply()
    }

    /** At the app's start, before anything asks. */
    fun restore(ctx: Context) {
        val prefs = WineLibrary.prefs(ctx)
        if (last == null) last = prefs.getString(LAST_KEY, null)?.let { Session(it, prefs.getString(LAST_TITLE, "").orEmpty()) }
    }

    /** The game that was played last has ended: its folder gets what is new, once. */
    fun afterGame(ctx: Context) {
        restore(ctx)
        val key = last?.key ?: return
        if (turned == key || ContainerSessionGate.hasActiveSessions() || !GameProcess.awaitEnd(0)) return
        turned = key
        WineLibrary.open(ctx, key)?.let { WineHome.turn(ctx, it) }
    }

    /** The key [afterGame] is done with. A start clears it. */
    @Volatile private var turned: String? = null

    fun lastTitle(ctx: Context): String? { restore(ctx); return last?.title?.ifEmpty { null } }

    fun isRunning(key: String): Boolean = running?.key == key

    fun play(ctx: Context, game: GameRef): Launch {
        if (!GameProcess.awaitEnd(5000)) return Launch.Blocked("The last Windows game is still closing: its saves are being copied. Try again in a moment.")
        if (ContainerSessionGate.hasActiveSessions()) {
            val now = running
            if (now?.key == game.key) return Launch.Start(bringBack)
            return Launch.Ask("${now?.title ?: "Another Windows game"} is still running. Close it from its own menu before you start another one. Go to it now?", "Go to it", bringBack)
        }
        if (WineSetup.needed(ctx)) return Launch.Blocked("Windows support is not set up yet.", repair("Set it up", again = false))
        val shortcut = WineLibrary.open(ctx, game.key)
            ?: return Launch.Blocked("This game's entry is gone. Remove the game and add it again.")
        val container = shortcut.container
        runtimeProblem(ctx, container)?.let { return it }

        val program = WineFiles.program(shortcut)
        if (program?.isFile != true) {
            val card = program?.let { WineFiles.volumeRoot(WineFiles.unix(it)) }
            if (card != null && !File(card).isDirectory) return Launch.Blocked("The memory card or drive with this game is not connected. Connect it and try again.")
            return Launch.Blocked("The game's program is not there any more${program?.let { ": ${it.name}" }.orEmpty()}. If the game was moved, show where it is now.", locate(game.key))
        }
        WineFiles.problem(program)?.let { return Launch.Blocked(it, locate(game.key)) }
        // a memory card gets a drive letter when the game is added, but the person may have removed it since
        if (WineFiles.within(program, WineFiles.driveC(container)).not()) WineLibrary.mapDrive(container, WineFiles.unix(program))?.let { return Launch.Blocked(it) }
        if (ContainerSessionGate.anyBusy()) return Launch.Blocked("The Windows files are being changed right now. Wait until that is done and try again.")
        if (WineCool.settle(ctx, shortcut)) shortcut.saveData()
        WineGameSettings.maker(shortcut).let { if (shortcut.getExtra("frameGen") == "1" && shortcut.getExtra("frameGenEngine") != it) { shortcut.putExtra("frameGenEngine", it); shortcut.saveData() } }
        WineHome.turn(ctx, shortcut)
        if (WineSteam.isOn(shortcut)) try {
            WineSteam.beforeStart(ctx, shortcut)
        } catch (e: Exception) {
            return Launch.Blocked("\"Start without Steam\" is on for this game, but its files could not be put in place. Check the connection and the free space, or turn it off in the game's settings.")
        }

        val id = container.id
        val path = shortcut.file.path
        val name = shortcut.name   // playtime is kept under it
        val start = ActivityAction { activity ->
            started(activity, game.key, game.title)
            activity.startActivity(
                Intent(activity, XServerDisplayActivity::class.java)
                    .putExtra("container_id", id).putExtra("shortcut_path", path).putExtra("shortcut_name", name),
            )
        }
        val missing = WineNeeds.missing(ctx, container, program)
        val seen = shortcut.getExtra(WITHOUT)   // the person knows, and the game works all the same
        if (missing.isEmpty() || missing.joinToString() == seen) return Launch.Start(start)
        return Launch.Ask(WineNeeds.words(missing), "Start anyway") { activity ->
            runCatching { WineLibrary.edit(activity, game.key) { putExtra(WITHOUT, missing.joinToString()) } }
            start.run(activity)
        }
    }

    /** The environment's own desktop, with a file manager: for installers and Windows' settings. */
    fun desktop(container: Container): ActivityAction {
        val id = container.id
        val title = "The Windows desktop"
        return ActivityAction { activity ->
            if (ContainerSessionGate.hasActiveSessions()) return@ActivityAction bringBack.run(activity)
            check(!ContainerSessionGate.anyBusy()) { "The Windows files are being changed right now. Wait until that is done and try again." }
            started(activity, "desktop:$id", title)
            activity.startActivity(Intent(activity, XServerDisplayActivity::class.java).putExtra("container_id", id))
        }
    }

    // The activity is singleTask and ignores new intents: this only brings it to the front.
    private val bringBack = ActivityAction { it.startActivity(Intent(it, XServerDisplayActivity::class.java)) }

    fun showRunning(activity: Activity): Boolean {
        if (running == null) return false
        bringBack.run(activity)
        return true
    }

    private fun runtimeProblem(ctx: Context, container: Container): Launch.Blocked? {
        val id = container.wineVersion.orEmpty()
        if (runtimeInstalled(ctx, id)) return null
        val main = WineInfo.isMainWineVersion(container.wineVersion)
        val reason = "${if (main) "A part of Windows support" else "The Windows version that this game uses ($id)"} is missing."
        return if (main) Launch.Blocked(reason, repair("Repair", again = true))
        else Launch.Blocked(
            "$reason It can be downloaded again.",
            Setting.Task("wine_runtime_download", "Download", run = { c, _, progress ->
                WineComponents.installRuntime(c, id, progress)?.let(TaskResult::failed) ?: TaskResult.done("Done. You can start the game now.")
            }),
        )
    }

    fun runtimeInstalled(ctx: Context, id: String): Boolean {
        if (WineInfo.isMainWineVersion(id)) return WineRuntimeGuard.isBundledMainInstalled(ctx)
        if (ProtonPackageManager.isInstalled(ctx, id)) return true
        val profile = ContentsManager(ctx).apply { syncContents() }.getProfileByEntryName(id) ?: return false
        return ContentsManager.getInstallDir(ctx, profile).isDirectory
    }

    fun repair(title: String, again: Boolean) = Setting.Task("wine_setup", title, run = { c, _, progress ->
        WineSetup.setUp(c, progress, again)?.let(TaskResult::failed) ?: TaskResult.done("Windows support is ready.")
    })

    fun locate(key: String) = Setting.Task(
        "wine_locate", "Show where it is", pick = FilePick("Pick the game's program", false, WineFiles.PROGRAMS.map { ".$it" }),
        run = { c, input, _ ->
            val picked = input.path
            if (picked == null) TaskResult.failed("Nothing was picked.")
            else WineLibrary.setProgram(c, key, File(picked))?.let(TaskResult::failed) ?: TaskResult.done("Done. You can start the game now.")
        },
    )
}
