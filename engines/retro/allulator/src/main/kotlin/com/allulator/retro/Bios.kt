package com.allulator.retro

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.io.RandomAccessFile

/** The consoles' own start programs. The PlayStation 2 needs one, the PlayStation has a free one in its core, the PSP needs none. */
internal object Bios {
    private const val MB = 1L shl 20

    /** What belongs to a PlayStation 2 BIOS and has its name. */
    private val BESIDE = listOf("rom1", "rom2", "erom", "nvm", "mec")

    fun ps2(ctx: Context): List<File> = Dirs.ps2Bios(ctx).listFiles().orEmpty().filter { it.isFile && isPs2(it) }.sortedBy { it.name }
    fun ps1(ctx: Context): List<File> = Dirs.system(ctx, Console.PS1).listFiles().orEmpty().filter { it.isFile && isPs1(it) }.sortedBy { it.name }

    /** Its table of files begins with RESET and has the version's file. */
    fun isPs2(f: File): Boolean = f.length() in 2 * MB..16 * MB && start(f, 512 * 1024).let { "RESET\u0000" in it && "ROMVER" in it }
    fun isPs1(f: File): Boolean = f.length() == 512 * 1024L && "Sony Computer Entertainment" in start(f, 512 * 1024)

    private fun start(f: File, size: Int): String = runCatching {
        RandomAccessFile(f, "r").use { r -> ByteArray(minOf(size.toLong(), r.length()).toInt()).also { r.readFully(it) }.toString(Charsets.ISO_8859_1) }
    }.getOrDefault("")

    /** What to do when the PlayStation 2 has none. */
    fun add(console: Console): Setting.Task = Setting.Task("bios_add_${console.key}", if (console == Console.PS2) "Add the BIOS" else "Add your own BIOS",
        if (console == Console.PS2) "PlayStation 2 games need the BIOS of a console. Copy it from your own one." else "Not needed: a free one is built in. A few games run better with the real one.",
        pick = FilePick("Pick the BIOS file", false, listOf(".bin", ".rom0"))) { ctx, input, _ ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        val fits = if (console == Console.PS2) isPs2(from) else isPs1(from)
        when {
            !fits && isPs1(from) -> TaskResult.failed("This is the BIOS of the first PlayStation. PlayStation 2 games need one of a PlayStation 2.")
            !fits && isPs2(from) -> TaskResult.failed("This is the BIOS of a PlayStation 2. The first PlayStation does not take it.")
            !fits -> TaskResult.failed("This file is not a BIOS that can be used.")
            else -> runCatching {
                val dir = if (console == Console.PS2) Dirs.ps2Bios(ctx) else Dirs.system(ctx, console)
                dir.mkdirs()
                from.copyTo(File(dir, from.nameWithoutExtension + ".bin"), overwrite = true)
                if (console == Console.PS2) for (end in BESIDE) File(from.parentFile, "${from.nameWithoutExtension}.$end").takeIf { it.isFile && it.length() <= 8 * MB }
                    ?.let { it.copyTo(File(dir, it.name), overwrite = true) }
            }.fold({ TaskResult.done("The BIOS was added") }, { note("bios: $it"); TaskResult.failed("The file could not be copied. Is there free space?") })
        }
    }

    fun rows(ctx: Context, console: Console): List<Setting> = when (console) {
        Console.PSP, Console.VITA -> emptyList()
        else -> listOf(add(console)) + (if (console == Console.PS2) ps2(ctx) else ps1(ctx)).map { f ->
            Setting.Task("bios_delete ${console.key} ${f.name}", "Delete ${f.name}", "", sizeText(f.length()), danger = true, confirm = "Delete this BIOS from Allulator? The file you picked stays where it is.") { _, _, _ ->
                if (f.delete()) TaskResult.done("Deleted") else TaskResult.failed("The file could not be deleted.")
            }
        }
    }
}
