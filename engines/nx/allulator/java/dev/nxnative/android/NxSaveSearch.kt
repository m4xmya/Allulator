package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.PhoneSearch
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * "Search for game saves": copies of one game's save on the phone and its memory cards. Only what is about this game for sure and can be read is offered:
 * Allulator's backups and exports, folders and .zip files named by the game's number, and the copies save managers of the console keep by the game's name.
 */
internal object NxSaveSearch {
    fun page(key: String) = Setting.Page("nx.save.search", "Search for game saves", "Copies of this game's save on the phone and its memory cards") { sections(it, key) }

    private fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val save = Folders.userSave(ctx, g)
        val out = mutableListOf(SettingsSection(Topic.SAVES, "The save the game uses now", listOf(now(ctx, save), NxSaves.backupRow(ctx, key, g, "Back up the save now"))))
        val own = NxSaves.backups(ctx, g)
        if (own.isNotEmpty()) out += SettingsSection(Topic.SAVES, "Allulator's backups", own.map { NxSaves.restoreRow(ctx, key, g, it) })
        if (!NxLibrary.mayRead(ctx, Environment.getExternalStorageDirectory()))
            return out + SettingsSection(Topic.SAVES, "Found on the phone", listOf(Setting.Info("nx.save.search.none", "The phone was not searched", NxLibrary.NO_ACCESS)))

        val look = Look(ctx, g, save)
        val r = NxSearch.find(ctx, "saves of $key|${save.path}", look::at)
        val pair = SaveStore.hasFiles(SaveStore.device(save))
        val rows = r.hits.filter { it.file.exists() }.sortedByDescending { it.changed }.map { row(ctx, key, g, it, pair && !it.device) }.toMutableList()
        NxSearch.cut("nx.save.search.cut", r, "put it into the Download folder, or use \"Import a save\"")?.let { rows += it }
        if (rows.isEmpty()) rows += Setting.Info(
            "nx.save.search.none", "Nothing was found",
            if (own.isEmpty()) "There is no other save of ${g.name} on this phone or its memory card." else "Besides the backups above, there is no other save of ${g.name} on this phone or its memory card.",
        )
        return out + SettingsSection(Topic.SAVES, "Found on the phone", rows)
    }

    private fun now(ctx: Context, save: File): Setting {
        val whose = NxPlayers.whose(ctx)?.let { " of $it" }.orEmpty()
        val parts = SaveStore.parts(save).values.mapNotNull { Size.of(it) }.filter { it.files > 0 }
        if (parts.isEmpty()) return Setting.Info("nx.save.now", "No save$whose yet", "The game makes one when you play, in ${NxSearch.where(ctx, save)}")
        return Setting.Info(
            "nx.save.now", "Save$whose",
            "In ${NxSearch.where(ctx, save)}. ${NxSaves.files(parts.sumOf { it.files })}, ${SaveStore.size(parts.sumOf { it.bytes })}. Last changed ${NxSearch.time(parts.maxOf { it.changed })}",
        )
    }

    private fun row(ctx: Context, key: String, g: Game, copy: Copy, half: Boolean): Setting {
        val f = copy.file
        val what = "${copy.kind} in ${NxSearch.where(ctx, f)}. ${NxSaves.files(copy.files)}, ${SaveStore.size(copy.bytes)}. From ${NxSearch.time(copy.changed)}"
        if (half) return Setting.Info("nx.save.found." + f.path, copy.title, "$what. It cannot be used, because this game keeps a second save next to its own and this copy does not have it.")
        return Setting.Task(
            "nx.save.found." + f.path, copy.title, what, danger = true,
            confirm = "The save of ${g.name} is replaced by this one. The save as it is now is backed up first. If that does not work, nothing is changed.",
        ) { c, _, p ->
            NxRows.alone(c, key) {
                p.step("Reading the save", -1)
                if (!f.exists()) TaskResult.failed("It is not there any more.") else if (copy.backup) NxSaves.restore(c, key, f) else NxSaves.importSave(c, key, f)
            }
        }
    }

    // ---- What is a save of this game ----

    /** @param backup made by Allulator and still with its list of files, which a restore checks */
    private class Copy(val file: File, val title: String, val kind: String, val files: Int, val bytes: Long, val changed: Long, val device: Boolean, val backup: Boolean = false)

    private class Size(val files: Int, val bytes: Long, val changed: Long, val zips: Int) {
        companion object {
            /** null for more than a save can be */
            fun of(dir: File): Size? {
                var files = 0
                var zips = 0
                var bytes = 0L
                var changed = 0L
                for (f in dir.walkTopDown()) {
                    if (!f.isFile) continue
                    bytes += f.length()
                    if (++files > SaveZip.MAX_FILES || bytes > SaveZip.MAX_BYTES) return null
                    if (f.name.endsWith(".zip", true)) zips++
                    changed = maxOf(changed, f.lastModified())
                }
                return Size(files, bytes, changed, zips)
            }
        }
    }

    private class Look(ctx: Context, g: Game, private val save: File) {
        private val id = g.titleId.uppercase()
        private val titles = setOfNotNull(g.name, GameNames.original(Prefs.gameNames(ctx), g.orderId(), g.name), Profile.of(id)?.name)
            .map { PhoneSearch.plain(it.replace(EDITION, "")) }.filter { it.length >= 4 }
        /** Longer titles that hold this one: "Subnautica: Below Zero" is not Subnautica */
        private val others = Profile.all().map { PhoneSearch.plain(it.name.replace(EDITION, "")) }.filter { o -> titles.any { it != o && it in o } }
        private val listed = listOf(SaveUi.backups(g), SaveUi.appBackups(ctx, g)).map { it.path }

        fun at(f: File): Copy? = try {
            if (f.isDirectory) folder(f) else if (f.name.endsWith(".zip", true)) zip(f) else null
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {   // a damaged zip, a name no path can have
            null
        }

        private fun numbered(name: String) = name.uppercase().contains(id)

        /** Named by the title. "Game 2" is another game than "Game", and "Game 2026-01-01" is not */
        private fun titled(name: String): Boolean {
            val n = PhoneSearch.plain(name)
            return others.none { it in n } && titles.any { t -> n.indexOf(t).let { it >= 0 && !SEQUEL.containsMatchIn(n.substring(it + t.length)) } }
        }

        /** The names of the folders above, the nearest first */
        private fun above(f: File) = generateSequence(f.parentFile) { it.parentFile }.take(7).map { it.name.lowercase() }.toList()

        /** The folder a save manager of the console keeps its games in, each with one folder or file for every copy */
        private fun manager(up: List<String>) = up.firstOrNull() == "jksv" || up.size > 1 && up[0] == "saves" && up[1] == "checkpoint"

        /** A PC game's save under the same title is no use here, so a title alone counts only among the console's things */
        private fun likely(f: File): Boolean {
            val up = above(f)
            if (up.isNotEmpty() && (titled(up[0]) || numbered(up[0])) && manager(up.drop(1))) return true
            if (manager(up)) return false
            val saves = up.any { "save" in it } || "save" in f.name.lowercase()
            val console = up.any { "switch" in it || "nintendo" in it }
            return saves && (numbered(f.name) || titled(f.name) && console || f.isFile && up.isNotEmpty() && numbered(up[0]))
        }

        private fun folder(f: File): Copy? {
            if (f.parentFile?.path in listed || f.name.endsWith(SaveStore.DEVICE_SUFFIX) || SaveStore.refuseSource(f, save) != null) return null
            val list = File(f.parentFile, f.name + SaveStore.MANIFEST)
            if (list.isFile) {
                val b = SaveStore.Backup(f, SaveStore.readManifest(list))
                if (!numbered(b.source) && !numbered(f.parentFile!!.name)) return null
                return Copy(f, NxSaves.time(b), "A backup made by Allulator", b.files, b.bytes, list.lastModified(), b.device, true)
            }
            if (!likely(f) || GAME.any { File(f, it).exists() || File(f, "base/$it").exists() } || SaveStore.list(f).isNotEmpty()) return null
            val size = Size.of(f) ?: return null
            if (size.files == size.zips) return null   // empty, or a folder of copies: those are looked at one by one
            val device = SaveStore.hasFiles(SaveStore.device(f)) || File(f, SaveStore.MAIN).isDirectory && File(f, SaveStore.DEVICE).isDirectory
            return Copy(f, if (numbered(f.name)) "Save folder" else f.name, "A folder", size.files, size.bytes, size.changed, device)
        }

        private fun zip(f: File): Copy? {
            val likely = likely(f)
            val named = likely || numbered(f.name)
            var files = 0
            var bytes = 0L
            var changed = 0L
            var saves = likely
            var source: String? = null   // of Allulator's list of files: a save it exported
            var device = false
            val roots = HashSet<String>()
            ZipFile(f).use { z ->
                for (e in z.entries()) {
                    val path = SaveZip.safeName(e.name)
                    if ('/' !in path && path.endsWith(SaveStore.MANIFEST)) {
                        if (source != null) return null
                        source = z.getInputStream(e).bufferedReader().useLines { l -> l.firstOrNull { it.startsWith("source\t") } }.orEmpty()
                    } else if (!e.isDirectory) {
                        val parts = path.split('/')
                        if (parts.any { it in GAME } || OTHER.any { path.endsWith(it, true) }) return null   // a game, a change to one, or prepared data
                        files++
                        bytes += maxOf(0, e.size)
                        changed = maxOf(changed, e.time)
                        if (files > SaveZip.MAX_FILES || bytes > SaveZip.MAX_BYTES) return null
                        val folders = parts.dropLast(1)
                        saves = saves || folders.any { "save" in it.lowercase() }
                        folders.indexOfFirst { it.equals(id, true) }.let { if (it >= 0) roots += folders.take(it + 1).joinToString("/") }
                        device = device || folders.getOrNull(1) == SaveStore.DEVICE || folders.firstOrNull()?.endsWith(SaveStore.DEVICE_SUFFIX) == true
                    }
                }
            }
            val from = source
            val mine = if (from != null) named || numbered(from) else saves && (named || roots.isNotEmpty()) && roots.size < 2
            if (!mine || files == 0 || !whole(f)) return null
            return Copy(f, f.name, if (from != null) "A save exported by Allulator" else "A .zip file", files, bytes, if (from != null) f.lastModified() else changed, device)
        }

        /** Reads the file to its end, or far enough: damage and a password show only then */
        private fun whole(f: File): Boolean = ZipInputStream(FileInputStream(f).buffered()).use { z ->
            val b = ByteArray(1 shl 16)
            var left = 64L shl 20
            while (left > 0 && z.nextEntry != null) {
                var n = z.read(b)
                while (n > 0) {
                    left -= n
                    n = if (left > 0) z.read(b) else 0
                }
            }
            true
        }
    }

    private val SEQUEL = Regex("^\\d{1,2}(\\D|$)")
    private val EDITION = Regex("\\W*Nintendo Switch 2 Edition.*", RegexOption.IGNORE_CASE)

    /** What lies in a game or in prepared data and never in a save */
    private val GAME = setOf("exefs", "romfs", "pack.tsv")
    private val OTHER = listOf(".nca", ".nsp", ".xci", ".nup", ".nx", ".nso", ".exe", ".dll", ".lib")
}
