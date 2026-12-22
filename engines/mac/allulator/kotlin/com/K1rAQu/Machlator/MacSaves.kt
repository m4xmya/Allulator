package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.InputStream

/** Keeping, taking along and bringing back one game's saves ([SaveArchive]); what SavesUi does with windows of its own. */
internal class MacSaves(private val ctx: Context, private val e: GameEntry) {
    private val home get() = GameLibrary.savesDir(ctx, e.id)
    private val backups get() = SavesUi.backupDir(ctx, e.id)

    private fun info() = SaveArchive.Info(e.bundleId, e.name, e.version,
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")

    fun rows(): List<Setting> {
        val items = if (home.isDirectory) SaveArchive.collect(home) else emptyList()
        val old = SaveArchive.backups(backups)
        return listOfNotNull(
            if (items.isEmpty()) null else Setting.Task("saves_export", "Save a copy", "One file with everything the game has saved.", sizeText(items.sumOf { it.size }),
                pick = FilePick("Pick a folder for the copy", true)) { _, input, _ -> input.path?.let { export(File(it)) } ?: TaskResult.failed("Pick a folder.") },
            Setting.Task("saves_import", "Bring saves back", "From a copy made here. The saves of now are kept as an older version.",
                pick = FilePick("Pick a copy of the saves", false, listOf(".zip"))) { _, input, _ ->
                input.path?.let { path -> replace("this file") { File(path).inputStream() } } ?: TaskResult.failed("Pick a file.")
            },
            if (old.isEmpty()) null else Setting.Page("saves_old", "Older versions", "Kept each time saves are brought back.", "${old.size}") {
                listOf(SettingsSection(Topic.SAVES, "Older versions", SaveArchive.backups(backups).map { f -> oldRow(f) }))
            },
        )
    }

    private fun oldRow(f: File): Setting {
        val day = Regex("saves_(\\d{4})(\\d\\d)(\\d\\d)_(\\d\\d)(\\d\\d).*").matchEntire(f.name)?.groupValues?.let { "${it[1]}-${it[2]}-${it[3]} ${it[4]}:${it[5]}" } ?: f.name
        return Setting.Task("old ${f.name}", day, "Use these saves again.", sizeText(f.length()), confirm = "Go back to the saves of $day? The saves of now are kept as an older version.") { _, _, _ ->
            replace("this version") { f.inputStream() }
        }
    }

    fun export(dir: File): TaskResult {
        val out = MacFiles.free(dir, SaveArchive.defaultName(e.name).removeSuffix(".zip"), ".zip")
        val part = File(dir, out.name + ".part")
        return try {
            part.outputStream().use { SaveArchive.export(home, it, info()) }
            if (part.renameTo(out)) TaskResult.done("Saved as ${out.name}") else throw java.io.IOException("rename")
        } catch (x: Exception) {
            part.delete()
            TaskResult.failed("The copy could not be written. Is there free space, and can this folder be written to?")
        }
    }

    /** Checked whole before anything of now is touched. [open] is opened before the backup, which may push the oldest one out. */
    fun replace(what: String, open: () -> InputStream): TaskResult {
        if (GameRemoval.gameRunning(ctx)) return TaskResult.failed("Quit the running game first.")
        val staging = File(GameLibrary.dataDir(ctx, e.id), "saves_import")
        try {
            val m = open().use { SaveArchive.unpack(it, staging) }
            if (m.bundleId != e.bundleId && !m.gameTitle.equals(e.name, ignoreCase = true)) return TaskResult.failed("These saves are from ${m.gameTitle}, not from ${e.name}.")
            SaveArchive.backup(home, backups, info())
            val n = SaveArchive.replaceSaves(home, staging)
            SavesDocumentsProvider.notifyRoots(ctx)
            return TaskResult.done("Brought back ${filesText(n)}")
        } catch (x: SaveArchive.BadArchive) {
            StoreLog.i("MLR_STORE", "saves of ${e.id}: ${x.message}")
            // A zip of something else ends on its first name, one without our list at its end.
            val other = listOf("saves", "unsafe name").any { it in (x.message ?: "") }
            return TaskResult.failed(if (other) "There are no saves from Allulator's Mac games in $what." else "The saves in $what are damaged. Nothing was changed.")
        } catch (x: Exception) {
            StoreLog.i("MLR_STORE", "saves of ${e.id}: $x")
            return TaskResult.failed("The saves could not be brought back. The saves of now are still there.")
        } finally {
            SaveArchive.deleteTree(staging)
        }
    }
}
