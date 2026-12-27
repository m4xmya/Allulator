package dev.nxnative.android

import android.content.Context
import android.util.Log
import com.allulator.core.EngineId
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.Progress
import java.io.File
import java.io.IOException

/**
 * A game's things in its own folder on the phone ([GameFolders]): "saves" holds its save folder under the game's number, as every save folder has it, and "shaders" is
 * its prepared data. The engine reads both from anywhere, so there is no copy inside the app. Kept by the game's number, as saves and prepared data are.
 */
internal object NxHome {
    private const val KEY = "own_"

    @JvmStatic fun of(ctx: Context, titleId: String): File? = Prefs.folder(ctx, KEY + titleId)?.let(::File)

    @JvmStatic fun set(ctx: Context, titleId: String, folder: File?) = Prefs.folder(ctx, KEY + titleId, folder?.path)

    /** Where its prepared data belongs; null for a game without a folder */
    @JvmStatic fun shaders(ctx: Context, titleId: String): File? = of(ctx, titleId)?.let { File(it, GameFolders.SHADERS) }

    fun save(folder: File, titleId: String) = File(folder, GameFolders.SAVES + "/" + titleId)

    fun uid(key: String) = "${EngineId.SWITCH2.key}:$key"

    /** Prepared data that lay beside a game before it was moved: it comes along when the game is added */
    private var beside: Pair<File, File>? = null

    /** What a new game consists of. Nothing for one that is in the library, or that Allulator cannot see as a file */
    fun files(ctx: Context, f: File): List<File> {
        beside = null
        if (!f.exists() || PickedNup.`is`(ctx, f) || NxLibrary.at(ctx, f) != null || CopyPlan.inApp(AppStorage.root(ctx), f.path)) return emptyList()
        runCatching { Folders.find(ctx, null, f, Pack.playableIdOf(f)) }.getOrNull()?.let { beside = f to it.dir }
        return listOf(f)
    }

    /** The same for a game of the library. @throws IOException with the reason why it cannot be moved now */
    fun files(ctx: Context, g: Game): List<File> {
        val f = File(g.gameDir)
        if (SaveUi.gameRunning(ctx, g)) throw IOException("Quit the running game first.")
        if (NxPrepare.isFor(NxPrepare.running(ctx), g) || NxPrepare.waits(ctx, f) || NxPrepare.unfinished(f, g.titleId) != null) throw IOException("The game is being prepared. Wait until it is done.")
        return if (!f.exists() || PickedNup.`is`(ctx, f)) emptyList() else listOf(f)
    }

    /** A game that is added out of its folder. The preparation that starts with it already writes there. @return whether it had none before */
    @JvmStatic fun enter(ctx: Context, titleId: String, game: File): Boolean {
        val folder = GameFolders.around(game) ?: return false
        if (of(ctx, titleId) == folder) return false
        set(ctx, titleId, folder)
        beside?.takeIf { (f, _) -> game.path.endsWith(f.name) || game.name == GameFolders.GAME }?.let { (_, pack) -> quietly("prepared data") { shaders(folder, pack, titleId) } }
        beside = null
        return true
    }

    fun moved(ctx: Context, g: Game, moved: GameFolders.Moved): GameRef? {
        val dump = moved.now(File(g.gameDir))
        if (!dump.exists()) return null
        val old = SaveUi.backups(g)
        val new = NxLibrary.put(ctx, Game(g.titleId, g.name, dump.path, moved.now(File(g.packDir)).path, g.used), listOf(g.gameDir))
        val to = SaveUi.backups(new)
        if (old.isDirectory && !to.exists()) quietly("backups") { GameFolders.move(old, to); old.parentFile?.delete() }
        return NxLibrary.ref(ctx, new)
    }

    /** From now on the game uses [folder], and what it has moves there. @return what did not work */
    fun settle(ctx: Context, g: Game, folder: File, progress: Progress): String? {
        if (SaveUi.gameRunning(ctx, g)) return "Quit the running game first."
        val busy = NxPrepare.isFor(NxPrepare.running(ctx), g)
        try {
            saves(ctx, g, folder)
        } catch (e: IOException) {
            Log.w("nxnative", "saves of ${g.titleId} to $folder", e)
            return "The saves could not be moved into the game's folder. They are where they were."
        }
        set(ctx, g.titleId, folder)
        val target = File(folder, GameFolders.SHADERS)
        if (!busy && !GameList.samePath(g.packDir, target.path)) try {
            if (File(g.packDir, "pack.tsv").isFile) { progress.step("Moving the shaders", -1); shaders(folder, File(g.packDir), g.titleId, progress) }
            Folders.pickedPack(ctx, g.titleId, null)
            NxLibrary.usePack(ctx, File(g.gameDir), target)
        } catch (e: IOException) {
            Log.w("nxnative", "prepared data of ${g.titleId} to $folder", e)
            return "The shaders could not be moved into the game's folder. They are where they were."
        }
        return null
    }

    private fun shaders(folder: File, pack: File, titleId: String, progress: Progress = Progress.None) {
        val target = File(folder, GameFolders.SHADERS)
        if (GameList.samePath(pack.path, target.path)) return
        val there = runCatching { Pack.read(target) }.getOrNull()
        if (there != null && there.titleId == titleId && there.unfinishedModule() == null) return   // the game's own from before
        if (target.exists()) { if (GameFolders.empty(target)) GameFolders.wipe(target) else GameFolders.move(target, GameFolders.older(folder, GameFolders.SHADERS)) }
        GameFolders.move(pack, target, progress)
    }

    /** The save, and what belongs to it beside it: the console's own part, other players' */
    private fun saves(ctx: Context, g: Game, folder: File) {
        val now = Folders.save(ctx, g).absoluteFile
        val to = save(folder, g.titleId).absoluteFile
        to.parentFile!!.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("$it could not be made") }
        Folders.goneSave(ctx, g)?.let { throw IOException("$it is not there") }
        if (now != to) {
            val parts = now.parentFile?.listFiles().orEmpty().filter { it.name == now.name || it.name.startsWith(now.name + "_device") || it.name.startsWith(now.name + "_user_") }.filter { !GameFolders.empty(it) }
            val aside = if (parts.isNotEmpty() && to.parentFile!!.listFiles().orEmpty().any { it.name.startsWith(to.name) && !GameFolders.empty(it) }) GameFolders.older(folder, GameFolders.SAVES) else null
            for (p in parts) {
                val name = to.name + p.name.removePrefix(now.name)
                val at = File(aside ?: to.parentFile, name)
                if (at.isDirectory) GameFolders.wipe(at)   // empty, as the filter above says
                GameFolders.move(p, at)
            }
        }
        if (!to.isDirectory && !to.mkdirs()) throw IOException("$to could not be made")   // the list takes a chosen save folder that is not there for a lost one
        Prefs.folder(ctx, "save_" + g.titleId, to.path)
    }

    /** The log of the last run, and the last few before it, are in the folder too */
    fun keepLog(ctx: Context, titleId: String, files: List<File>) {
        val dir = of(ctx, titleId)?.let { File(it, GameFolders.LOGS) } ?: return
        quietly("log") {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("$dir could not be made")
            for (f in files) if (f.isFile) f.copyTo(File(dir, f.name), true)
            dir.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("$titleId-") }.sortedByDescending { it.lastModified() }.drop(LOGS).forEach { it.delete() }
        }
    }

    private const val LOGS = 10

    private fun quietly(what: String, work: () -> Unit) { try { work() } catch (e: IOException) { Log.w("nxnative", "own folder: $what", e) } }
}
