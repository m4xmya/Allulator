package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.EngineId
import com.allulator.core.GameFolders
import com.allulator.core.SaveMirror
import java.io.File
import java.io.IOException

/**
 * A game's things in its own folder on the phone ([GameFolders]). The runtime needs its home inside the app (links, permissions and names that
 * the phone's storage does not know), so the saves are there twice and [saves] keeps both the same. The shaders are only in the folder.
 */
internal class MacHome(private val ctx: Context, private val e: GameEntry) {
    val folder: File? = GameFolders.of(ctx, uid(e.id))?.takeIf { StoragePaths.missingVolume(it.path) == null }
    private val data = GameLibrary.dataDir(ctx, e.id)

    /** Before each start, and after the game. */
    fun turn() {
        val dir = folder ?: return
        saves()
        if (e.dataRoot.isNotEmpty() && File(e.dataRoot).absoluteFile == File(dir, GameFolders.GAME).absoluteFile)
            GameFolders.bring(File(e.dataRoot, LogStorage.LOG_SUBDIR), File(dir, GameFolders.LOGS), dir)
        GameFolders.link(File(data, "shader_cache"), File(dir, GameFolders.SHADERS), dir)
    }

    /** What was played goes to the folder, and what the person put there comes in. */
    fun saves() {
        val dir = folder ?: return
        val home = GameLibrary.savesDir(ctx, e.id)
        val r = SaveMirror(File(dir, GameFolders.SAVES), File(data, "saves_mirror")) { GameFolders.older(dir, "saves") }.sync(
            if (home.isDirectory) SaveArchive.collect(home).associate { it.rel to it.file } else emptyMap(),
            { rel -> if (SaveArchive.isExcluded(rel) || SaveArchive.safeRelative(SaveArchive.PREFIX + rel) == null) null else File(home, rel) },
            { MacSaves(ctx, e).keep() == null })
        if (r.back > 0) SavesDocumentsProvider.notifyRoots(ctx)
    }

    companion object {
        fun uid(id: String) = "${EngineId.MACOS.key}:$id"

        /** [turn], for where nothing may stop because of it. The saves inside the app are what the game reads. */
        fun turn(ctx: Context, e: GameEntry) {
            try { MacHome(ctx, e).turn() } catch (x: IOException) { StoreLog.i("MLR_STORE", "folder of ${e.id}: $x") }
        }
    }
}
