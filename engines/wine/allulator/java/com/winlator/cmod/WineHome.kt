package com.winlator.cmod

import android.content.Context
import android.util.Log
import com.allulator.core.EngineId
import com.allulator.core.GameFolders
import com.allulator.core.Progress
import com.allulator.core.SaveMirror
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * A game's things in its own folder on the phone ([GameFolders]). Windows keeps saves and DXVK's list of shaders on its C: drive inside the app, so they are there
 * twice, and [turn] keeps both the same. What the game writes beside its program is in the folder anyway.
 */
internal class WineHome(private val ctx: Context, private val game: Shortcut) {
    private val key = WineLibrary.key(game)
    val folder: File? = GameFolders.of(ctx, uid(key))?.takeIf { f -> WineFiles.volumeRoot(WineFiles.unix(f))?.let { File(it).isDirectory } != false }
    private val c = WineFiles.driveC(game.container)
    private val user = File(c, "users/${ImageFs.USER}")
    private fun list(what: String) = File(ctx.filesDir, "wine-folders/${Integer.toHexString(key.hashCode())}.$what")

    /** Before each start, and after the game. */
    fun turn() {
        saves()
        shaders()
    }

    /** The files that are the game's saves on the C: drive, by their place there: below the person's own folder, or from "C:" on. */
    fun files(): Map<String, File> = LinkedHashMap<String, File>().also { all ->
        for (root in WineSaves.here(game)) for (f in root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) && !isCache(it) }) if (f.isFile && f.length() <= MOST) all[rel(f)] = f
    }

    fun rel(f: File): String = if (f.absoluteFile.toPath().startsWith(user.absoluteFile.toPath())) unix(f.absoluteFile.relativeTo(user.absoluteFile)) else "C/" + unix(f.absoluteFile.relativeTo(c.absoluteFile))

    /** Where a file of the folder belongs, or null when that is no place for a save. */
    fun place(rel: String): File? {
        val drive = rel.startsWith("C/")
        val base = if (drive) c else user
        val path = if (drive) rel.substring(2) else rel
        if (path.split('/').any { it == ".." || it.isEmpty() } || !drive && ROOTS.none { path.startsWith("$it/", true) }) return null
        return (WineFiles.ignoringCase(base, path) ?: WineFiles.ignoringCase(base, path.substringBeforeLast('/'))?.let { File(it, path.substringAfterLast('/')) } ?: File(base, path))
            .takeIf { WineFiles.within(it, c) }
    }

    fun saves() {
        val dir = folder ?: return
        SaveMirror(File(dir, GameFolders.SAVES), list("saves")) { GameFolders.older(dir, GameFolders.SAVES) }.sync(files(), ::place) { WineSaves.keep(game) }
    }

    private fun shaders() {
        val dir = folder ?: return
        val mine = WineShaders.mine(game) ?: return
        SaveMirror(File(dir, GameFolders.SHADERS), list("shaders")) { GameFolders.older(dir, GameFolders.SHADERS) }.sync(
            if (mine.isFile) mapOf(mine.name to mine) else emptyMap(),
            { rel -> mine.takeIf { rel.equals(it.name, true) && WineShaders.problem(game, File(File(dir, GameFolders.SHADERS), rel)) == null } })
    }

    /** The copies of the saves are kept in the folder too, unless the person has chosen another place for them. */
    fun settle() {
        val dir = folder ?: return
        if (GameSaveManager.getBackupLocation(game).isEmpty()) {
            val copies = File(dir, COPIES)
            val before = GameSaveManager.getGameDir(game)
            if (!copies.isDirectory && !copies.mkdirs()) throw IOException("$copies could not be made")
            GameSaveManager.setLocations(game, GameSaveManager.getSaveFolder(game), copies.path)
            GameFolders.bring(before, GameSaveManager.getGameDir(game), dir)
        }
        turn()
    }

    private fun isCache(f: File) = WineFiles.lower(f.name) in CACHES

    companion object {
        const val COPIES = "save copies"
        /** Windows' own folders for a person's things. */
        val ROOTS = listOf("AppData/Roaming", "AppData/LocalLow", "AppData/Local", "Documents", "Saved Games")
        private val CACHES = setOf("temp", "crashdumps", "crashes", "crashreportclient", "webcache", "gpucache", "code cache", "shadercache", "logs")
        /** No save is that large. A game that puts such files among its saves keeps them on the C: drive only. */
        private const val MOST = 2L shl 30

        fun uid(key: String) = "${EngineId.WINDOWS.key}:$key"
        private fun unix(f: File) = f.path.replace(File.separatorChar, '/')

        /** [turn], for where nothing may stop because of it: the game reads what is on its C: drive. */
        fun turn(ctx: Context, game: Shortcut) = try { WineHome(ctx, game).turn() } catch (e: IOException) { Log.w("WineHome", "${game.name}: folder", e); Unit }

        /** What a new game consists of, or nothing when it has to stay where it is. */
        fun files(ctx: Context, program: File): List<File> {
            val all = WineLibrary.containers(ctx)
            if (!program.isFile || all.any { WineFiles.within(program, WineFiles.driveC(it)) }) return emptyList()   // what is on a C: drive only runs there
            val here = WineFiles.canonical(program)
            if (all.any { c -> WineLibrary.shortcuts(ctx, c).any { s -> WineFiles.program(s)?.let(WineFiles::canonical) == here } }) return emptyList()
            return listOfNotNull(WineRemoval.folder(ctx, here, null))
        }

        /** The same for a game of the library. */
        fun files(ctx: Context, game: Shortcut): List<File> {
            if (WineLaunch.isRunning(WineLibrary.key(game))) throw IOException("Quit the running game first.")
            val program = WineFiles.program(game)?.takeIf { it.isFile } ?: throw IOException("The game's files are not there.")
            if (WineLibrary.containers(ctx).any { WineFiles.within(program, WineFiles.driveC(it)) }) return emptyList()
            return listOfNotNull(WineRemoval.folder(ctx, game))
        }

        fun moved(ctx: Context, key: String, moved: GameFolders.Moved): Shortcut? {
            val program = WineFiles.program(WineLibrary.open(ctx, key) ?: return null) ?: return null
            // The folder was found by its real path; the entry may name it another way
            val now = moved.now(program).takeIf { it.isFile } ?: moved.now(WineFiles.canonical(program))
            WineLibrary.setProgram(ctx, key, now)?.let { Log.w("WineHome", "$key: $it"); return null }
            return WineLibrary.open(ctx, key)
        }

        fun settle(ctx: Context, key: String, progress: Progress): String? {
            if (WineLaunch.isRunning(key)) return "Quit the running game first."
            val game = WineLibrary.open(ctx, key) ?: return "This game is not in the library any more."
            progress.step("Moving the saves", -1)
            return WineLibrary.editing(game.container.id) {
                try { WineHome(ctx, game).settle(); "" } catch (e: IOException) {
                    Log.w("WineHome", "$key: settle", e)
                    "The saves could not be copied into the game's folder. They are where they were."
                }
            }.let { if (it == null) WineLibrary.BUSY else it.ifEmpty { null } }
        }
    }
}
