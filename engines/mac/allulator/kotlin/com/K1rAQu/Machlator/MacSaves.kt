package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.PhoneSearch
import com.allulator.core.Progress
import com.allulator.core.SaveMatch
import com.allulator.core.SavePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.zip.ZipFile

/** Keeping, taking along and bringing back one game's saves ([SaveArchive]); what SavesUi does with windows of its own. */
internal class MacSaves(private val ctx: Context, private val e: GameEntry) {
    private val shown get() = MacPrefs.name(ctx, e)
    private val home get() = GameLibrary.savesDir(ctx, e.id)
    private val backups get() = SavesUi.backupDir(ctx, e.id)

    private fun info() = SaveArchive.Info(e.bundleId, e.name, e.version,
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")

    fun rows(): List<Setting> {
        val items = if (home.isDirectory) SaveArchive.collect(home) else emptyList()
        val old = SaveArchive.backups(backups)
        return listOfNotNull(
            if (items.isEmpty()) null else Setting.Task("saves_export", "Save a copy", "", sizeText(items.sumOf { it.size }),
                pick = FilePick("Pick a folder for the copy", true)) { _, input, _ -> input.path?.let { export(File(it)) } ?: TaskResult.failed("Pick a folder.") },
            importing(false), importing(true),
            Setting.Page("saves_search", "Search for game saves") { search() },
            if (old.isEmpty()) null else Setting.Page("saves_old", "Older saves", "", "${old.size}") {
                listOf(SettingsSection(Topic.SAVES, "Older saves", SaveArchive.backups(backups).map { f -> oldRow(f) }))
            },
        )
    }

    /** Both rows, here and in the game's own sheet. */
    fun importing(folder: Boolean): Setting.Task = if (folder) Setting.Task(
        "saves_import_dir", "Find save in folder", "Looks through a folder and its subfolders",
        pick = FilePick("Pick a folder to search for saves", true),
    ) { _, input, progress ->
        val from = input.path?.let(::File)
        if (from == null) TaskResult.failed("Pick a folder.") else takeFromFolder(from, progress)
    } else Setting.Task("saves_import", "Import save", "",
        confirm = if (home.isDirectory && SaveArchive.collect(home).isNotEmpty()) "Put these saves into $shown? The saves of now are kept in Older saves." else null,
        pick = FilePick("Pick the save", false)) { _, input, _ ->
        val from = input.path?.let(::File)
        if (from == null) TaskResult.failed("Pick a file.")
        else take(from).also { if (it.ok) GameFolders.putAway(ctx, MacHome.uid(e.id), listOf(from)) }
    }

    /** Scans [folder] and its subfolders for saves of this game, without copying unrelated files or modifying [folder]. */
    private fun takeFromFolder(folder: File, progress: Progress): TaskResult {
        if (!folder.isDirectory) return TaskResult.failed("Pick a folder.")
        if (GameRemoval.gameRunning(ctx)) return TaskResult.failed("Quit the running game first.")
        progress.step("Looking in ${folder.name}", -1)
        val finder = MacSavesFound(e, home)
        val now = if (home.isDirectory) SaveArchive.collect(home) else emptyList()
        val nowRels = now.map { it.rel }
        val own = GameFolders.of(ctx, MacHome.uid(e.id))?.canonicalFile

        fun skip(d: File): Boolean = Files.isSymbolicLink(d.toPath()) || d.canonicalFile == own || d.name.endsWith(".app", true)
        fun matchZip(f: File): MacSavesFound.Copy? {
            if (!f.isFile || !f.name.endsWith(".zip", true) || f.length() !in 22L..(512L shl 20)) return null
            finder.look(f)?.let { return it }
            val entries = runCatching {
                ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory }.take(500).map { it.name.replace('\\', '/').trimStart('/') }.filter { !SaveArchive.isExcluded(it) }.toList() }
            }.getOrNull() ?: return null
            if (entries.isEmpty()) return null
            val placed = SaveMatch.place(entries, nowRels, MacSavesFound.ROOTS)?.filterValues { SaveArchive.safeRelative(SaveArchive.PREFIX + it) != null }
            return if (!placed.isNullOrEmpty()) MacSavesFound.Copy(f, "", placed.size, f.length(), f.lastModified(), "") else null
        }

        val scan = { f: File ->
            when {
                progress.cancelled() -> null
                f.isDirectory -> if (skip(f)) null else finder.look(f)
                else -> matchZip(f)
            }
        }
        val direct = scan(folder)
        val r = if (direct != null) PhoneSearch.Result(listOf(direct), true) else PhoneSearch.find(
            roots = listOf(folder), limit = 40, timeMs = 30_000L, maxDepth = 14,
            enter = { !progress.cancelled() && !skip(it) },
            look = scan,
        )
        if (progress.cancelled()) return TaskResult.failed("Stopped. Nothing was changed.")
        val hits = pruneAncestors(r.hits.filter { it.file.exists() }).sortedByDescending { it.time }

        if (hits.size == 1) {
            progress.step("Putting the saves in place", -1)
            return applyCopy(hits.single())
        }
        if (hits.size > 1) {
            val has = now.isNotEmpty()
            return TaskResult.open(Setting.Page("mac.save.in.${folder.path}", "Saves in ${folder.name}") {
                val items = hits.map { c ->
                    val label = runCatching { c.file.canonicalFile.relativeTo(folder.canonicalFile).path.replace('\\', '/') }.getOrDefault(c.file.name).ifEmpty { c.file.name }
                    val what = if (c.file.isFile) "A .zip file" else "A folder"
                    val detail = "$what, ${filesText(c.files)}. From ${MacSearch.day(c.time)}"
                    Setting.Task(
                        "mac.save.pick.${c.file.path}", label, detail, sizeText(c.size), danger = has,
                        confirm = if (has) "Put these saves into $shown? The present saves are backed up first." else null,
                    ) { _, _, _ -> applyCopy(c) }
                }
                listOf(SettingsSection(Topic.SAVES, "Found in ${folder.name}", items, "Pick the save to copy into $shown. The folder you searched is not changed."))
            })
        }

        // Fallback: look for matching save files in subfolders via SaveMatch (which scopes to the matched folder only)
        if (now.isNotEmpty()) {
            val picked = LinkedHashMap<String, File>()
            var bytes = 0L
            for (f in folder.walkTopDown().maxDepth(12).onEnter { !skip(it) }) {
                if (!f.isFile) continue
                val rel = folder.name + "/" + f.relativeTo(folder).path.replace('\\', '/')
                if (SaveArchive.isExcluded(rel)) continue
                bytes += f.length()
                if (picked.size >= 5_000 || bytes > (2L shl 30)) break
                picked[rel] = f
            }
            val places = SaveMatch.place(picked.keys, nowRels, MacSavesFound.ROOTS)?.filterValues { SaveArchive.safeRelative(SaveArchive.PREFIX + it) != null }
            if (!places.isNullOrEmpty()) return put("this folder") { staging ->
                for (i in now) i.file.copyTo(File(staging, i.rel).also { it.parentFile?.mkdirs() }, true).setLastModified(i.file.lastModified())
                for ((p, rel) in places) picked.getValue(p).let { f -> f.copyTo(File(staging, rel).also { it.parentFile?.mkdirs() }, true).setLastModified(f.lastModified()) }
                null
            }
        }
        return TaskResult.failed(when {
            now.isEmpty() -> "No save for $shown was found in ${folder.name}. Start the game and save in it once, so that Allulator knows where its saves belong, then try again."
            !r.complete -> "No save for $shown was found, and ${folder.name} is too big to search all of it. Pick a folder closer to the save."
            else -> "No save for $shown was found in ${folder.name}. Nothing was changed."
        })
    }

    private fun pruneAncestors(hits: List<MacSavesFound.Copy>): List<MacSavesFound.Copy> {
        if (hits.size < 2) return hits
        val paths = hits.map { c -> runCatching { c.file.canonicalPath }.getOrElse { c.file.absolutePath } }
        return hits.filterIndexed { i, c ->
            if (!c.file.isDirectory) true else paths.indices.none { j -> j != i && paths[j].startsWith(paths[i] + File.separator) }
        }
    }

    private fun applyCopy(c: MacSavesFound.Copy): TaskResult = when {
        c.file.isFile && c.place == null -> replace("this file") { c.file.inputStream() }
        c.file.isFile -> take(c.file)
        c.place != null -> bring(c.file, c.place)
        else -> take(c.file)
    }

    /** A copy made here says what belongs where. For others the game's own saves tell it. */
    private fun take(from: File): TaskResult {
        val what = if (from.isDirectory) "this folder" else "this file"
        if (from.isFile && from.name.endsWith(".zip", true) && runCatching { ZipFile(from).use { it.getEntry(SaveArchive.MANIFEST) } }.getOrNull() != null)
            return replace(what) { from.inputStream() }
        MacSavesFound(e, home).look(from)?.let { c -> if (c.place != null) return bring(c.file, c.place) }
        val temp = File(GameLibrary.dataDir(ctx, e.id), "saves_picked")
        try {
            SaveArchive.deleteTree(temp)
            temp.mkdirs()
            val picked = SavePick.read(from, temp).filterKeys { !SaveArchive.isExcluded(it) }
            if (picked.isEmpty()) return TaskResult.failed("There are no saves in $what.")
            val now = if (home.isDirectory) SaveArchive.collect(home) else emptyList()
            val places = SaveMatch.place(picked.keys, now.map { it.rel }, MacSavesFound.ROOTS)?.filterValues { SaveArchive.safeRelative(SaveArchive.PREFIX + it) != null }
            if (places.isNullOrEmpty()) return TaskResult.failed(if (now.isEmpty()) "Start the game and save in it once, so that Allulator knows where its saves belong. Then try again."
                else "There are no saves of $shown in $what.")
            return put(what) { staging ->
                for (i in now) i.file.copyTo(File(staging, i.rel).also { it.parentFile?.mkdirs() }, true).setLastModified(i.file.lastModified())
                for ((p, rel) in places) picked.getValue(p).let { f -> f.copyTo(File(staging, rel).also { it.parentFile?.mkdirs() }, true).setLastModified(f.lastModified()) }
                null
            }
        } catch (x: IOException) {
            StoreLog.i("MLR_STORE", "saves of ${e.id} from $from: $x")
            return TaskResult.failed("The saves in $what can't be read. Nothing was changed.")
        } finally {
            SaveArchive.deleteTree(temp)
        }
    }

    private fun oldRow(f: File): Setting {
        val day = Regex("saves_(\\d{4})(\\d\\d)(\\d\\d)_(\\d\\d)(\\d\\d).*").matchEntire(f.name)?.groupValues
            ?.let { "${it[1]}-${it[2]}-${it[3]} ${it[4]}:${it[5]}" } ?: f.name
        return Setting.Task("old ${f.name}", "Go back to $day", "", sizeText(f.length()),
            confirm = "Go back to the saves of $day? The saves of now are kept as an older version.") { _, _, _ ->
            replace("this version") { f.inputStream() }
        }
    }

    // ---- the search ----

    private fun search(): List<SettingsSection> {
        val found = MacSavesFound(e, home)
        val places = found.places()
        val r = MacSearch.find("saves ${e.id}", found::look)
        return listOf(
            SettingsSection(Topic.SAVES, "Where they are now", places.take(PLACES).map { p ->
                Setting.Info("place ${p.rel}", p.rel.ifEmpty { "The game's home folder" },
                    "${sizeText(p.size)} in ${filesText(p.items.size)}. Last changed ${MacSearch.day(p.last)}.")
            } + listOfNotNull(
                if (places.isEmpty()) Setting.Info("place_none", "This game has saved nothing yet",
                    "Start it once. A folder copied from a Mac can only be placed when the game has made its own.") else null,
                if (places.size > PLACES) Setting.Info("place_more", "And ${places.size - PLACES} more folders", "All of them are in a copy or a backup.") else null,
                if (places.isEmpty()) null else Setting.Task("saves_backup", "Back up the saves now",
                    "Kept under Older saves, with the ${SaveArchive.KEEP_BACKUPS} newest.") { _, _, _ ->
                    if (GameRemoval.gameRunning(ctx)) TaskResult.failed("Quit the running game first.")
                    else keep()?.let { TaskResult.failed(it) } ?: TaskResult.done("Backed up")
                },
            )),
            SettingsSection(Topic.SAVES, "Found on this phone", r.hits.filter { it.file.exists() }.map { row(it) } +
                MacSearch.rest("saves_search", r, "No other saves of this game were found")),
        )
    }

    private fun row(c: MacSavesFound.Copy): Setting {
        val day = MacSearch.day(c.time)
        val what = if (c.place == null) "A copy made by Allulator" + (if (c.version.isEmpty()) "" else " with version ${c.version} of the game") else "A folder from a Mac"
        return Setting.Task("found ${c.file.path}", "Use the saves of $day", "$what, ${filesText(c.files)}. In ${c.file.path}", sizeText(c.size), danger = true,
            confirm = "Put these saves into $shown? The present saves are backed up first.") { _, _, _ ->
            if (c.place == null) replace("this file") { c.file.inputStream() } else bring(c.file, c.place)
        }
    }

    /** The files of [from] take the place of everything in [place] of the game's home; saves elsewhere in it stay. */
    private fun bring(from: File, place: String): TaskResult = put("this folder") { staging ->
        fun take(item: SaveArchive.Item, rel: String) =
            item.file.copyTo(File(staging, rel).also { it.parentFile?.mkdirs() }, true).setLastModified(item.file.lastModified())
        if (place.isNotEmpty()) for (i in SaveArchive.collect(home)) if (!i.rel.startsWith("$place/")) take(i, i.rel)
        val new = SaveArchive.collect(from).filter { place.isNotEmpty() || it.rel.startsWith("Library/") || it.rel.startsWith("Documents/") }
        for (i in new) take(i, if (place.isEmpty()) i.rel else "$place/${i.rel}")
        if (new.isEmpty()) "There are no saves in this folder any more." else null
    }

    /** Backs up the present saves and reads the backup again. The reason when there is none in the end; null also when nothing is saved yet. */
    fun keep(): String? {
        val items = SaveArchive.collect(home).size
        if (items == 0) return null
        return try {
            val f = SaveArchive.backup(home, backups, info()) ?: throw java.io.IOException("no backup")
            val inIt = java.util.zip.ZipFile(f).use { it.size() }
            if (inIt != items + 1) throw java.io.IOException("$inIt entries for $items files")  // and the list of them
            null
        } catch (x: Exception) {
            StoreLog.i("MLR_STORE", "backup of ${e.id}: $x")
            "The present saves could not be backed up, so nothing was changed. Is there free space on the phone?"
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
    fun replace(what: String, open: () -> InputStream): TaskResult = put(what) { staging ->
        val m = open().use { SaveArchive.unpack(it, staging) }
        if (m.bundleId != e.bundleId && !m.gameTitle.equals(e.name, ignoreCase = true)) "These saves are from ${m.gameTitle}, not from $shown." else null
    }

    /** [stage] fills the folder it is given with everything the game's home is to have, or says why not. The saves of now are backed up, then replaced. */
    private fun put(what: String, stage: (File) -> String?): TaskResult {
        if (GameRemoval.gameRunning(ctx)) return TaskResult.failed("Quit the running game first.")
        val staging = File(GameLibrary.dataDir(ctx, e.id), "saves_import")
        try {
            SaveArchive.deleteTree(staging)
            (stage(staging) ?: keep())?.let { return TaskResult.failed(it) }
            val n = SaveArchive.replaceSaves(home, staging)
            SavesDocumentsProvider.notifyRoots(ctx)
            runCatching { MacHome(ctx, e).saves() }.onFailure { StoreLog.i("MLR_STORE", "folder of ${e.id}: $it") }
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

    private companion object {
        /** So many folders are named one by one. */
        const val PLACES = 12
    }
}
