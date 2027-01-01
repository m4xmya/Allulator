package com.allulator.retro

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.PhoneSearch
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * What a game saved by itself: one file of its own (PlayStation and the cartridges), the memory cards of all games (PlayStation 2), its
 * folders on the memory stick (PSP), its folder (PS Vita, Nintendo 3DS), its files on the memory card (GameCube).
 */
internal class Saves(private val ctx: Context, private val g: Game, private val home: File? = Home(ctx, g).folder) {
    /** In the game's own folder, or where all games of the console have theirs. What the core has at a place of this game alone is reached there: a way leads on from it. */
    val base: File get() = when (g.console) {
        Console.VITA -> Dirs.vitaDrives(ctx)
        Console.N3DS -> Dirs.n3dsTitles(ctx).parentFile!!
        else -> home?.let { File(it, GameFolders.SAVES) } ?: when (g.console) {
            Console.PS2 -> Dirs.ps2Cards(ctx)
            Console.PSP -> Dirs.pspSaves(ctx)
            Console.GAMECUBE -> Dirs.gcCard(ctx, GameCube.region(g.serial))
            else -> Dirs.saves(ctx, g.console)
        }
    }
    val card: File get() = File(base, if (home != null) CARD else "${g.id}.srm")
    /** The clock that some cartridges have. */
    val clock: File get() = File(base, if (home != null) CLOCK else "${g.id}.rtc")

    fun files(): List<File> = when (g.console) {
        Console.PS1, Console.N64, Console.DS, Console.GBC, Console.GBA -> listOf(card, clock).filter { it.isFile }
        Console.PS2 -> base.walkTopDown().filter { it.isFile }.toList()
        Console.PSP -> folders().flatMap { d -> d.walkTopDown().filter { it.isFile } }
        Console.VITA -> File(base, "$VITA/$vita").walkTopDown().filter { it.isFile }.toList()
        Console.N3DS -> title?.let { File(base, "title/$it/data").walkTopDown().filter { f -> f.isFile }.toList() }.orEmpty()
        Console.GAMECUBE -> if (g.serial.length < 6) emptyList() else base.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("${g.serial.drop(4)}-${g.serial.take(4)}-") }
    }

    /** "00040000/00055d00": where a Nintendo 3DS game saves. */
    val title: String? by lazy { if (g.console == Console.N3DS) Cartridges.title(File(g.path))?.let { "%016x".format(Locale.US, it) }?.let { "${it.take(8)}/${it.drop(8)}" } else null }

    /** The folder a PS Vita game saves in: mostly its number, but games of one series can share one. */
    val vita: String by lazy { File(g.path).parentFile?.let(VitaFiles::about)?.get("INSTALL_DIR_SAVEDATA")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: g.serial }

    /** A PSP game's folders begin with its number. */
    fun folders(): List<File> = if (g.serial.isEmpty()) emptyList() else
        base.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(g.serial.replace("-", ""), ignoreCase = true) }

    fun rows(): List<Setting> {
        val now = files()
        val shared = if (g.console == Console.PS2 && home == null) "The memory cards are the same for all PlayStation 2 games." else ""
        if (g.console == Console.N3DS && title == null) return emptyList()   // a packed game: only its core can read which one it is
        return listOfNotNull(
            if (now.isEmpty()) null else Setting.Task("saves_export", "Save a copy", shared, sizeText(now.sumOf { it.length() }),
                pick = FilePick("Pick a folder for the copy", true)) { _, input, _ -> input.path?.let { export(File(it)) } ?: TaskResult.failed("Pick a folder.") },
            importing(false, "A copy made here, or ${KINDS.getValue(g.console)}"),
            importing(true, "For example from another emulator"),
            older().takeIf { it.isNotEmpty() }?.let { all ->
                Setting.Page("saves_older", "Older saves", "", "${all.size}") {
                    listOf(com.allulator.core.SettingsSection(com.allulator.core.Topic.SAVES, "Older saves", older().map { f ->
                        val day = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(f.lastModified()))
                        Setting.Task("older ${f.name}", "Go back to $day", "", sizeText(f.length()), confirm = "Go back to the saves of $day? The saves of now are kept too.") { _, _, _ -> bring(f) }
                    }))
                }
            },
        )
    }

    /** The row in the game's settings, and the button on its sheet. */
    fun importing(folder: Boolean, note: String = ""): Setting.Task? = if (g.console == Console.N3DS && title == null) null else Setting.Task(
        if (folder) "saves_import_dir" else "saves_import", if (folder) "Find save in folder" else "Import save",
        if (folder && note.isEmpty()) "Looks through a folder and its subfolders" else note,
        confirm = if (folder || files().isEmpty()) null else "The saves that ${if (g.console == Console.PS2 && home == null) "all PlayStation 2 games have" else "this game has"} now go to Older saves.",
        pick = if (folder) FilePick("Pick a folder to search for saves", true) else FilePick("Pick the save", false, listOf(".zip") + CARDS.getValue(g.console)),
    ) { _, input, _ -> input.path?.let { bring(File(it)) } ?: TaskResult.failed("Nothing was picked.") }

    private val olderDir get() = home?.let { File(it, GameFolders.OLDER) } ?: Dirs.older(ctx)
    fun older(): List<File> = olderDir.listFiles().orEmpty().filter { it.name.startsWith(owner + "_") && it.name.endsWith(".zip") }.sortedByDescending { it.name }
    val owner get() = if (home != null) OWNER else if (g.console == Console.PS2) "ps2cards" else g.id

    private fun export(dir: File): TaskResult {
        val name = g.shown.replace(Regex("[\\\\/:*?\"<>|]+"), " ").trim().ifEmpty { g.id } + " saves"
        val out = generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$name.zip" else "$name $it.zip") }.first { !it.exists() }
        return runCatching { pack(files(), out) }.fold({ TaskResult.done("Saved as ${out.name}") }, { note("saves: $it"); TaskResult.failed("The copy could not be written. Is there free space, and can this folder be written to?") })
    }

    private fun pack(files: List<File>, to: File) {
        to.parentFile?.mkdirs()
        val part = File("${to.path}.part")
        try {
            ZipOutputStream(part.outputStream().buffered()).use { z ->
                for (f in files) {
                    z.putNextEntry(ZipEntry(f.relativeTo(base).path.replace('\\', '/').let { if (f == card) CARD else if (f == clock) CLOCK else it }).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(z) }
                }
            }
            part.takePlaceOf(to)
        } finally { part.delete() }
    }

    fun bring(from: File): TaskResult {
        if (RetroEnd.running(ctx)) return TaskResult.failed("Quit the running game first.")
        val chosen = try { choose(sources(from)) } catch (e: Unclear) { return TaskResult.failed("${e.message} Nothing was changed.") }
            catch (e: Exception) { note("saves from ${from.name}: $e"); return TaskResult.failed("This ${if (from.isDirectory) "folder" else "file"} could not be read. Nothing was changed.") }
        if (chosen.isEmpty()) return TaskResult.failed(if (g.console == Console.N64 && !card.isFile) "Start the game once, then import the save. Nothing was changed."
            else "There are no saves for this game in this ${if (from.isDirectory) "folder" else "file"}. Nothing was changed.")
        return try {
            val new = content(chosen)
            val now = files()
            if (now.isNotEmpty()) {
                pack(now, File(olderDir, "${owner}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.zip"))
                older().drop(KEEP).forEach(File::delete)
            }
            for ((path, data) in new) File(base, path).writeSafely(data)
            if (!from.isDirectory) GameFolders.putAway(ctx, Home(ctx, g).uid, listOf(from))
            TaskResult.done("The saves are there")
        } catch (e: IOException) {
            note("saves of ${g.id}: $e")
            TaskResult.failed("The saves could not be written. Is there free space?")
        }
    }

    /** One file that was picked, or is in what was picked. */
    private class Source(val path: String, val size: Long, val time: Long, val file: File?, val data: () -> ByteArray)
    private class Unclear(why: String) : Exception(why)

    private fun sources(from: File): List<Source> = when {
        from.isDirectory -> {
            val own = home?.canonicalFile
            val out = ArrayList<Source>()
            var seen = 0
            // A folder that is the save of a PS Vita game, under any name
            val top = if (g.console == Console.VITA && File(from, "sce_sys").isDirectory && vita !in from.absolutePath.replace('\\', '/').split('/')) vita else null
            for (f in from.walkTopDown().maxDepth(DEPTH).onEnter { d ->
                !java.nio.file.Files.isSymbolicLink(d.toPath()) &&
                    (own == null || d.canonicalFile != own) &&
                    !d.name.startsWith(".thumb", true) && !d.name.startsWith(".trash", true)
            }) {
                if (!f.isFile) continue
                if (++seen > MOST_FILES) break
                if (f.extension.equals("zip", ignoreCase = true) && f.length() in 22..MOST) {
                    runCatching { out += zipSources(f, nested = true) }
                } else if (f.length() in 1..MOST) {
                    val path = if (top == null) f.absolutePath else "$top/${f.relativeTo(from).path}"
                    if (fits(path, f.length())) out += Source(path, f.length(), f.lastModified(), f, f::readBytes)
                }
            }
            out
        }
        from.extension.equals("zip", ignoreCase = true) -> zipSources(from, nested = false)
        else -> listOf(Source(from.name, from.length(), from.lastModified(), from, from::readBytes))
    }.filter { it.size in 1..MOST && fits(it.path, it.size) }

    private fun zipSources(zip: File, nested: Boolean): List<Source> = ZipFile(zip).use { z ->
        // Read at once: the file is closed when they are needed
        val prefix = if (nested) "${zip.nameWithoutExtension}/" else ""
        z.entries().toList().filter { !it.isDirectory && it.size in 1..MOST && fits(prefix + it.name, it.size) }
            .map { e -> z.getInputStream(e).use { s -> s.readBytes() }.let { d -> Source(prefix + e.name, e.size, e.time, null) { d } } }
    }

    /** Whether a file can be a save of this console, by its name and size. */
    private fun fits(path: String, size: Long): Boolean {
        val ending = path.substringAfterLast('.').lowercase()
        return when (g.console) {
            Console.N64 -> N64_PARTS[ending]?.let { size <= it.second && card.isFile && card.length() == N64_CARD } ?: (name(path, size) != null)
            Console.GAMECUBE -> ending == "gci" && size > GCI_HEAD
            Console.DS -> ending == "dsv" || name(path, size) != null
            else -> name(path, size) != null
        }
    }

    /** What of [all] is this game's, each with its place below [base]. A folder of another emulator has the saves of all games: the name of the file says whose it is. */
    private fun choose(all: List<Source>): List<Pair<Source, String>> {
        val placed = all.mapNotNull { s -> place(s)?.let { s to it } }
        val one = g.console in ONE_FILE
        return placed.groupBy { (s, to) -> if (g.console == Console.N64) s.path.substringAfterLast('.').lowercase() else to }.values.map { same ->
            if (same.size == 1 || !one) return@map same.maxBy { it.first.time }
            fun called(test: (String, String) -> Boolean) = same.filter { (s, _) ->
                val parts = s.path.replace('\\', '/').split('/').filter(String::isNotEmpty)
                val labels = buildList {
                    parts.lastOrNull()?.let { add(it.substringBeforeLast('.')) }
                    val parent = parts.getOrNull(parts.lastIndex - 1)
                    if (parent != null) add(parent)
                    if (parent.equals("saves", true)) parts.getOrNull(parts.lastIndex - 2)?.let(::add)
                }
                labels.any { label -> names.any { test(label, it) } }
            }
            called { a, b -> PhoneSearch.plain(a) == PhoneSearch.plain(b) }.ifEmpty { called(PhoneSearch::sameGame) }.maxByOrNull { it.first.time }
                ?: throw Unclear("There are saves of several games here, and none has the name of this one. Use Import save and pick the right file.")
        }
    }

    private val names: List<String> get() = (g.files.map { it.nameWithoutExtension } + g.title + g.shown + g.files.map { Finder.title(it.name) }).distinct()

    private fun place(s: Source): String? = when (g.console) {
        Console.GAMECUBE -> s.data().let { d ->
            val head = String(d, 0, 6, Charsets.ISO_8859_1)
            if (head != g.serial) null else "${head.drop(4)}-${head.take(4)}-${String(d, 8, 32, Charsets.ISO_8859_1).substringBefore('\u0000').replace(Regex("[^A-Za-z0-9 ._-]"), "_")}.gci"
        }
        Console.N64 -> card.name
        Console.DS -> if (s.path.endsWith(".dsv", ignoreCase = true)) card.name else name(s.path, s.size)
        else -> name(s.path, s.size)
    }

    /** What is written, by its place. */
    private fun content(chosen: List<Pair<Source, String>>): Map<String, ByteArray> {
        // Its core keeps the four kinds of memory a cartridge can have in one file: a whole one first, then the single ones over it
        if (g.console == Console.N64) {
            fun ending(s: Source) = s.path.substringAfterLast('.').lowercase()
            val all = chosen.map { it.first }.sortedBy { ending(it) in N64_PARTS }
            val whole = all.firstOrNull { ending(it) !in N64_PARTS }?.data?.invoke() ?: card.readBytes()
            for (s in all) N64_PARTS[ending(s)]?.let { (at, _) -> s.data().copyInto(whole, at) }
            return mapOf(card.name to whole)
        }
        return chosen.associate { (s, to) ->
            val d = s.data()
            // Another emulator writes a note of its own behind the memory
            to to if (!s.path.endsWith(".dsv", ignoreCase = true)) d else String(d, Charsets.ISO_8859_1).indexOf(DSV_NOTE).let { if (it > 0) d.copyOf(it) else d }
        }
    }

    /** Where a file of saves goes, or null when it is none of this console. */
    fun name(path: String, size: Long): String? {
        val parts = path.replace('\\', '/').split('/')
        if (parts.any { it == ".." }) return null
        val file = parts.last()
        return when (g.console) {
            Console.PS1 -> card.name.takeIf { size == PS1_CARD && ".${file.substringAfterLast('.').lowercase()}" in CARDS.getValue(Console.PS1) }
            Console.PS2 -> file.takeIf { it.endsWith(".ps2", ignoreCase = true) && size >= PS2_CARD }?.let { if (it.startsWith("Mcd00")) it else "Mcd001.ps2" }
            Console.PSP -> parts.takeIf { it.size >= 2 && it[it.size - 2].startsWith(g.serial.replace("-", ""), ignoreCase = true) && g.serial.isNotEmpty() }?.let { "${it[it.size - 2]}/$file" }
            // Folders below it are kept. With sce_pfs beside them they are as the console has them: encrypted
            Console.VITA -> parts.indexOf(vita).takeIf { it >= 0 && it < parts.lastIndex && "sce_pfs" !in parts }?.let { "$VITA/" + parts.drop(it).joinToString("/") }
            Console.N64 -> card.name.takeIf { size == N64_CARD && file.endsWith(".srm", ignoreCase = true) }
            Console.DS, Console.GBC, Console.GBA -> when (file.substringAfterLast('.').lowercase()) { "srm", "sav" -> card.name.takeIf { size in 512..LARGEST_CARD }; "rtc" -> clock.name; else -> null }
            Console.N3DS -> title?.split('/')?.let { (high, low) ->
                parts.indices.firstOrNull { it + 3 < parts.size && parts[it].equals(high, true) && parts[it + 1].equals(low, true) && parts[it + 2] == "data" }?.let { "title/$high/$low/" + parts.drop(it + 2).joinToString("/") }
                    // The console's own save manager: "0x0055D Name of the game/name of the copy/files"
                    ?: parts.indexOfFirst { it.startsWith("0x%05X".format(Locale.US, low.toLong(16) shr 8), true) }.takeIf { it >= 0 && it + 2 < parts.size }?.let { "title/$high/$low/data/00000001/" + parts.drop(it + 2).joinToString("/") }
            }
            Console.GAMECUBE -> null   // each one tells inside whose it is
        }
    }

    companion object {
        /** The names in the game's own folder and in a copy. */
        const val CARD = "card.srm"
        const val CLOCK = "card.rtc"
        const val OWNER = "saves"
        private const val DEPTH = 12
        private const val MOST_FILES = 20_000
        /** The consoles whose games save in one file each. */
        val ONE_FILE = setOf(Console.PS1, Console.N64, Console.DS, Console.GBC, Console.GBA)
        const val KEEP = 5
        const val MOST = 256L shl 20
        const val PS1_CARD = 128 * 1024L
        const val PS2_CARD = 8L shl 20
        const val VITA = "ux0/user/00/savedata"
        const val N64_CARD = 0x48800L
        /** Where each kind begins in it, and how large it can be: EEPROM, the four controllers' memory, SRAM, flash memory. */
        val N64_PARTS = mapOf("eep" to (0 to 0x800), "mpk" to (0x800 to 0x20000), "sra" to (0x20800 to 0x8000), "fla" to (0x28800 to 0x20000))
        const val GCI_HEAD = 64
        const val DSV_NOTE = "|<--Snip above here"
        const val LARGEST_CARD = 64L shl 20
        val CARDS = mapOf(Console.PS1 to listOf(".srm", ".mcd", ".mcr", ".mc", ".bin"), Console.PS2 to listOf(".ps2"), Console.PSP to emptyList(), Console.VITA to emptyList(),
            Console.N64 to listOf(".srm", ".eep", ".sra", ".fla", ".mpk"), Console.DS to listOf(".sav", ".srm", ".dsv"), Console.N3DS to emptyList(), Console.GAMECUBE to listOf(".gci"),
            Console.GBC to listOf(".sav", ".srm"), Console.GBA to listOf(".sav", ".srm"))
        val KINDS = mapOf(Console.PS1 to "a memory card from another emulator (.mcd, .mcr, .srm)", Console.PS2 to "a memory card from another emulator (.ps2)",
            Console.PSP to "a .zip with the game's folders from PSP/SAVEDATA", Console.VITA to "a .zip with the game's folder from savedata, decrypted",
            Console.N64 to "a save from another emulator (.eep, .sra, .fla, .mpk, .srm)", Console.DS to "a save from another emulator (.sav, .dsv)", Console.GAMECUBE to "a save of this game as a .gci file",
            Console.N3DS to "a .zip with the game's folder from the memory card, title and all", Console.GBC to "a save from another emulator (.sav)", Console.GBA to "a save from another emulator (.sav)")
    }
}
