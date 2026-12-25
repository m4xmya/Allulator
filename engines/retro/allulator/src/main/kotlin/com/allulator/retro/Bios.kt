package com.allulator.retro

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.io.RandomAccessFile

/**
 * The consoles' own start programs. The PlayStation 2 needs one. The PlayStation, the DS and the Game Boys have free ones in their cores, and
 * can have the real ones. The others need none.
 */
internal object Bios {
    private const val KB = 1024L
    private const val MB = 1L shl 20

    /** What belongs to a PlayStation 2 BIOS and has its name. */
    private val BESIDE = listOf("rom1", "rom2", "erom", "nvm", "mec")

    fun ps2(ctx: Context): List<File> = Dirs.ps2Bios(ctx).listFiles().orEmpty().filter { it.isFile && isPs2(it) }.sortedBy { it.name }
    fun ps1(ctx: Context): List<File> = Dirs.system(ctx, Console.PS1).listFiles().orEmpty().filter { it.isFile && isPs1(it) }.sortedBy { it.name }

    /** Its table of files begins with RESET and has the version's file. */
    fun isPs2(f: File): Boolean = f.length() in 2 * MB..16 * MB && start(f, 512 * 1024).let { "RESET\u0000" in it && "ROMVER" in it }
    fun isPs1(f: File): Boolean = f.length() == 512 * KB && "Sony Computer Entertainment" in start(f, 512 * 1024)

    private fun start(f: File, size: Int): String = runCatching {
        RandomAccessFile(f, "r").use { r -> ByteArray(minOf(size.toLong(), r.length()).toInt()).also { r.readFully(it) }.toString(Charsets.ISO_8859_1) }
    }.getOrDefault("")

    // ---- Nintendo's: the core knows each file by its name, and here it is known by its size ----

    /** @param name what the core calls it, @param what for the person, @param sign what the person's file has in its name, where the size alone does not tell */
    private class Part(val name: String, val what: String, vararg val sizes: Long, val sign: String = "")

    private val PARTS = mapOf(
        Console.DS to listOf(Part("bios7.bin", "BIOS of the DS, first part", 16 * KB), Part("bios9.bin", "BIOS of the DS, second part", 4 * KB), Part(DS_FIRMWARE, "Firmware of the DS", 256 * KB, 512 * KB),
            Part("dsi_bios7.bin", "BIOS of the DSi, first part", 64 * KB, sign = "7"), Part("dsi_bios9.bin", "BIOS of the DSi, second part", 64 * KB, sign = "9"),
            Part(DSI_FIRMWARE, "Firmware of the DSi", 128 * KB), Part("dsi_nand.bin", "Memory of the DSi (NAND)", 0xF000000, 0xF000040, 0xF580000, 0xF580040)),
        Console.GBC to listOf(Part("gbc_bios.bin", "BIOS of the Game Boy Color", 2304), Part("gb_bios.bin", "BIOS of the Game Boy", 256)),
        Console.GBA to listOf(Part("gba_bios.bin", "BIOS of the Game Boy Advance", 16 * KB)),
    )
    private const val DS_FIRMWARE = "firmware.bin"
    private const val DSI_FIRMWARE = "dsi_firmware.bin"

    private fun part(console: Console, f: File): Part? = PARTS[console].orEmpty().filter { f.length() in it.sizes }.let { fit -> if (fit.size > 1) fit.firstOrNull { it.sign in f.name } else fit.firstOrNull() }
    private fun there(ctx: Context, console: Console): List<Part> = PARTS[console].orEmpty().filter { File(Dirs.system(ctx, console), it.name).isFile }

    /** What a DS game still needs, or empty. The DSi wants the BIOS of the plain DS too. */
    fun missing(ctx: Context, dsi: Boolean): List<String> = (PARTS.getValue(Console.DS) - there(ctx, Console.DS).toSet()).filter { it.name != DS_FIRMWARE && (dsi || !it.name.startsWith("dsi_")) }.map { it.what }

    /** The DS core wants to be told which of the files it finds is its firmware. */
    fun setting(ctx: Context, console: Console, key: String): String? = when {
        console != Console.DS -> null
        key == "melonds_firmware_nds_path" -> DS_FIRMWARE.takeIf { File(Dirs.system(ctx, console), it).isFile }
        key == "melonds_firmware_dsi_path" -> DSI_FIRMWARE.takeIf { File(Dirs.system(ctx, console), it).isFile }
        else -> null
    }

    // ---- the rows ----

    /** What to do when the PlayStation 2 has none. */
    fun add(console: Console): Setting.Task = Setting.Task("bios_add_${console.key}", if (console == Console.PS2) "Add the BIOS" else "Add your own BIOS", when (console) {
        Console.PS2 -> "PlayStation 2 games need the BIOS of a console. Copy it from your own one."
        Console.PS1 -> "Not needed: a free one is built in. A few games run better with the real one."
        Console.DS -> "Not needed: a free one is built in. Only games for the DSi alone need the files of real ones: the two BIOS files of the DS and of the DSi, and the DSi's firmware and memory (NAND). Add them one by one."
        else -> "Not needed: a free one is built in. With your own one the console shows its start screen."
    }, pick = FilePick("Pick the BIOS file", false, listOf(".bin", ".rom0", ".rom"))) { ctx, input, _ ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        if (console in PARTS) addPart(ctx, console, from) else addSony(ctx, console, from)
    }

    private fun addPart(ctx: Context, console: Console, from: File): TaskResult {
        val p = part(console, from) ?: return TaskResult.failed(if (PARTS.getValue(console).any { from.length() in it.sizes }) "The two BIOS files of a DSi look alike. Have a 7 or a 9 in the file's name." else NO_BIOS)
        return runCatching {
            val dir = Dirs.system(ctx, console).apply { mkdirs() }
            from.copyTo(File(dir, p.name), overwrite = true)
        }.fold({ TaskResult.done("Added: ${p.what}") }, { note("bios: $it"); TaskResult.failed(NOT_COPIED) })
    }

    private fun addSony(ctx: Context, console: Console, from: File): TaskResult {
        val fits = if (console == Console.PS2) isPs2(from) else isPs1(from)
        return when {
            !fits && isPs1(from) -> TaskResult.failed("This is the BIOS of the first PlayStation. PlayStation 2 games need one of a PlayStation 2.")
            !fits && isPs2(from) -> TaskResult.failed("This is the BIOS of a PlayStation 2. The first PlayStation does not take it.")
            !fits -> TaskResult.failed(NO_BIOS)
            else -> runCatching {
                val dir = if (console == Console.PS2) Dirs.ps2Bios(ctx) else Dirs.system(ctx, console)
                dir.mkdirs()
                from.copyTo(File(dir, from.nameWithoutExtension + ".bin"), overwrite = true)
                if (console == Console.PS2) for (end in BESIDE) File(from.parentFile, "${from.nameWithoutExtension}.$end").takeIf { it.isFile && it.length() <= 8 * MB }
                    ?.let { it.copyTo(File(dir, it.name), overwrite = true) }
            }.fold({ TaskResult.done("The BIOS was added") }, { note("bios: $it"); TaskResult.failed(NOT_COPIED) })
        }
    }

    private const val NO_BIOS = "This file is not a BIOS that can be used."
    private const val NOT_COPIED = "The file could not be copied. Is there free space?"

    fun rows(ctx: Context, console: Console): List<Setting> {
        val files = when (console) {
            Console.PS2 -> ps2(ctx).map { it to it.name }
            Console.PS1 -> ps1(ctx).map { it to it.name }
            in PARTS -> there(ctx, console).map { File(Dirs.system(ctx, console), it.name) to it.what }
            else -> return emptyList()
        }
        return listOf(add(console)) + files.map { (f, name) ->
            Setting.Task("bios_delete ${console.key} ${f.name}", "Delete $name", "", sizeText(f.length()), danger = true, confirm = "Delete this from Allulator? The file you picked stays where it is.") { _, _, _ ->
                if (f.delete()) TaskResult.done("Deleted") else TaskResult.failed("The file could not be deleted.")
            }
        }
    }
}
