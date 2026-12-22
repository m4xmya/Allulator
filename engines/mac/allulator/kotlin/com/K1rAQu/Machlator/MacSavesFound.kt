package com.K1rAQu.Machlator

import com.allulator.core.PhoneSearch
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/** Where a game keeps its saves, and which files and folders on the phone hold saves that belong exactly there. No Android classes. */
internal class MacSavesFound(private val e: GameEntry, private val home: File) {
    /** A folder in the game's home ([rel], "" = the home itself) with the saves in it. */
    class Place(val rel: String, val items: List<SaveArchive.Item>) {
        val size = items.sumOf { it.size }
        val last = items.maxOf { it.file.lastModified() }
    }

    /** Saves on the phone. [place]: the folder of the game's home a copied folder belongs to; null for an archive, which says so itself. */
    class Copy(val file: File, val place: String?, val files: Int, val size: Long, val time: Long, val version: String)

    private val now = SaveArchive.collect(home)

    /** One for each folder the game made for itself: below the system's own folders, as deep as all its files have in common. */
    fun places(): List<Place> = now.groupBy { item ->
        val dir = item.rel.substringBeforeLast('/', "")
        val own = ROOTS.firstOrNull { dir == it || dir.startsWith("$it/") }
        if (own == null) dir.substringBefore('/') else dir.split('/').take(own.count { it == '/' } + 2).joinToString("/")
    }.values.map { items ->
        val dirs = items.map { it.rel.substringBeforeLast('/', "").split('/') }
        val common = dirs.reduce { a, b -> a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first } }
        Place(common.joinToString("/"), items)
    }.sortedBy { it.rel }

    /** What [PhoneSearch] asks about every file and folder. */
    fun look(f: File): Copy? = runCatching { if (f.isDirectory) container(f) ?: folder(f) else archive(f) }.getOrNull()

    /** An archive made here, of this very game: its own list says so, whatever the file is called, and everything on that list is in it. */
    private fun archive(f: File): Copy? {
        if (!f.name.endsWith(".zip", true)) return null
        ZipFile(f).use { zip ->
            val entry = zip.getEntry(SaveArchive.MANIFEST)?.takeIf { it.size in 1..MANIFEST_MOST } ?: return null
            val m = zip.getInputStream(entry).use { SaveArchive.parseManifest(it.readBytes().toString(Charsets.UTF_8)) } ?: return null
            if (m.bundleId != e.bundleId || m.files.isEmpty()) return null
            if (m.files.any { SaveArchive.safeRelative(SaveArchive.PREFIX + it.rel) == null || zip.getEntry(SaveArchive.PREFIX + it.rel)?.size != it.size }) return null
            val made = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).parse(m.created)!!.time }.getOrDefault(f.lastModified())
            return Copy(f, null, m.files.size, f.length(), made, m.gameVersion)
        }
    }

    /**
     * A Mac keeps everything of a game from the App Store in a folder named after its bundle id, and "Data" in there is the
     * game's home: the same as the home here.
     */
    private fun container(f: File): Copy? {
        if (!f.name.equals(e.bundleId, true) || !File(f, "Data/Library").isDirectory) return null
        val items = saves(File(f, "Data"))?.filter { it.rel.startsWith("Library/") || it.rel.startsWith("Documents/") } ?: return null
        return copy(File(f, "Data"), "", items)
    }

    /**
     * A folder copied from a Mac: it has the game's name or bundle id, the game's home has a folder of the same name, and the two have
     * at least one file in the same place. Two such folders in the home: it can't be told which is meant.
     */
    private fun folder(f: File): Copy? {
        val name = PhoneSearch.plain(f.name)
        if (name.length < 2 || name !in names) return null
        val candidates = own.filter { PhoneSearch.plain(it.substringAfterLast('/')) == name }
        if (candidates.isEmpty()) return null
        val items = saves(f) ?: return null
        val there = items.mapTo(HashSet()) { shape(it.rel) }
        val fits = candidates.filter { c -> now.any { it.rel.startsWith("$c/") && shape(it.rel.substring(c.length + 1)) in there } }
        return fits.singleOrNull()?.let { copy(f, it, items) }
    }

    private val names = setOf(e.name, e.bundleId, File(e.appDir).name.removeSuffix(".app")).mapTo(HashSet()) { PhoneSearch.plain(it) }

    /** Every folder in the home that has saves somewhere below it, but the system's own. */
    private val own: Set<String> = now.flatMapTo(LinkedHashSet()) { item ->
        item.rel.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }
    } - ROOTS.toSet()

    private fun copy(f: File, place: String, items: List<SaveArchive.Item>): Copy? =
        if (items.isEmpty()) null else Copy(f, place, items.size, items.sumOf { it.size }, items.maxOf { it.file.lastModified() }, "")

    /** Numbers differ from one save to the next, and so does an account's folder. */
    private fun shape(rel: String) = rel.lowercase(Locale.ROOT).filterNot { it.isDigit() }

    /** The saves in [dir]; null when it is a program's folder or far too large for saves. */
    private fun saves(dir: File): List<SaveArchive.Item>? {
        var seen = 0
        for (f in dir.walkTopDown()) if (++seen > MOST_FILES || f.extension.lowercase(Locale.ROOT) in PROGRAM) return null
        return SaveArchive.collect(dir).takeIf { l -> l.sumOf { it.size } <= MOST_BYTES }
    }

    companion object {
        /** The folders of a Mac home that belong to no game. The longest first. */
        val ROOTS = listOf("Library/Application Support", "Library/Preferences", "Library/Containers", "Library/Group Containers", "Library/Saved Games", "Library",
            "Documents", "Saved Games")
        private val PROGRAM = setOf("app", "exe", "dll", "dylib", "pak", "assets", "bundle", "dmg", "apk", "so")
        private const val MOST_FILES = 20_000
        private const val MOST_BYTES = 8L shl 30
        private const val MANIFEST_MOST = 32L shl 20
    }
}
