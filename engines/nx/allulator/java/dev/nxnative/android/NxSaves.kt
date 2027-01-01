package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

/** Saves: back up, restore, export and import, what SaveUi does behind dialogs. A restore always backs the current save up first. */
internal object NxSaves {
    /** One game's saves. The same rows in its own settings and in Allulator's */
    fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val save = Folders.userSave(ctx, g)
        val has = hasSave(save)
        val list = backups(ctx, g)
        val whose = NxPlayers.whose(ctx)
        val rows = mutableListOf<Setting>()
        rows += Setting.Info(
            "nx.save.where", if (whose == null) "Save" else "Save of $whose", when {
                Folders.goneSave(ctx, g) != null -> "The folder picked for it is gone: ${NxLibrary.place(save.path)}"
                !has -> "Nothing is saved yet"
                else -> "In " + NxLibrary.place(save.path)
            },
        )
        rows += backupRow(ctx, key, g, "Back up now")
        rows += Setting.Page("nx.save.restore", "Restore a backup", "", list.size.toString()) { c -> restorePage(c, key) }
        rows += NxSaveSearch.page(key)
        rows += Setting.Task("nx.save.export", "Export the save", "", pick = FilePick("Pick a folder for the save", true)) { c, input, p ->
            val to = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
            if (!NxLibrary.mayRead(c, to)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            NxRows.alone(c, key) {
                p.step("Exporting the save", -1)
                export(c, key, to)
            }
        }
        rows += importRow(ctx, key, false)
        rows += importRow(ctx, key, true)
        val home = NxHome.of(ctx, g.titleId)
        if (Prefs.folder(ctx, "save_" + g.titleId).let { it != null && (home == null || !SaveStore.same(File(it), NxHome.save(home, g.titleId))) }) rows += Setting.Task(
            "nx.save.own", "Use Allulator's own save folder", "The save in the folder that was picked stays there", confirm = "${g.name} then starts with the save in Allulator's own folder. The other one is not changed.",
        ) { c, _, _ ->
            NxRows.alone(c, key) {
                val id = NxLibrary.of(c, key).titleId
                Prefs.folder(c, "save_$id", NxHome.of(c, id)?.let { NxHome.save(it, id).path })
                TaskResult.done("${g.name} uses Allulator's own save folder now.")
            }
        }
        return listOf(SettingsSection(Topic.SAVES, "Saves", rows, if (whose == null) "" else "The saves of $whose, the player that games start with."))
    }

    fun backupRow(ctx: Context, key: String, g: Game, title: String) = Setting.Task(
        "nx.save.backup", title, backupNote(ctx, g), value = backups(ctx, g).firstOrNull { !it.beforeRestore() }?.let { time(it) } ?: "No backup yet",
    ) { c, _, p ->
        NxRows.alone(c, key) {
            p.step("Backing up the save", -1)
            backup(c, key, Users.defaultUid(c))
        }
    }

    fun section(ctx: Context): SettingsSection {
        val games = Game.load(ctx).filter { Profile.of(it.titleId) != null }
        if (games.isEmpty()) return SettingsSection(Topic.SAVES, "", NxSavesFolder.rows(ctx))   // a folder from before the app was installed anew can be picked first
        val all = Setting.Task("nx.saves.all", "Back up all saves", "A game that runs is left out") { c, _, p ->
            val l = Game.load(c)
            var done = 0
            val left = linkedSetOf<String>()
            for ((i, g) in l.withIndex()) for (u in Users.list(c)) {   // every player's
                if (p.cancelled()) break
                p.step("Backing up ${g.name}", 100 * i / l.size)
                if (!hasSave(Users.saveDir(Folders.save(c, g), u.uid))) continue
                val key = NxLibrary.key(g)
                if (NxRows.alone(c, key) { backup(c, key, u.uid) }.ok) done++ else left += g.name
            }
            when {
                left.isNotEmpty() -> TaskResult.failed("$done backed up. Not backed up: ${left.joinToString()}. Stop a running game first, and look at the free space.")
                done == 0 -> TaskResult.done("There is nothing to back up yet.")
                else -> TaskResult.done(if (done == 1) "1 save backed up." else "$done saves backed up.")
            }
        }
        val each = Setting.Page("nx.saves", "Saves of one game", "", games.size.toString()) { c ->
            listOf(SettingsSection(Topic.SAVES, "Games", Game.load(c).map { g ->
                val key = NxLibrary.key(g)
                Setting.Page("nx.save." + g.titleId, g.name, "", if (hasSave(Folders.userSave(c, g))) "" else "No save yet") { x -> sections(x, key) }
            }))
        }
        return SettingsSection(Topic.SAVES, "", listOf(all, each) + NxSavesFolder.rows(ctx))
    }

    private fun restorePage(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val list = backups(ctx, g)
        if (list.isEmpty()) return listOf(SettingsSection(Topic.SAVES, "Backups", listOf(Setting.Info("nx.save.none", "No backups yet", "Back up the save first."))))
        return listOf(SettingsSection(Topic.SAVES, "Backups", list.map { restoreRow(ctx, key, g, it) }))
    }

    fun restoreRow(ctx: Context, key: String, g: Game, b: SaveStore.Backup): Setting.Task {
        val dir = b.dir
        val whose = NxPlayers.whose(ctx)
        val from = NxPlayers.of(ctx, b)
        return Setting.Task(
            "nx.save.restore." + dir.path, time(b),
            (if (from == null) "" else "Save of $from. ") + "${files(b.files)}, ${SaveStore.size(b.bytes)}" + if (b.beforeRestore()) ". Made by itself before a restore" else "", danger = true,
            confirm = "The save of ${g.name}${if (whose == null) "" else " that belongs to $whose"} is replaced by the one from ${time(b)}${if (from == whose) "" else ", which belongs to $from"}. " +
                "The save as it is now is backed up first.",
        ) { c, _, p ->
            NxRows.alone(c, key) {
                p.step("Restoring the save", -1)
                restore(c, key, dir)
            }
        }
    }

    /** Both rows, here and in the game's own sheet. */
    fun importRow(ctx: Context, key: String, folder: Boolean) = if (folder) Setting.Task(
        "nx.save.import.dir", "Find save in folder", "Looks through a folder and its subfolders",
        pick = FilePick("Pick a folder to search for saves", true),
    ) { c, input, p ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Nothing was picked.")
        if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(c, key) { importFromFolder(c, key, from, p) }
    } else Setting.Task(
        "nx.save.import", "Import save", "",
        confirm = if (hasSave(NxLibrary.of(ctx, key)?.let { Folders.userSave(ctx, it) })) "The save of this game is replaced by the one you picked. The save as it is now is backed up first." else null,
        pick = FilePick("Pick the save", false, listOf(".zip")),
    ) { c, input, p ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Nothing was picked.")
        if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(c, key) {
            p.step("Reading the save", -1)
            importSave(c, key, from).also { if (it.ok) GameFolders.putAway(c, NxHome.uid(key), listOf(from)) }
        }
    }

    // ---- The work ----

    fun hasSave(save: File?): Boolean = save != null && SaveStore.parts(save).values.any { SaveStore.hasFiles(it) }

    fun time(b: SaveStore.Backup) = SaveStore.`when`(b.name).substringBefore(" (")

    fun files(n: Int) = if (n == 1) "1 file" else "$n files"

    private fun backupNote(ctx: Context, g: Game) =
        if (SaveUi.exports(ctx, g)) "In Allulator's own storage, which goes when the app is uninstalled. Export the save to keep a copy" else "Next to your games, where it stays when the app is uninstalled"

    fun backups(ctx: Context, g: Game): List<SaveStore.Backup> {
        val shared = SaveUi.backups(g)
        val own = SaveUi.appBackups(ctx, g)
        val l = mutableListOf<SaveStore.Backup>()
        if (Environment.isExternalStorageManager()) l += SaveStore.list(shared)
        if (!SaveStore.same(own, shared)) l += SaveStore.list(own)
        return l.sortedByDescending { it.name }
    }

    private fun backup(ctx: Context, key: String, uid: String): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val save = Users.saveDir(Folders.save(ctx, g), uid)
        if (!hasSave(save)) return TaskResult.failed("${g.name} has no save yet.")
        val b = SaveStore.backup(save, SaveUi.target(ctx, g), SaveUi.stamp())
        return TaskResult.done("Backed up: ${files(b.files)}, ${SaveStore.size(b.bytes)}.")
    }

    fun restore(ctx: Context, key: String, from: File): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val save = Folders.userSave(ctx, g)
        return try {
            val r = SaveStore.restore(from, save, SaveUi.target(ctx, g), SaveUi.stamp())
            TaskResult.done("The save is in place: ${files(r.now.files)}, ${SaveStore.size(r.now.bytes)}.")
        } catch (e: IOException) {
            NxRows.failed(if (SaveStore.pending(save)) "The save could not be replaced. It is put in order at the next start of the game" else "The save was not replaced, it is as it was", e)
        }
    }

    private fun export(ctx: Context, key: String, to: File): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val save = Folders.userSave(ctx, g)
        if (!hasSave(save)) return TaskResult.failed("${g.name} has no save yet.")
        if (!SaveZip.writable(to)) return TaskResult.failed("Allulator cannot write in this folder. Pick another one.")
        val b = SaveStore.backup(save, SaveUi.appBackups(ctx, g), SaveUi.stamp())
        NxRows.noRoom(to, b.bytes + (16L shl 20))?.let { return it }
        val out = PackZip.freeFile(to, SaveZip.zipName(g.titleId, b.name))
        try {
            FileOutputStream(out).use { o -> SaveZip.write(b.dir, o); o.fd.sync() }
            FileInputStream(out).use { i -> SaveZip.check(i, b.dir) }?.let { throw IOException(it) }
        } catch (e: IOException) {
            out.delete()
            throw e
        }
        return TaskResult.done("Saved as ${out.name}.")
    }

    /**
     * Scans [folder] and its subfolders for saves belonging to this game, never copying the whole folder blindly and never
     * modifying [folder]. Imports directly when one save is found, or opens a list to choose from when several are found.
     */
    fun importFromFolder(ctx: Context, key: String, folder: File, progress: Progress = Progress.None): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        if (!folder.isDirectory) return TaskResult.failed("Pick a folder.")
        val save = Folders.userSave(ctx, g)
        if (SaveStore.inside(folder, save) || SaveStore.inside(folder, SaveStore.device(save)))
            return TaskResult.failed("This is the save folder the game uses already. Pick another one.")
        progress.step("Looking in ${folder.name}", -1)
        val r = NxSaveSearch.findInFolder(ctx, g, folder, progress)
        if (progress.cancelled()) return TaskResult.failed("Stopped. Nothing was changed.")
        val pair = SaveStore.hasFiles(SaveStore.device(save))
        val usable = r.hits
            .filter { !pair || it.device }
            .sortedWith(compareByDescending<NxSaveSearch.Copy> { it.confidence }.thenByDescending { it.changed })
        if (usable.isEmpty()) return TaskResult.failed(when {
            r.hits.isNotEmpty() -> "A save of ${g.name} was found in ${folder.name}, but this game keeps a second save next to its own and that copy does not have it. Nothing was changed."
            !r.complete -> "No save for ${g.name} was found, and ${folder.name} is too big to search all of it. Pick a folder closer to the save."
            else -> "No save for ${g.name} was found in ${folder.name}. Nothing was changed."
        })
        if (usable.size == 1) {
            val hit = usable.single()
            progress.step("Importing the save", -1)
            val res = applyCopy(ctx, key, hit)
            return if (res.ok && !SaveStore.same(hit.file, folder)) TaskResult.done("${res.message} (${relativeLabel(folder, hit.file)})") else res
        }
        return TaskResult.open(Setting.Page("nx.save.in." + folder.path, "Saves in ${folder.name}") { c ->
            val current = NxLibrary.of(c, key) ?: return@Page emptyList()
            val has = hasSave(Folders.userSave(c, current))
            val items = usable.map { hit ->
                val label = relativeLabel(folder, hit.file)
                val note = "${hit.kind}. ${files(hit.files)}, ${SaveStore.size(hit.bytes)}. From ${NxSearch.time(hit.changed)}"
                Setting.Task(
                    "nx.save.pick." + hit.file.path, label, note, danger = has,
                    confirm = if (has) "The save of ${current.name} is replaced by this one. The save as it is now is backed up first. If that does not work, nothing is changed." else null,
                ) { x, _, p ->
                    NxRows.alone(x, key) {
                        p.step("Importing the save", -1)
                        if (!hit.file.exists()) TaskResult.failed("It is not there any more.") else applyCopy(x, key, hit)
                    }
                }
            }
            val note = if (r.complete) "Pick the save to copy into ${current.name}. The folder you searched is not changed." else "Not every subfolder could be searched. Pick a save below, or pick a closer folder."
            listOf(SettingsSection(Topic.SAVES, "Found in ${folder.name}", items, note))
        })
    }

    private fun applyCopy(ctx: Context, key: String, hit: NxSaveSearch.Copy): TaskResult =
        if (hit.backup) restore(ctx, key, hit.file) else importSave(ctx, key, hit.file, hit.deviceDir)

    private fun relativeLabel(root: File, file: File): String = runCatching {
        val rel = file.canonicalFile.relativeTo(root.canonicalFile).path.replace('\\', '/')
        rel.ifEmpty { file.name }
    }.getOrElse { file.name }

    fun importSave(ctx: Context, key: String, from: File, deviceDir: File? = null): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val save = Folders.userSave(ctx, g)
        val base = File(AppStorage.root(ctx), "save-import")
        val stage = File(base, SaveUi.stamp())
        try {
            val root = if (from.isDirectory) {
                if (SaveStore.refuseSource(from, save) != null) return TaskResult.failed("This is the save folder the game uses already. Pick another one.")
                val dev = deviceDir ?: SaveStore.device(from)
                val hasDev = dev.isDirectory && SaveStore.hasFiles(dev)
                val size = measure(from) + if (hasDev) measure(dev) else 0
                if (size < 0 || size > SaveZip.MAX_BYTES) return TaskResult.failed("This folder is too large to be a save. Pick a folder closer to the save.")
                NxRows.noRoom(base, size + (64L shl 20))?.let { return it }
                SaveStore.copyTree(from, File(stage.apply { mkdirs() }, from.name))
                if (hasDev) SaveStore.copyTree(dev, File(stage, from.name + SaveStore.DEVICE_SUFFIX))
                SaveZip.importRoot(stage)
            } else {
                try {
                    FileInputStream(from).use { SaveZip.unpack(it, stage) }
                } catch (e: IOException) {
                    return NxRows.failed("This file is not a save that can be read", e)
                }
                val (resolved, problem) = resolveZipStage(stage, NxSaveSearch.idsOf(g))
                if (problem != null) return TaskResult.failed(problem)
                resolved!!
            }
            File(root, META).delete()
            if (!hasSave(root)) return TaskResult.failed("No save was found in what you picked. Nothing was changed.")
            return restore(ctx, key, root)
        } finally {
            SaveStore.deleteTree(stage)
        }
    }

    /** Finds the save root inside an unpacked .zip (Allulator export, Ryujinx ExtraData0, emulator NAND/title-ID tree, or JKSV metadata). */
    private fun resolveZipStage(stage: File, ids: Set<String>): Pair<File?, String?> {
        // 1. Allulator exported zip with a top-level manifest
        val topManifests = stage.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(SaveStore.MANIFEST) }
        if (topManifests.size == 1) return SaveZip.importRoot(stage) to null

        // 2. Ryujinx ExtraData0 / ExtraData1 inside the zip
        val ryuAccount = ArrayList<File>()
        val ryuDevice = ArrayList<File>()
        for (d in stage.walkTopDown().filter { it.isDirectory }) {
            val extra = File(d, "ExtraData0").takeIf { it.isFile } ?: File(d, "ExtraData1").takeIf { it.isFile } ?: continue
            val m = NxSaveSearch.readRyujinxMeta(extra) ?: continue
            if (m.titleId !in ids || !m.isGameSave) continue
            val data = NxSaveSearch.ryujinxDataDir(d) ?: continue
            if (m.isAccount) ryuAccount += data else ryuDevice += data
        }
        if (ryuAccount.size > 1 || ryuAccount.isEmpty() && ryuDevice.size > 1)
            return null to "There is more than one save of this game in the file. Unpack it, then use Find save in folder."
        if (ryuAccount.size == 1) {
            val main = ryuAccount[0]
            if (ryuDevice.size == 1 && !SaveStore.device(main).exists()) SaveStore.copyTree(ryuDevice[0], SaveStore.device(main))
            return main to null
        }
        if (ryuDevice.size == 1) return ryuDevice[0] to null

        // 3. Title-ID directory inside the zip (emulator NAND or card tree)
        val rawIds = stage.walkTopDown().filter { it.isDirectory && it.name.uppercase(Locale.ROOT) in ids && SaveStore.list(it).isEmpty() }.toList()
        val leafIds = rawIds.filter { d -> rawIds.none { other -> other != d && other.toPath().startsWith(d.toPath()) } }
        if (leafIds.isNotEmpty()) {
            val (devDirs, userDirs) = leafIds.partition { it.parentFile?.name == NxSaveSearch.ZERO_UID }
            val chosen = when {
                userDirs.size > 1 -> return null to "There is more than one save of this game in the file. Unpack it, then use Find save in folder."
                userDirs.size == 1 -> userDirs[0].also { main ->
                    if (devDirs.size == 1 && !SaveStore.device(main).exists()) SaveStore.copyTree(devDirs[0], SaveStore.device(main))
                }
                devDirs.size > 1 -> return null to "There is more than one save of this game in the file. Unpack it, then use Find save in folder."
                else -> devDirs[0]
            }
            return chosen to null
        }

        // 4. JKSV .nx_save_meta.bin inside the zip
        val jksvDirs = stage.walkTopDown().filter { it.isFile && it.name.equals(META, true) }
            .mapNotNull { f -> NxSaveSearch.readJksvMeta(f)?.takeIf { it.titleId in ids && it.isGameSave }?.let { f.parentFile } }
            .distinct().toList()
        if (jksvDirs.size > 1) return null to "There is more than one save of this game in the file. Unpack it, then use Find save in folder."
        if (jksvDirs.size == 1) return jksvDirs[0] to null

        return SaveZip.importRoot(stage) to null
    }

    /** What a save manager of the console adds to its copies */
    private const val META = NxSaveSearch.META

    /** Bytes in a folder; far too many files count as endless */
    private fun measure(dir: File): Long {
        var files = 0
        var bytes = 0L
        for (f in dir.walkTopDown()) {
            if (++files > SaveZip.MAX_FILES || bytes > SaveZip.MAX_BYTES) return Long.MIN_VALUE / 2
            if (f.isFile) bytes += f.length()
        }
        return bytes
    }
}
