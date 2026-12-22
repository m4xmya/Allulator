package com.winlator.cmod

import android.content.Context
import com.winlator.cmod.WineFiles.lower
import com.winlator.cmod.container.Container
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The libraries a program names in its file and cannot start without. Windows ends a program at once when one is missing, and all that
 * is seen of it here is a black screen: it is said before the start instead.
 */
internal object WineNeeds {
    private const val LARGEST_TABLE = 512

    fun words(missing: List<String>): String {
        val names = missing.take(3).joinToString(", ") + if (missing.size > 3) " and ${missing.size - 3} more" else ""
        return if (missing.size == 1) "A file that the game needs is missing from its folder: $names. Copy the whole game to the phone again from your own copy."
        else "Files that the game needs are missing from its folder: $names. Copy the whole game to the phone again from your own copy."
    }

    /** The libraries of [program] that are neither with the game nor part of Windows. Empty when that cannot be told. */
    fun missing(ctx: Context, container: Container, program: File): List<String> {
        val (wide, names) = try { imports(program) } catch (_: IOException) { null } ?: return emptyList()
        val folder = program.parentFile ?: return emptyList()
        val files = folder.listFiles() ?: return emptyList()
        // a manifest may name a folder beside the program
        val beside = files.mapTo(HashSet()) { lower(it.name) } + files.filter { it.isDirectory }.take(60).flatMap { d -> d.list().orEmpty().map(::lower) }
        val wanted = names.map(::lower).distinct().filter { it !in beside && !it.startsWith("api-ms-") && !it.startsWith("ext-ms-") }
        if (wanted.isEmpty()) return emptyList()
        val windows = windows(ctx, container, wide)
        if ("kernel32.dll" !in windows) return emptyList()   // not the list it should be
        return names.distinctBy(::lower).filter { lower(it) in wanted && lower(it) !in windows }
    }

    private fun windows(ctx: Context, container: Container, wide: Boolean): Set<String> {
        val c = File(WineFiles.driveC(container), "windows")
        val out = HashSet<String>()
        (File(c, if (wide) "system32" else "syswow64").takeIf { it.isDirectory } ?: File(c, "system32")).list()?.mapTo(out, ::lower)
        val root = ImageFs.find(ctx).rootDir
        val id = container.wineVersion.orEmpty()
        for (wine in listOf(File(root, "opt/$id"), File(ctx.filesDir, "contents/$id")))
            for (kind in if (wide) listOf("aarch64-windows", "x86_64-windows") else listOf("i386-windows")) File(wine, "lib/wine/$kind").list()?.mapTo(out, ::lower)
        return out
    }

    /** Whether the program is a 64-bit one, and the libraries in its import table. Null when the file is not one that has a table. */
    fun imports(program: File): Pair<Boolean, List<String>>? = RandomAccessFile(program, "r").use { f ->
        fun read(at: Long, n: Int): ByteBuffer? {
            if (at < 0 || at + n > f.length()) return null
            val b = ByteArray(n)
            f.seek(at)
            f.readFully(b)
            return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        }
        val pe = read(0, 64)?.takeIf { it.getShort(0).toInt() == 0x5a4d }?.getInt(0x3c)?.toLong() ?: return null
        val head = read(pe, 24)?.takeIf { it.getInt(0) == 0x4550 } ?: return null
        val sections = head.getShort(6).toInt() and 0xffff
        val size = head.getShort(20).toInt() and 0xffff
        val optional = read(pe + 24, size) ?: return null
        if (size < 2 || sections > 96) return null
        val wide = optional.getShort(0).toInt() == 0x20b
        val directory = (if (wide) 112 else 96) + 8
        if (size < directory + 8) return null
        val table = optional.getInt(directory).toLong() and 0xffffffffL
        if (table == 0L) return wide to emptyList()
        val map = read(pe + 24 + size, sections * 40) ?: return null
        fun offset(rva: Long): Long? = (0 until sections).firstNotNullOfOrNull { i ->
            fun word(o: Int) = map.getInt(i * 40 + o).toLong() and 0xffffffffL
            val start = word(12)
            if (rva >= start && rva < start + word(16)) rva - start + word(20) else null   // only what is really in the file
        }
        val names = ArrayList<String>()
        for (i in 0 until LARGEST_TABLE) {
            val entry = read((offset(table) ?: return null) + i * 20L, 20) ?: return null
            val name = entry.getInt(12).toLong() and 0xffffffffL
            if (name == 0L) return wide to names
            val at = offset(name) ?: return null
            val text = read(at, minOf(128L, f.length() - at).toInt()) ?: return null
            names += buildString { while (text.hasRemaining()) { val c = text.get().toInt() and 0xff; if (c == 0) break; append(c.toChar()) } }
        }
        null
    }
}
