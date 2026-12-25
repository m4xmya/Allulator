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
 * What a game saved by itself: its memory card (PlayStation), the memory cards of all games (PlayStation 2), its folders on the memory
 * stick (PSP), its folder (PS Vita).
 */
internal class Saves(private val ctx: Context, private val g: Game) {
    private val base: File get() = when (g.console) { Console.PS2 -> Dirs.ps2Cards(ctx); Console.VITA -> Dirs.vitaDrives(ctx); else -> Dirs.saves(ctx, g.console) }
    val card: File get() = File(base, "${g.id}.srm")

    fun files(): List<File> = when (g.console) {
        Console.PS1 -> listOf(card).filter { it.isFile }
        Console.PS2 -> base.walkTopDown().filter { it.isFile }.toList()
        Console.PSP -> folders().flatMap { d -> d.walkTopDown().filter { it.isFile } }
        Console.VITA -> File(base, "$VITA/$vita").walkTopDown().filter { it.isFile }.toList()
    }

    /** The folder a PS Vita game saves in: mostly its number, but games of one series can share one. */
    private val vita: String by lazy { File(g.path).parentFile?.let(VitaFiles::about)?.get("INSTALL_DIR_SAVEDATA")?.takeIf { it.matches(Regex("[A-Za-z0-9_-]+")) } ?: g.serial }

    /** A PSP game's folders begin with its number. */
    private fun folders(): List<File> = if (g.serial.isEmpty()) emptyList() else
        File(base, "PSP/SAVEDATA").listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(g.serial.replace("-", ""), ignoreCase = true) }

    fun rows(): List<Setting> {
        val now = files()
        val shared = if (g.console == Console.PS2) " The memory cards are the same for all PlayStation 2 games." else ""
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
                    z.putNextEntry(ZipEntry(f.relativeTo(base).path.replace('\\', '/').let { if (g.console == Console.PS1) "card.srm" else it }).apply { time = f.lastModified() })
                    f.inputStream().use { it.copyTo(z) }
                }
            }
            part.takePlaceOf(to)
        } finally { part.delete() }
    }

    fun bring(from: File): TaskResult {
        if (RetroEnd.running(ctx)) return TaskResult.failed("Quit the running game first.")
        val new = try { read(from) } catch (e: Exception) { note("saves from ${from.name}: $e"); return TaskResult.failed("This file could not be read. Nothing was changed.") }
        if (new.isEmpty()) return TaskResult.failed("There are no saves for this game in this file. Nothing was changed.")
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
        if (!from.extension.equals("zip", ignoreCase = true)) {
            val name = name(from.name, from.length()) ?: return emptyMap()
            return mapOf(name to from.readBytes())
        }
        return ZipFile(from).use { z ->
            z.entries().toList().filter { !it.isDirectory && it.size in 1..MOST }.mapNotNull { e -> name(e.name, e.size)?.let { it to z.getInputStream(e).use { s -> s.readBytes() } } }.toMap()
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
            Console.PSP -> parts.takeIf { it.size >= 2 && it[it.size - 2].startsWith(g.serial.replace("-", ""), ignoreCase = true) && g.serial.isNotEmpty() }?.let { "PSP/SAVEDATA/${it[it.size - 2]}/$file" }
            // Folders below it are kept. With sce_pfs beside them they are as the console has them: encrypted
            Console.VITA -> parts.indexOf(vita).takeIf { it >= 0 && it < parts.lastIndex && "sce_pfs" !in parts }?.let { "$VITA/" + parts.drop(it).joinToString("/") }
        }
    }

    private companion object {
        const val KEEP = 5
        const val MOST = 256L shl 20
        const val PS1_CARD = 128 * 1024L
        const val PS2_CARD = 8L shl 20
        const val VITA = "ux0/user/00/savedata"
        val CARDS = mapOf(Console.PS1 to listOf(".srm", ".mcd", ".mcr", ".mc", ".bin"), Console.PS2 to listOf(".ps2"), Console.PSP to emptyList(), Console.VITA to emptyList())
        val KINDS = mapOf(Console.PS1 to "a memory card from another emulator (.mcd, .mcr, .srm)", Console.PS2 to "a memory card from another emulator (.ps2)",
            Console.PSP to "a .zip with the game's folders from PSP/SAVEDATA", Console.VITA to "a .zip with the game's folder from savedata, decrypted")
    }
}
