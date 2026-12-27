package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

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
    fun importRow(ctx: Context, key: String, folder: Boolean) = Setting.Task(
        if (folder) "nx.save.import.dir" else "nx.save.import", if (folder) "Import save folder" else "Import save", "",
        confirm = if (hasSave(NxLibrary.of(ctx, key)?.let { Folders.userSave(ctx, it) })) "The save of this game is replaced by the one you picked. The save as it is now is backed up first." else null,
        pick = if (folder) FilePick("Pick the folder with the save", true) else FilePick("Pick the save", false, listOf(".zip")),
    ) { c, input, p ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Nothing was picked.")
        if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(c, key) {
            p.step("Reading the save", -1)
            importSave(c, key, from).also { if (it.ok) GameFolders.putAway(c, NxHome.uid(key), listOf(from, SaveStore.device(from))) }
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

    fun importSave(ctx: Context, key: String, from: File): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val save = Folders.userSave(ctx, g)
        val base = File(AppStorage.root(ctx), "save-import")
        val stage = File(base, SaveUi.stamp())
        try {
            if (from.isDirectory) {
                if (SaveStore.refuseSource(from, save) != null) return TaskResult.failed("This is the save folder the game uses already. Pick another one.")
                val dev = SaveStore.device(from)
                val size = measure(from) + if (dev.isDirectory) measure(dev) else 0
                if (size < 0 || size > SaveZip.MAX_BYTES) return TaskResult.failed("This folder is too large to be a save. Pick the folder with the save itself.")
                NxRows.noRoom(base, size + (64L shl 20))?.let { return it }
                SaveStore.copyTree(from, File(stage.apply { mkdirs() }, from.name))
                if (dev.isDirectory) SaveStore.copyTree(dev, File(stage, dev.name))
            } else try {
                FileInputStream(from).use { SaveZip.unpack(it, stage) }
            } catch (e: IOException) {
                return NxRows.failed("This file is not a save that can be read", e)
            }
            // an emulator's or a card's whole tree in one file: the save is the folder with the game's number
            val inside = if (from.isDirectory) emptyList() else stage.walkTopDown().filter { it.isDirectory && it.name.equals(g.titleId, true) }.toList()
            if (inside.size > 1) return TaskResult.failed("There is more than one save of this game in the file. Unpack it, then import the folder of the one you want.")
            val root = inside.firstOrNull() ?: SaveZip.importRoot(stage)
            File(root, META).delete()
            if (!hasSave(root)) return TaskResult.failed("No save was found in what you picked. Nothing was changed.")
            return restore(ctx, key, root)
        } finally {
            SaveStore.deleteTree(stage)
        }
    }

    /** What a save manager of the console adds to its copies */
    private const val META = ".nx_save_meta.bin"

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
