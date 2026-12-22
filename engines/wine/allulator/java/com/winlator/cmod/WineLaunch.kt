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
import com.winlator.cmod.core.ProtonPackageManager
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRuntimeGuard
import java.io.File

/** The checks before a start. The game's activity makes none of them: it closes without a word, or shows a black screen. */
internal object WineLaunch {
    private class Session(val key: String, val title: String)

    /** What was started last. The process ends with the game, so this never outlives it for long. */
    @Volatile private var last: Session? = null

    private val running: Session? get() = last.takeIf { ContainerSessionGate.hasActiveSessions() }
    fun isRunning(key: String): Boolean = running?.key == key

    fun play(ctx: Context, game: GameRef): Launch {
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

        val id = container.id
        val path = shortcut.file.path
        val name = shortcut.name   // playtime is kept under it
        return Launch.Start { activity ->
            last = Session(game.key, game.title)
            activity.startActivity(
                Intent(activity, XServerDisplayActivity::class.java)
                    .putExtra("container_id", id).putExtra("shortcut_path", path).putExtra("shortcut_name", name),
            )
        }
    }

    /** The environment's own desktop, with a file manager: for installers and Windows' settings. */
    fun desktop(container: Container): ActivityAction {
        val id = container.id
        val title = "The Windows desktop"
        return ActivityAction { activity ->
            if (ContainerSessionGate.hasActiveSessions()) return@ActivityAction bringBack.run(activity)
            check(!ContainerSessionGate.anyBusy()) { "The Windows files are being changed right now. Wait until that is done and try again." }
            last = Session("desktop:$id", title)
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
