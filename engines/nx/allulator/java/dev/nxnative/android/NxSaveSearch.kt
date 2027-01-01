package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.PhoneSearch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * "Search for game saves" and "Find save in folder": finds copies of one Switch 2 game's save on the phone or inside a picked
 * folder and its subfolders. Recognises Allulator backups/exports, title-ID folders (including emulator NAND layouts and paired
 * device saves), Ryujinx ExtraData0 folders, console save-manager layouts and metadata (.nx_save_meta.bin), game-named folders,
 * and .zip archives.
 */
internal object NxSaveSearch {
    fun page(key: String) = Setting.Page("nx.save.search", "Search for game saves") { sections(it, key) }

    private fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val save = Folders.userSave(ctx, g)
        val out = mutableListOf(SettingsSection(Topic.SAVES, "The save the game uses now", listOf(now(ctx, save), NxSaves.backupRow(ctx, key, g, "Back up the save now"))))
        val own = NxSaves.backups(ctx, g)
        if (own.isNotEmpty()) out += SettingsSection(Topic.SAVES, "Allulator's backups", own.map { NxSaves.restoreRow(ctx, key, g, it) })
        if (!NxLibrary.mayRead(ctx, Environment.getExternalStorageDirectory()))
            return out + SettingsSection(Topic.SAVES, "Found on the phone", listOf(Setting.Info("nx.save.search.none", "The phone was not searched", NxLibrary.NO_ACCESS)))

        val look = Look(ctx, g, save, scoped = false)
        val r = NxSearch.find(ctx, "saves of $key|${save.path}", look::at)
        val pair = SaveStore.hasFiles(SaveStore.device(save))
        val rows = pruneAncestors(r.hits.filter { it.file.exists() })
            .sortedByDescending { it.changed }
            .map { row(ctx, key, g, it, pair && !it.device) }
            .toMutableList()
        NxSearch.cut("nx.save.search.cut", r, "put it into the Download folder, or use \"Import save\"")?.let { rows += it }
        if (rows.isEmpty()) rows += Setting.Info(
            "nx.save.search.none", "Nothing was found",
            if (own.isEmpty()) "There is no other save of ${g.name} on this phone or its memory card." else "Besides the backups above, there is no other save of ${g.name} on this phone or its memory card.",
        )
        return out + SettingsSection(Topic.SAVES, "Found on the phone", rows)
    }

    /** Scans [folder] and its subfolders for saves belonging to [g]. Never modifies [folder]. */
    fun findInFolder(ctx: Context, g: Game, folder: File, progress: Progress = Progress.None): PhoneSearch.Result<Copy> {
        val save = Folders.userSave(ctx, g)
        val look = Look(ctx, g, save, scoped = true, scopeRoot = folder)
        val closed = setOfNotNull(
            runCatching { File(g.gameDir).canonicalPath }.getOrNull(),
            runCatching { File(g.packDir).canonicalPath }.getOrNull(),
            runCatching { save.canonicalPath }.getOrNull(),
            runCatching { SaveStore.device(save).canonicalPath }.getOrNull(),
        )
        fun skipDir(d: File): Boolean {
            if (Files.isSymbolicLink(d.toPath())) return true
            val n = d.name.lowercase(Locale.ROOT)
            if (n.startsWith(".thumb") || n.startsWith(".trash") || n.endsWith("-work")) return true
            if (n == "exefs" || n == "romfs") return true
            if (File(d, "exefs").isDirectory || File(d, "romfs").isDirectory || File(d, "base/exefs").isDirectory || File(d, "base/romfs").isDirectory || File(d, "pack.tsv").isFile) return true
            val canon = runCatching { d.canonicalPath }.getOrNull()
            if (canon != null && canon in closed) return true
            if (SaveStore.inside(d, save) || SaveStore.inside(d, SaveStore.device(save))) return true
            // A verified backup or Ryujinx/JKSV save that explicitly belongs to another game need not be entered
            if (look.isOtherGameLeaf(d)) return true
            return false
        }

        // First check the picked folder itself: if it is a direct match (not a container of deeper saves), take it at once
        val direct = if (!skipDir(folder)) look.at(folder) else null
        if (direct != null) return PhoneSearch.Result(listOf(direct), true)

        val r = PhoneSearch.find(
            roots = listOf(folder),
            limit = 60,
            timeMs = 30_000L,
            maxDepth = 14,
            enter = { !progress.cancelled() && !skipDir(it) },
            look = { f -> if (progress.cancelled() || (f.isDirectory && skipDir(f))) null else look.at(f) },
        )
        val hits = pruneAncestors(r.hits.filter { it.file.exists() })
        if (hits.isNotEmpty() || progress.cancelled()) return PhoneSearch.Result(hits, r.complete)

        // Fallback when nothing matched by title ID, metadata, or game title: match folders holding files with the same paths as the game's existing save
        val byFiles = findByExistingFiles(folder, save, ::skipDir, look::otherTitleId, progress)
        return PhoneSearch.Result(byFiles, r.complete)
    }

    /** Relative paths of files in the game's current save, used only as a last resort when a folder has no ID or title. */
    private fun findByExistingFiles(
        folder: File,
        save: File,
        skipDir: (File) -> Boolean,
        otherTitleId: (String) -> Boolean,
        progress: Progress,
    ): List<Copy> {
        if (!save.isDirectory) return emptyList()
        val existing = save.walkTopDown().maxDepth(6)
            .filter { it.isFile && !it.name.startsWith(".") && !it.name.endsWith(SaveStore.LOCK_SUFFIX) }
            .map { it.relativeTo(save).path.replace('\\', '/') }
            .take(64).toList()
        if (existing.isEmpty()) return emptyList()
        val roots = PhoneSearch.roots().mapNotNull { runCatching { it.canonicalPath }.getOrNull() }.toSet()

        fun matchDir(d: File): Copy? {
            if (skipDir(d) || otherTitleId(d.name)) return null
            val canon = runCatching { d.canonicalPath }.getOrNull()
            if (canon != null && canon in roots) return null
            if (existing.none { File(d, it).isFile }) return null
            val size = Size.of(d, strictMedia = true) ?: return null
            if (size.files == 0 || size.files == size.zips) return null
            val device = SaveStore.hasFiles(SaveStore.device(d))
            return Copy(d, d.name, "A folder", size.files, size.bytes, size.changed, device, confidence = 1)
        }

        matchDir(folder)?.let { return listOf(it) }
        val r = PhoneSearch.find(
            roots = listOf(folder),
            limit = 20,
            timeMs = 10_000L,
            maxDepth = 10,
            enter = { !progress.cancelled() && !skipDir(it) && !otherTitleId(it.name) },
            look = { f -> if (progress.cancelled() || !f.isDirectory) null else matchDir(f) },
        )
        return pruneAncestors(r.hits)
    }

    /** If both an outer folder and a specific save inside it matched, keep only the specific save inside. */
    private fun pruneAncestors(hits: List<Copy>): List<Copy> {
        if (hits.size < 2) return hits
        val paths = hits.map { hit -> runCatching { hit.file.canonicalPath }.getOrElse { hit.file.absolutePath } }
        return hits.filterIndexed { i, hit ->
            if (!hit.file.isDirectory) true
            else paths.indices.none { j -> j != i && paths[j].startsWith(paths[i] + File.separator) }
        }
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
                if (!f.exists()) TaskResult.failed("It is not there any more.")
                else if (copy.backup) NxSaves.restore(c, key, f)
                else NxSaves.importSave(c, key, f, copy.deviceDir)
            }
        }
    }

    // ---- Title IDs and binary save metadata ----

    /** All 16-hex title IDs this game may store saves under (card, Switch 2 Edition program 1, base application). */
    internal fun idsOf(g: Game): Set<String> = linkedSetOf<String>().apply {
        add(g.titleId.uppercase(Locale.ROOT))
        val dump = File(g.gameDir)
        runCatching { Edition.program1(dump) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase(Locale.ROOT)) }
        NxLibrary.pack(File(g.packDir))?.application?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase(Locale.ROOT)) }
        runCatching { Pack.titleIdOf(dump) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { add(it.uppercase(Locale.ROOT)) }
    }

    internal class SaveMeta(val titleId: String, val saveType: Int) {
        val isAccount get() = saveType == TYPE_ACCOUNT
        val isDevice get() = saveType == TYPE_DEVICE
        val isGameSave get() = isAccount || isDevice
    }

    /** Reads Ryujinx/Horizon ExtraData0 / ExtraData1 (512 bytes: LE u64 titleId at 0x00, u8 saveDataType at 0x20). */
    internal fun readRyujinxMeta(bytes: ByteArray): SaveMeta? {
        if (bytes.size < 0x40) return null
        val id = readLeU64(bytes, 0x00)
        if (id == 0L) return null
        return SaveMeta("%016X".format(Locale.ROOT, id), bytes[0x20].toInt() and 0xff)
    }

    internal fun readRyujinxMeta(file: File): SaveMeta? {
        if (!file.isFile || file.length() !in 0x40L..0x400L) return null
        return runCatching {
            val buf = ByteArray(0x40)
            FileInputStream(file).use { if (readFully(it, buf) < 0x40) return null }
            readRyujinxMeta(buf)
        }.getOrNull()
    }

    /** Reads JKSV's .nx_save_meta.bin (magic "JKSV" at 0x00, LE u64 applicationId at 0x05, u8 save_type at 0x25). */
    internal fun readJksvMeta(bytes: ByteArray): SaveMeta? {
        if (bytes.size < 0x26) return null
        if (bytes[0] != 'J'.code.toByte() || bytes[1] != 'K'.code.toByte() || bytes[2] != 'S'.code.toByte() || bytes[3] != 'V'.code.toByte()) return null
        val id = readLeU64(bytes, 0x05)
        if (id == 0L) return null
        return SaveMeta("%016X".format(Locale.ROOT, id), bytes[0x25].toInt() and 0xff)
    }

    internal fun readJksvMeta(file: File): SaveMeta? {
        if (!file.isFile || file.length() !in 0x26L..0x400L) return null
        return runCatching {
            val buf = ByteArray(0x26)
            FileInputStream(file).use { if (readFully(it, buf) < 0x26) return null }
            readJksvMeta(buf)
        }.getOrNull()
    }

    private fun readFully(stream: java.io.InputStream, buf: ByteArray): Int {
        var got = 0
        while (got < buf.size) {
            val n = stream.read(buf, got, buf.size - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    private fun readLeU64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 0 until 8) v = v or ((b[off + i].toLong() and 0xffL) shl (i * 8))
        return v
    }

    /** Whether a directory name looks like a 32-hex Switch user UID (as in emulator NAND save trees). */
    internal fun isUidDir(name: String): Boolean =
        name.length == 32 && name.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    /** Pairs a Yuzu/Eden/Horizon user save (<uid>/<titleId>) with its sibling device save (000..000/<titleId>), if any. */
    internal fun findNandDeviceSibling(mainDir: File, ids: Set<String>): File? {
        val uidDir = mainDir.parentFile ?: return null
        if (!isUidDir(uidDir.name) || uidDir.name == ZERO_UID) return null
        val accountsDir = uidDir.parentFile ?: return null
        val zeroDir = File(accountsDir, ZERO_UID)
        if (!zeroDir.isDirectory) return null
        return zeroDir.listFiles()?.firstOrNull { it.isDirectory && it.name.uppercase(Locale.ROOT) in ids && SaveStore.hasFiles(it) }
    }

    /** Whether a 000..000/<titleId> device folder has a non-zero user save sibling for the same game. */
    internal fun hasNandAccountSibling(deviceDir: File, ids: Set<String>): Boolean {
        val uidDir = deviceDir.parentFile ?: return false
        if (uidDir.name != ZERO_UID) return false
        val accountsDir = uidDir.parentFile ?: return false
        return accountsDir.listFiles().orEmpty().any { other ->
            other.isDirectory && isUidDir(other.name) && other.name != ZERO_UID &&
                other.listFiles().orEmpty().any { it.isDirectory && it.name.uppercase(Locale.ROOT) in ids && SaveStore.hasFiles(it) }
        }
    }

    /** For a Ryujinx save directory (holding ExtraData0 and 0/), finds its data subdir (0/ or 1/). */
    internal fun ryujinxDataDir(dir: File): File? =
        File(dir, "0").takeIf { it.isDirectory && SaveStore.hasFiles(it) }
            ?: File(dir, "1").takeIf { it.isDirectory && SaveStore.hasFiles(it) }

    /** Finds a sibling Ryujinx save directory for the same game with the requested saveType (1 = Account, 3 = Device). */
    internal fun findRyujinxSibling(dir: File, ids: Set<String>, wantType: Int): File? {
        val parent = dir.parentFile ?: return null
        for (sib in parent.listFiles().orEmpty()) {
            if (!sib.isDirectory || sib == dir) continue
            val extra = File(sib, "ExtraData0").takeIf { it.isFile } ?: File(sib, "ExtraData1").takeIf { it.isFile } ?: continue
            val m = readRyujinxMeta(extra) ?: continue
            if (m.titleId in ids && m.saveType == wantType) ryujinxDataDir(sib)?.let { return it }
        }
        return null
    }

    // ---- What is a save of this game ----

    /** @param backup made by Allulator and still with its list of files, which a restore checks */
    internal class Copy(
        val file: File,
        val title: String,
        val kind: String,
        val files: Int,
        val bytes: Long,
        val changed: Long,
        val device: Boolean,
        val backup: Boolean = false,
        val deviceDir: File? = null,
        val confidence: Int = 2,
    )

    internal class Size(val files: Int, val bytes: Long, val changed: Long, val zips: Int) {
        companion object {
            /** null for more than a save can be, or when forbidden game/program files are inside */
            fun of(dir: File, strictMedia: Boolean = false): Size? {
                var files = 0
                var zips = 0
                var bytes = 0L
                var changed = 0L
                for (f in dir.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }) {
                    if (f != dir && f.isDirectory && f.name.lowercase(Locale.ROOT) in GAME) return null
                    if (!f.isFile) continue
                    val lower = f.name.lowercase(Locale.ROOT)
                    if (lower == "pack.tsv" || lower == ".allulator") return null
                    val ext = lower.substringAfterLast('.', "")
                    if (ext in OTHER) return null
                    if (strictMedia && ext in MEDIA) return null
                    if (lower == META) continue
                    bytes += f.length()
                    if (++files > SaveZip.MAX_FILES || bytes > SaveZip.MAX_BYTES) return null
                    if (lower.endsWith(".zip")) zips++
                    changed = maxOf(changed, f.lastModified())
                }
                return Size(files, bytes, changed, zips)
            }
        }
    }

    private class Look(
        ctx: Context,
        g: Game,
        private val save: File,
        private val scoped: Boolean,
        private val scopeRoot: File? = null,
    ) {
        private val ids = idsOf(g)
        private val titles = (setOfNotNull(
            g.name,
            GameNames.original(Prefs.gameNames(ctx), g.orderId(), g.name),
        ) + ids.mapNotNull { Profile.of(it)?.name })
            .map { PhoneSearch.plain(it.replace(EDITION, "")) }
            .filter { it.length >= 4 }
            .distinct()
        /** Longer titles that hold this one: "Subnautica: Below Zero" is not Subnautica */
        private val others = Profile.all().map { PhoneSearch.plain(it.name.replace(EDITION, "")) }.filter { o -> titles.any { it != o && it in o } }
        private val listed = if (scoped) emptyList() else listOf(SaveUi.backups(g), SaveUi.appBackups(ctx, g)).map { it.path }

        fun at(f: File): Copy? = try {
            if (f.isDirectory) folder(f) else if (f.name.endsWith(".zip", true)) zip(f) else null
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {   // a damaged zip, a name no path can have
            null
        }

        /** Whether [d] is unmistakably a verified backup or metadata-tagged save of ANOTHER game (so traversal need not enter it). */
        fun isOtherGameLeaf(d: File): Boolean {
            val mf = File(d.parentFile, d.name + SaveStore.MANIFEST)
            if (mf.isFile) {
                val b = runCatching { SaveStore.Backup(d, SaveStore.readManifest(mf)) }.getOrNull()
                if (b != null && !numbered(b.source) && !numbered(d.parentFile?.name.orEmpty())) return true
            }
            val extra = File(d, "ExtraData0").takeIf { it.isFile } ?: File(d, "ExtraData1").takeIf { it.isFile }
            if (extra != null) {
                val m = readRyujinxMeta(extra)
                if (m != null && m.titleId !in ids) return true
            }
            val jksv = File(d, META)
            if (jksv.isFile) {
                val m = readJksvMeta(jksv)
                if (m != null && m.titleId !in ids) return true
            }
            return false
        }

        private fun numbered(name: String): Boolean {
            val up = name.uppercase(Locale.ROOT)
            return ids.any { up.contains(it) }
        }

        /** True when [name] contains a 16-hex Switch title ID (01… or 04…) and none of ours. */
        fun otherTitleId(name: String): Boolean {
            val found = TITLE_ID_RE.findAll(name.uppercase(Locale.ROOT)).map { it.value }.toList()
            return found.isNotEmpty() && found.none { it in ids }
        }

        /** Named by the title. "Game 2" is another game than "Game", and "Game 2026-01-01" is not */
        private fun titled(name: String): Boolean {
            val n = PhoneSearch.plain(name)
            return others.none { it in n } && titles.any { t -> n.indexOf(t).let { it >= 0 && !SEQUEL.containsMatchIn(n.substring(it + t.length)) } }
        }

        /** The names of the folders above, the nearest first */
        private fun above(f: File) = generateSequence(f.parentFile) { it.parentFile }.take(7).map { it.name.lowercase(Locale.ROOT) }.toList()

        /** The folder a save manager of the console keeps its games in, each with one folder or file for every copy */
        private fun manager(up: List<String>) =
            up.firstOrNull() == "jksv" ||
                up.size > 1 && up[0] == "saves" && up[1] == "checkpoint" ||
                up.size > 1 && up[0] == "restore" && up[1] == "edizon" ||
                up.firstOrNull() == "edizon"

        /** A PC game's save under the same title is no use in a whole-phone search, so a title alone counts only among the console's things (or inside a folder the person picked) */
        private fun likely(f: File): Boolean {
            if (otherTitleId(f.name)) return false
            val up = above(f)
            if (up.isNotEmpty() && (titled(up[0]) || numbered(up[0])) && !otherTitleId(up[0]) && manager(up.drop(1))) return true
            if (manager(up)) return false
            if (scoped) {
                if (numbered(f.name) || titled(f.name)) return true
                if (f.isFile && up.isNotEmpty() && (numbered(up[0]) || titled(up[0])) && !otherTitleId(up[0])) return true
                return false
            }
            val saves = up.any { "save" in it } || "save" in f.name.lowercase(Locale.ROOT)
            val console = up.any { "switch" in it || "nintendo" in it }
            return saves && (numbered(f.name) || titled(f.name) && console || f.isFile && up.isNotEmpty() && numbered(up[0]))
        }

        /** Whether [dir] holds a deeper structured save tree (another titleId folder, backup manifests, Ryujinx/JKSV metadata, or an Allulator game folder). */
        private fun hasNestedStructure(dir: File): Boolean {
            var seen = 0
            val queue = ArrayDeque<Pair<File, Int>>()
            for (c in dir.listFiles().orEmpty()) queue.add(c to 1)
            while (queue.isNotEmpty() && seen < 300) {
                val (cur, depth) = queue.removeFirst()
                seen++
                val n = cur.name.lowercase(Locale.ROOT)
                if (cur.isFile) {
                    if (n.endsWith(SaveStore.MANIFEST) || n == ".allulator" || n == "pack.tsv") return true
                    if (depth >= 2 && (n == META || n == "extradata0" || n == "extradata1")) return true
                } else if (cur.isDirectory && !Files.isSymbolicLink(cur.toPath())) {
                    if (n in GAME || n in MANAGERS || numbered(cur.name)) return true
                    if (depth < 4) for (c in cur.listFiles().orEmpty()) queue.add(c to depth + 1)
                }
            }
            return false
        }

        private fun folder(f: File): Copy? {
            if (f.parentFile?.path in listed || f.name.endsWith(SaveStore.DEVICE_SUFFIX)) return null
            if (SaveStore.inside(f, save) || SaveStore.inside(f, SaveStore.device(save))) return null
            // A folder holding the active save itself (e.g. picking /sdcard/Games) must be descended into, never imported as a single save
            if (SaveStore.refuseSource(f, save) != null) return null

            // 1. Verified Allulator backup folder (with sibling .manifest.tsv)
            val list = File(f.parentFile, f.name + SaveStore.MANIFEST)
            if (list.isFile) {
                val b = SaveStore.Backup(f, SaveStore.readManifest(list))
                if (!numbered(b.source) && !numbered(f.parentFile?.name.orEmpty())) return null
                return Copy(f, NxSaves.time(b), "A backup made by Allulator", b.files, b.bytes, list.lastModified(), b.device, backup = true, confidence = 3)
            }

            // 2. Ryujinx save folder (ExtraData0 / ExtraData1 beside 0/ or 1/)
            val extra = File(f, "ExtraData0").takeIf { it.isFile } ?: File(f, "ExtraData1").takeIf { it.isFile }
            if (extra != null) {
                val m = readRyujinxMeta(extra) ?: return null
                if (m.titleId !in ids || !m.isGameSave) return null
                if (m.isDevice && findRyujinxSibling(f, ids, TYPE_ACCOUNT) != null) return null
                val data = ryujinxDataDir(f) ?: return null
                val size = Size.of(data) ?: return null
                if (size.files == 0) return null
                val dev = if (m.isAccount) findRyujinxSibling(f, ids, TYPE_DEVICE) else null
                return Copy(data, "Save folder", "A folder", size.files, size.bytes, size.changed, dev != null, deviceDir = dev, confidence = 3)
            }

            // 3. JKSV metadata (.nx_save_meta.bin) directly inside this folder
            val jksv = File(f, META)
            if (jksv.isFile) {
                val m = readJksvMeta(jksv)
                if (m != null) {
                    if (m.titleId !in ids || !m.isGameSave) return null
                    val size = Size.of(f) ?: return null
                    if (size.files == 0 || size.files == size.zips) return null
                    val dev = SaveStore.hasFiles(SaveStore.device(f))
                    return Copy(f, f.name, "A folder", size.files, size.bytes, size.changed, dev, confidence = 3)
                }
            }

            if (!likely(f) || GAME.any { File(f, it).exists() || File(f, "base/$it").exists() } || SaveStore.list(f).isNotEmpty()) return null
            if (hasNestedStructure(f)) return null

            val isIdMatch = numbered(f.name)
            // Yuzu/Eden/Horizon NAND device save (000..000/<titleId>): skip standalone when a user save sibling exists
            if (isIdMatch && hasNandAccountSibling(f, ids)) return null

            val size = Size.of(f, strictMedia = scoped && !isIdMatch) ?: return null
            if (size.files == 0 || size.files == size.zips) return null   // empty, or a folder of copies: those are looked at one by one
            val nandDev = if (isIdMatch) findNandDeviceSibling(f, ids) else null
            val device = nandDev != null || SaveStore.hasFiles(SaveStore.device(f)) || File(f, SaveStore.MAIN).isDirectory && File(f, SaveStore.DEVICE).isDirectory
            return Copy(
                f,
                if (isIdMatch) "Save folder" else f.name,
                "A folder",
                size.files,
                size.bytes,
                size.changed,
                device,
                deviceDir = nandDev,
                confidence = if (isIdMatch) 3 else 2,
            )
        }

        private fun zip(f: File): Copy? {
            if (f.length() < 22 || f.length() > SaveZip.MAX_BYTES) return null
            val likely = likely(f)
            val named = likely || numbered(f.name)
            var files = 0
            var bytes = 0L
            var changed = 0L
            var saves = likely
            var source: String? = null   // of Allulator's list of files: a save it exported
            var device = false
            var metaMatch = false
            var ryuMatch = false
            val roots = HashSet<String>()
            val accountRoots = HashSet<String>()
            ZipFile(f).use { z ->
                for (e in z.entries()) {
                    val path = SaveZip.safeName(e.name)
                    if ('/' !in path && path.endsWith(SaveStore.MANIFEST)) {
                        if (source != null) return null
                        source = z.getInputStream(e).bufferedReader().useLines { l -> l.firstOrNull { it.startsWith("source\t") } }.orEmpty()
                    } else if (!e.isDirectory) {
                        val parts = path.split('/')
                        val fileName = parts.last()
                        val lower = fileName.lowercase(Locale.ROOT)
                        if (parts.any { it.lowercase(Locale.ROOT) in GAME } || lower.substringAfterLast('.', "") in OTHER) return null   // a game, a change to one, or prepared data
                        if (lower == META && e.size in 0x26L..0x400L) {
                            val m = z.getInputStream(e).use { s -> ByteArray(0x26).let { b -> if (readFully(s, b) >= 0x26) readJksvMeta(b) else null } }
                            if (m != null) {
                                if (m.titleId !in ids || !m.isGameSave) return null
                                metaMatch = true
                            }
                        }
                        if ((lower == "extradata0" || lower == "extradata1") && e.size in 0x40L..0x400L) {
                            val m = z.getInputStream(e).use { s -> ByteArray(0x40).let { b -> if (readFully(s, b) >= 0x40) readRyujinxMeta(b) else null } }
                            if (m != null && m.titleId in ids && m.isGameSave) {
                                ryuMatch = true
                                if (m.isDevice) device = true
                            }
                        }
                        files++
                        bytes += maxOf(0, e.size)
                        changed = maxOf(changed, e.time)
                        if (files > SaveZip.MAX_FILES || bytes > SaveZip.MAX_BYTES) return null
                        val folders = parts.dropLast(1)
                        saves = saves || folders.any { "save" in it.lowercase(Locale.ROOT) }
                        val idx = folders.indexOfFirst { it.uppercase(Locale.ROOT) in ids }
                        if (idx >= 0) {
                            val rootPath = folders.take(idx + 1).joinToString("/")
                            roots += rootPath
                            val parentUid = folders.getOrNull(idx - 1)
                            if (parentUid == ZERO_UID) device = true else accountRoots += rootPath
                        }
                        device = device || folders.getOrNull(1) == SaveStore.DEVICE || folders.firstOrNull()?.endsWith(SaveStore.DEVICE_SUFFIX) == true
                    }
                }
            }
            val effectiveRoots = if (accountRoots.isNotEmpty()) accountRoots else roots
            val from = source
            val mine = when {
                from != null -> named || numbered(from)
                metaMatch || ryuMatch -> true
                scoped -> (named || effectiveRoots.isNotEmpty()) && effectiveRoots.size < 2
                else -> saves && (named || effectiveRoots.isNotEmpty()) && effectiveRoots.size < 2
            }
            if (!mine || files == 0 || !whole(f)) return null
            val conf = if (from != null || metaMatch || ryuMatch || effectiveRoots.isNotEmpty() || numbered(f.name)) 3 else 2
            return Copy(
                f,
                f.name,
                if (from != null) "A save exported by Allulator" else "A .zip file",
                files,
                bytes,
                if (from != null) f.lastModified() else changed,
                device,
                confidence = conf,
            )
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

    internal const val META = ".nx_save_meta.bin"
    internal const val ZERO_UID = "00000000000000000000000000000000"
    internal const val TYPE_ACCOUNT = 1
    internal const val TYPE_DEVICE = 3

    private val TITLE_ID_RE = Regex("(?<![0-9A-F])0[14][0-9A-F]{14}(?![0-9A-F])")
    private val SEQUEL = Regex("^\\d{1,2}(\\D|$)")
    private val EDITION = Regex("\\W*Nintendo Switch 2 Edition.*", RegexOption.IGNORE_CASE)
    private val MANAGERS = setOf("jksv", "checkpoint", "edizon")

    /** What lies in a game or in prepared data and never in a save */
    private val GAME = setOf("exefs", "romfs", "pack.tsv")
    private val OTHER = setOf("nca", "nsp", "xci", "nup", "nx", "nso", "exe", "dll", "lib", "so", "apk", "dmg")
    private val MEDIA = setOf("mp4", "mkv", "avi", "mov", "mp3", "flac", "pdf")
}
