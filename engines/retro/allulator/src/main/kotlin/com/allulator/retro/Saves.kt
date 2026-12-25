package com.allulator.retro

import android.content.Context
import com.allulator.core.FilePick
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
internal class Saves(private val ctx: Context, private val g: Game) {
    private val base: File get() = when (g.console) { Console.PS2 -> Dirs.ps2Cards(ctx); Console.VITA -> Dirs.vitaDrives(ctx); Console.N3DS -> Dirs.n3dsTitles(ctx).parentFile!!
        Console.GAMECUBE -> Dirs.gcCard(ctx, GameCube.region(g.serial)); else -> Dirs.saves(ctx, g.console) }
    val card: File get() = File(base, "${g.id}.srm")
    /** The clock that some cartridges have. */
    private val clock: File get() = File(base, "${g.id}.rtc")

    fun files(): List<File> = when (g.console) {
        Console.PS1, Console.N64, Console.DS, Console.GBC, Console.GBA -> listOf(card, clock).filter { it.isFile }
        Console.PS2 -> base.walkTopDown().filter { it.isFile }.toList()
        Console.PSP -> folders().flatMap { d -> d.walkTopDown().filter { it.isFile } }
        Console.VITA -> File(base, "$VITA/$vita").walkTopDown().filter { it.isFile }.toList()
        Console.N3DS -> title?.let { File(base, "title/$it/data").walkTopDown().filter { f -> f.isFile }.toList() }.orEmpty()
        Console.GAMECUBE -> if (g.serial.length < 6) emptyList() else base.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("${g.serial.drop(4)}-${g.serial.take(4)}-") }
    }

    /** "00040000/00055d00": where a Nintendo 3DS game saves. */
    private val title: String? by lazy { if (g.console == Console.N3DS) Cartridges.title(File(g.path))?.let { "%016x".format(Locale.US, it) }?.let { "${it.take(8)}/${it.drop(8)}" } else null }

    /** The folder a PS Vita game saves in: mostly its number, but games of one series can share one. */
    private val vita: String by lazy { File(g.path).parentFile?.let(VitaFiles::about)?.get("INSTALL_DIR_SAVEDATA")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: g.serial }

    /** A PSP game's folders begin with its number. */
    private fun folders(): List<File> = if (g.serial.isEmpty()) emptyList() else
        File(base, "PSP/SAVEDATA").listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(g.serial.replace("-", ""), ignoreCase = true) }

    fun rows(): List<Setting> {
        val now = files()
        val shared = if (g.console == Console.PS2) " The memory cards are the same for all PlayStation 2 games." else ""
        if (g.console == Console.N3DS && title == null) return emptyList()   // a packed game: only its core can read which one it is
        return listOfNotNull(
            if (now.isEmpty()) null else Setting.Task("saves_export", "Save a copy", "One file with what the game has saved.$shared", sizeText(now.sumOf { it.length() }),
                pick = FilePick("Pick a folder for the copy", true)) { _, input, _ -> input.path?.let { export(File(it)) } ?: TaskResult.failed("Pick a folder.") },
            Setting.Task("saves_import", "Bring saves in", "A copy made here, or ${KINDS.getValue(g.console)}. The saves of now are kept in Older saves.",
                pick = FilePick("Pick the saves", false, listOf(".zip") + CARDS.getValue(g.console))) { _, input, _ -> input.path?.let { bring(File(it)) } ?: TaskResult.failed("Pick a file.") },
            older().takeIf { it.isNotEmpty() }?.let { all ->
                Setting.Page("saves_older", "Older saves", "Kept each time saves are brought in.", "${all.size}") {
                    listOf(com.allulator.core.SettingsSection(com.allulator.core.Topic.SAVES, "Older saves", older().map { f ->
                        val day = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(f.lastModified()))
                        Setting.Task("older ${f.name}", day, "Use these saves again.", sizeText(f.length()), confirm = "Go back to the saves of $day? The saves of now are kept too.") { _, _, _ -> bring(f) }
                    }))
                }
            },
        )
    }

    private fun older(): List<File> = Dirs.older(ctx).listFiles().orEmpty().filter { it.name.startsWith(owner + "_") && it.name.endsWith(".zip") }.sortedByDescending { it.name }
    private val owner get() = if (g.console == Console.PS2) "ps2cards" else g.id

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
                    z.putNextEntry(ZipEntry(f.relativeTo(base).path.replace('\\', '/').let { if (f == card) "card.srm" else if (f == clock) "card.rtc" else it }).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(z) }
                }
            }
            part.takePlaceOf(to)
        } finally { part.delete() }
    }

    fun bring(from: File): TaskResult {
        if (RetroEnd.running(ctx)) return TaskResult.failed("Quit the running game first.")
        val new = try { read(from) } catch (e: Exception) { note("saves from ${from.name}: $e"); return TaskResult.failed("This file could not be read. Nothing was changed.") }
        if (new.isEmpty()) return TaskResult.failed(if (g.console == Console.N64 && !card.isFile) "Start the game once, then bring the saves in. Nothing was changed." else "There are no saves for this game in this file. Nothing was changed.")
        return try {
            val now = files()
            if (now.isNotEmpty()) {
                pack(now, File(Dirs.older(ctx), "${owner}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.zip"))
                older().drop(KEEP).forEach(File::delete)
            }
            for ((path, data) in new) File(base, path).writeSafely(data)
            TaskResult.done("The saves are there")
        } catch (e: IOException) {
            note("saves of ${g.id}: $e")
            TaskResult.failed("The saves could not be written. Is there free space?")
        }
    }

    /** The files in [from] by their place below [base]. */
    private fun read(from: File): Map<String, ByteArray> {
        if (!from.extension.equals("zip", ignoreCase = true)) return if (from.length() > MOST) emptyMap() else listOfNotNull(take(from.name, from.length()) { from.readBytes() }).toMap()
        return ZipFile(from).use { z ->
            z.entries().toList().filter { !it.isDirectory && it.size in 1..MOST }.mapNotNull { e -> take(e.name, e.size) { z.getInputStream(e).use { s -> s.readBytes() } } }.toMap()
        }
    }

    /** One file as this console keeps it, or null when it is none of this game. */
    private fun take(path: String, size: Long, data: () -> ByteArray): Pair<String, ByteArray>? {
        val ending = path.substringAfterLast('.').lowercase()
        when (g.console) {
            // Its core keeps the four kinds of memory a cartridge can have in one file
            Console.N64 -> N64_PARTS[ending]?.let { (at, most) ->
                if (size > most || !card.isFile || card.length() != N64_CARD) return null
                return card.name to card.readBytes().also { data().copyInto(it, at) }
            }
            Console.GAMECUBE -> if (ending == "gci" && size > GCI_HEAD) return data().let { d ->
                val head = String(d, 0, 6, Charsets.ISO_8859_1)
                if (head != g.serial) null else "${head.drop(4)}-${head.take(4)}-${String(d, 8, 32, Charsets.ISO_8859_1).substringBefore('\u0000').replace(Regex("[^A-Za-z0-9 ._-]"), "_")}.gci" to d
            }
            // Another emulator writes a note of its own behind the memory
            Console.DS -> if (ending == "dsv") return data().let { d -> card.name to String(d, Charsets.ISO_8859_1).indexOf(DSV_NOTE).let { if (it > 0) d.copyOf(it) else d } }
            else -> Unit
        }
        return name(path, size)?.let { it to data() }
    }

    /** Where a file of saves goes, or null when it is none of this console. */
    fun name(path: String, size: Long): String? {
        val parts = path.replace('\\', '/').split('/')
        if (parts.any { it == ".." }) return null
        val file = parts.last()
        return when (g.console) {
            Console.PS1 -> card.name.takeIf { size == PS1_CARD && ".${file.substringAfterLast('.').lowercase()}" in CARDS.getValue(Console.PS1) }
            Console.PS2 -> file.takeIf { it.endsWith(".ps2", ignoreCase = true) && size >= PS2_CARD }?.let { if (it.startsWith("Mcd00")) it else "Mcd001.ps2" }
            Console.PSP -> parts.takeIf { it.size >= 2 && it[it.size - 2].startsWith(g.serial.replace("-", ""), ignoreCase = true) && g.serial.isNotEmpty() }?.let { "PSP/SAVEDATA/${it[it.size - 2]}/$file" }
            // Folders below it are kept. With sce_pfs beside them they are as the console has them: encrypted
            Console.VITA -> parts.indexOf(vita).takeIf { it >= 0 && it < parts.lastIndex && "sce_pfs" !in parts }?.let { "$VITA/" + parts.drop(it).joinToString("/") }
            Console.N64 -> card.name.takeIf { size == N64_CARD && file.endsWith(".srm", ignoreCase = true) }
            Console.DS, Console.GBC, Console.GBA -> when (file.substringAfterLast('.').lowercase()) { "srm", "sav" -> card.name.takeIf { size in 512..LARGEST_CARD }; "rtc" -> clock.name; else -> null }
            Console.N3DS -> title?.split('/')?.let { (high, low) ->
                parts.indices.firstOrNull { it + 3 < parts.size && parts[it].equals(high, true) && parts[it + 1].equals(low, true) && parts[it + 2] == "data" }?.let { "title/$high/$low/" + parts.drop(it + 2).joinToString("/") }
            }
            Console.GAMECUBE -> null   // each one tells inside whose it is
        }
    }

    private companion object {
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
