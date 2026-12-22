package com.winlator.cmod

import android.content.Context
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.steam.SteamGoldberg
import java.io.File

/**
 * Winlator's offline way to start a game that asks for Steam ([SteamGoldberg]: another steam_api file in the place of the game's own, which
 * is kept beside it). Winlator offers it for games of its Steam login; there is no login here, so it is a row of any game that brings
 * Steam's file, and the game's number on Steam is read from its files or typed.
 */
internal object WineSteam {
    /** Set while it is on: the game's number on Steam. */
    const val NUMBER = "offlineSteamApp"

    fun isOn(s: Shortcut) = s.getExtra(NUMBER).isNotEmpty()

    /** The folder with all of the game's files. Null when it is not certain where they end: nothing is changed there then. */
    private fun folder(ctx: Context, s: Shortcut): File? {
        val program = WineFiles.program(s)?.takeIf { it.isFile } ?: return null
        val all = WineLibrary.containers(ctx)
        return WineFiles.gameFolder(WineFiles.canonical(program), all)?.takeIf { it.isDirectory && !WineFiles.isBroad(it, all) }
    }

    fun row(ctx: Context, key: String, s: Shortcut): Setting? {
        val folder = folder(ctx, s) ?: return null
        if (!isOn(s) && SteamGoldberg.settingsDirectories(folder).isEmpty()) return null
        val note = "On: the game believes that Steam is running and starts offline. No achievements, friends or online play. Off: the game's own check decides."
        return if (isOn(s)) Setting.Task("offline_steam", "Start without Steam", note, "On", confirm = "Turn it off? The game gets its own Steam file back.", run = { c, _, _ -> off(c, key) })
        else Setting.Task("offline_steam", "Start without Steam", note, "Off", input = "The game's number on Steam (it is in the address of its store page)",
            inputValue = number(folder)?.toString().orEmpty(), run = { c, input, progress -> on(c, key, input.text, progress) })
    }

    /** From steam_appid.txt beside Steam's file, or from Steam's own note about the folder (appmanifest_<number>.acf). */
    fun number(folder: File): Int? {
        val beside = (SteamGoldberg.settingsDirectories(folder).mapNotNull { it.parentFile } + folder).map { File(it, "steam_appid.txt") }
        beside.firstNotNullOfOrNull { f -> runCatching { f.readText().trim().toInt() }.getOrNull()?.takeIf { it > 0 } }?.let { return it }
        return folder.parentFile?.parentFile?.listFiles { f -> Regex("appmanifest_\\d+\\.acf").matches(f.name) }.orEmpty().firstOrNull { f ->
            runCatching { Regex("\"installdir\"\\s+\"([^\"]*)\"").find(f.readText())?.groupValues?.get(1) }.getOrNull().equals(folder.name, ignoreCase = true)
        }?.name?.filter(Char::isDigit)?.toIntOrNull()
    }

    private fun on(ctx: Context, key: String, typed: String, progress: Progress): TaskResult {
        val number = Regex("\\d{1,9}").find(typed)?.value?.toIntOrNull()?.takeIf { it > 0 }
            ?: return TaskResult.failed("Type the number. It is in the address of the game's page in Steam's store, after /app/.")
        if (WineLaunch.isRunning(key)) return TaskResult.failed("Close the game first.")
        val s = WineLibrary.open(ctx, key) ?: return TaskResult.failed("This game's entry is gone.")
        val folder = folder(ctx, s) ?: return TaskResult.failed("The game's program is not there any more.")
        return try {
            prepare(ctx, folder, number, progress)
            WineLibrary.edit(ctx, key) { putExtra(NUMBER, "$number") }
            TaskResult.done("On. The game starts without Steam now.")
        } catch (e: Exception) {
            runCatching { SteamGoldberg.restore(folder) }
            TaskResult.failed(if (generateSequence<Throwable>(e) { it.cause }.any { it is java.io.IOException }) "The files for it could not be downloaded or saved. Check the connection and the free space, then try again."
                else e.message ?: "That did not work.")
        }
    }

    private fun prepare(ctx: Context, folder: File, number: Int, progress: Progress?) =
        SteamGoldberg.prepare(ctx, folder, number, { stage, done, total ->
            progress?.step(if (stage == "download") "Downloading" else "Preparing the game", if (stage == "download" && total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else -1)
        })

    private fun off(ctx: Context, key: String): TaskResult {
        if (WineLaunch.isRunning(key)) return TaskResult.failed("Close the game first.")
        val s = WineLibrary.open(ctx, key) ?: return TaskResult.failed("This game's entry is gone.")
        giveBack(ctx, s)
        WineLibrary.edit(ctx, key) { putExtra(NUMBER, null) }
        return TaskResult.done("Off. The game has its own Steam file again.")
    }

    /** The game's own files, for a game that leaves the library or has this turned off. */
    fun giveBack(ctx: Context, s: Shortcut) {
        if (isOn(s)) folder(ctx, s)?.let { SteamGoldberg.restore(it) }
    }

    /** Before a start, as Winlator does it: an update of the game puts its own file back. */
    fun beforeStart(ctx: Context, s: Shortcut) {
        val number = s.getExtra(NUMBER).toIntOrNull() ?: return
        folder(ctx, s)?.let { prepare(ctx, it, number, null) }
    }
}
