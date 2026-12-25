package com.allulator.retro

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** A file as its bytes, from a drive or out of a .zip. */
internal interface Bytes : Closeable {
    /** @return null when they are not all there */
    fun at(from: Long, count: Int): ByteArray?
}

internal class FileBytes(file: File) : Bytes {
    private val f = RandomAccessFile(file, "r")
    override fun at(from: Long, count: Int): ByteArray? =
        if (from < 0 || from + count > f.length()) null else ByteArray(count).also { f.seek(from); f.readFully(it) }
    override fun close() = f.close()
}

/** What [e] of [zip] has in it. Unpacks no further than it is asked for. */
internal class PackedBytes(private val zip: ZipFile, e: ZipEntry) : Bytes {
    private val from: InputStream = zip.getInputStream(e)
    private var read = ByteArray(0)
    override fun at(from: Long, count: Int): ByteArray? {
        val end = from + count
        if (from < 0 || end > MOST) return null
        if (end > read.size) read += this.from.readNBytes((end - read.size).toInt())
        return if (end <= read.size) read.copyOfRange(from.toInt(), end.toInt()) else null
    }
    override fun close() = zip.close()   // and with it what it gave out
    private companion object { const val MOST = 64L shl 20 }
}

/** A cartridge's file in a .zip, as many people keep them. The game's own core gets it unpacked ([StartFile]). */
internal object Packed {
    private val ENDINGS = setOf("z64", "n64", "v64", "nds", "dsi", "ids", "3ds", "cci", "cxi", "3dsx", "gbc", "gb", "sgb", "gba")
    /** A larger one would be there twice, and each start would wait for it. */
    private const val LARGEST = 1L shl 30

    private fun games(z: ZipFile): List<ZipEntry> = z.entries().toList().filter { !it.isDirectory && ending(it) in ENDINGS && !it.name.substringAfterLast('/').startsWith(".") }
    private fun ending(e: ZipEntry) = e.name.substringAfterLast('.', "").lowercase()

    fun of(file: File): Identity? = ZipFile(file).use { z ->
        val all = games(z)
        val e = all.firstOrNull() ?: return null
        val what = Cartridges.of(PackedBytes(z, e), ending(e)) ?: return null
        val wrong = what.problem ?: if (all.size > 1) "This .zip has ${all.size} games in it. Unpack it, then add them." else if (e.size > LARGEST) "This game is too large to be played from a .zip. Unpack it, then add it." else null
        Identity(what.console, what.serial, what.title, what.icon, wrong)
    }

    /** The cartridge's own bytes, packed or not. */
    fun bytes(file: File): Bytes = if (file.extension.equals("zip", true)) ZipFile(file).let { PackedBytes(it, games(it).first()) } else FileBytes(file)

    /** Puts the game of [zip] into [dir] as [name] with its own ending, unless it is there already. */
    fun unpack(zip: File, dir: File, name: String): File = ZipFile(zip).use { z ->
        val e = games(z).first()
        val to = File(dir, "$name.${ending(e)}")
        if (to.length() == e.size && to.lastModified() >= zip.lastModified()) return to
        dir.mkdirs()
        val part = File("${to.path}.part")
        z.getInputStream(e).use { from -> part.outputStream().use { from.copyTo(it, 1 shl 20) } }
        part.takePlaceOf(to)
        to
    }
}

/** What the file of a cartridge says about its game: Nintendo 64, DS, 3DS, Game Boy Color and Game Boy Advance. */
internal object Cartridges {
    fun of(file: File): Identity? = FileBytes(file).use { of(it, file.extension.lowercase()) }
    fun of(b: Bytes, ending: String): Identity? = when (ending) {
        "z64", "n64", "v64", "bin" -> n64(b)
        "gb", "gbc", "sgb" -> gameBoy(b)
        "gba" -> gba(b)
        "nds", "dsi", "ids" -> ds(b)
        else -> n3ds(b)
    }

    private fun words(b: ByteArray, order: ByteOrder = ByteOrder.LITTLE_ENDIAN) = ByteBuffer.wrap(b).order(order)
    private fun latin(b: ByteArray, from: Int, size: Int) = String(b, from, size, Charsets.ISO_8859_1).substringBefore('\u0000').trim()
    private fun wide(b: ByteArray, from: Int, size: Int) = String(b, from, size, Charsets.UTF_16LE).substringBefore('\u0000').trim()
    /** A number is only letters and digits; homebrew has anything there. */
    private fun serial(text: String) = text.takeIf { it.length >= 4 && it.all { c -> c in 'A'..'Z' || c in '0'..'9' || c == '-' } }.orEmpty()

    // ---- Nintendo 64 ----

    /** Its three kinds of files are the same bytes in another order. */
    private fun n64(b: Bytes): Identity? {
        val h = b.at(0, 64) ?: return null
        val swap = when (words(h, ByteOrder.BIG_ENDIAN).getInt(0)) { 0x80371240.toInt() -> 0; 0x37804012 -> 1; 0x40123780 -> 3; else -> return null }
        return Identity(Console.N64, serial(String(ByteArray(4) { h[(0x3B + it) xor swap] }, Charsets.ISO_8859_1)))
    }

    // ---- Game Boy ----

    /** The first bytes of the picture that a Game Boy shows at its start: it plays no cartridge without it. */
    private val LOGO = byteArrayOf(0xCE.toByte(), 0xED.toByte(), 0x66, 0x66, 0xCC.toByte(), 0x0D, 0x00, 0x0B)
    private val LOGO_ADVANCE = byteArrayOf(0x24, 0xFF.toByte(), 0xAE.toByte(), 0x51, 0x69, 0x9A.toByte(), 0xA2.toByte(), 0x21)

    private fun gameBoy(b: Bytes): Identity? {
        val h = b.at(0x100, 0x50) ?: return null
        var sum = 0
        for (i in 0x34..0x4C) sum = sum - h[i] - 1
        return if (LOGO.indices.all { h[4 + it] == LOGO[it] } || h[0x4D] == sum.toByte() && h[0x4D].toInt() != 0) Identity(Console.GBC) else null
    }

    private fun gba(b: Bytes): Identity? {
        val h = b.at(0, 0xC0) ?: return null
        if (h[0xB2] != 0x96.toByte() || h[3] != 0xEA.toByte() && LOGO_ADVANCE.indices.any { h[4 + it] != LOGO_ADVANCE[it] }) return null
        return Identity(Console.GBA, serial(latin(h, 0xAC, 4)))
    }

    // ---- Nintendo DS ----

    private fun ds(b: Bytes): Identity? {
        val h = b.at(0, 0x200) ?: return null
        val n = words(h)
        if (n.getShort(0x15E) != crc(h, 0x15E) && n.getShort(0x15C) != 0xCF56.toShort()) return null
        val picture = n.getInt(0x68).toLong() and 0xFFFFFFFFL
        val banner = if (picture == 0L) null else b.at(picture, 0x840)
        val title = banner?.let { t -> listOf(1, 0, 2, 3, 4, 5).map { wide(t, 0x240 + it * 0x100, 0x100) }.firstOrNull { it.isNotEmpty() } }.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
        // The last line is who made it
        return Identity(Console.DS, serial(latin(h, 12, 4)), (if (title.size > 1) title.dropLast(1) else title).joinToString(" "), banner?.let(::dsIcon))
    }

    /** Only for the DSi, which needs the files of a real one. */
    fun onlyDsi(file: File): Boolean = runCatching { Packed.bytes(file).use { it.at(0x12, 1)!![0].toInt() == 3 } }.getOrDefault(false)

    /** Copied with the console's own lock still on its first part. Only a real BIOS opens that. */
    fun locked(file: File): Boolean = runCatching {
        Packed.bytes(file).use { b ->
            val from = words(b.at(0x20, 4)!!).getInt(0).toLong() and 0xFFFFFFFFL
            if (from < 0x4000 || latin(b.at(12, 4)!!, 0, 4) == "####") return@use false   // homebrew has none
            words(b.at(from, 0x14)!!).let { it.getInt(0) != OPEN || it.getInt(0x10) == OPEN }
        }
    }.getOrDefault(false)
    private const val OPEN = 0xE7FFDEFF.toInt()

    private fun crc(b: ByteArray, size: Int): Short {
        var c = 0xFFFF
        for (i in 0 until size) { c = c xor (b[i].toInt() and 0xFF); repeat(8) { c = if (c and 1 == 1) (c shr 1) xor 0xA001 else c shr 1 } }
        return c.toShort()
    }

    /** 32 by 32 in tiles of 8 by 8, 16 colors, the first one is nothing. */
    private fun dsIcon(t: ByteArray): ByteArray {
        val n = words(t)
        val colors = IntArray(16) { i -> if (i == 0) 0 else n.getShort(0x220 + i * 2).toInt().let { c -> argb((c and 31) * 255 / 31, (c shr 5 and 31) * 255 / 31, (c shr 10 and 31) * 255 / 31) } }
        return Png.of(32, IntArray(32 * 32) { at ->
            val x = at % 32; val y = at / 32
            val two = t[0x20 + (y / 8 * 4 + x / 8) * 32 + y % 8 * 4 + x % 8 / 2].toInt()
            colors[(if (x % 2 == 0) two else two shr 4) and 15]
        }, 6)
    }

    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    // ---- Nintendo 3DS ----

    private const val UNIT = 0x200L

    private fun n3ds(b: Bytes): Identity? {
        val h = b.at(0, 0x200) ?: return null
        val n = words(h)
        if (latin(h, 0, 4) == "3DSX") {
            val about = if (n.getShort(4) >= 44) b.at(n.getInt(0x20).toLong(), SMDH) else null
            return about(about, "")
        }
        if (latin(h, 0, 4) == "Z3DS") return Identity(Console.N3DS)   // packed: only its core can look inside
        // A package to install: its header's size, then its type and version
        if (n.getInt(0) == 0x2020 && n.getInt(4) == 0) return Identity(Console.N3DS, problem = "This is a package for the console to install (.cia). Allulator plays the game as .3ds, .cci or .cxi.")
        val at = part(b, h) ?: return null
        val p = b.at(at, 0x200) ?: return null
        val code = serial(latin(p, 0x150, 16))
        if (p[0x18F].toInt() and 4 == 0) return Identity(Console.N3DS, code, problem = "This game is encrypted. Decrypt it with your own console, then add it.")
        val files = at + (words(p).getInt(0x1A0).toLong() and 0xFFFFFFFFL) * UNIT
        val list = if (files == at) null else b.at(files, 0x200)
        val icon = list?.let { l -> (0 until 10).firstOrNull { latin(l, it * 16, 8) == "icon" }?.let { b.at(files + 0x200 + (words(l).getInt(it * 16 + 8).toLong() and 0xFFFFFFFFL), SMDH) } }
        return about(icon, code)
    }

    /** Where the game's own part begins: at once, or behind a table of parts. */
    private fun part(b: Bytes, h: ByteArray): Long? = when (latin(h, 0x100, 4)) {
        "NCCH" -> 0L
        "NCSD" -> ((words(h).getInt(0x120).toLong() and 0xFFFFFFFFL) * UNIT).takeIf { at -> b.at(at + 0x100, 4)?.let { latin(it, 0, 4) } == "NCCH" }
        else -> null
    }

    /** The number its saves and its cheats go by, or null where only the core can read it. */
    fun title(file: File): Long? = runCatching { Packed.bytes(file).use { b -> part(b, b.at(0, 0x200)!!)?.let { words(b.at(it + 0x118, 8)!!).getLong(0) } } }.getOrNull()

    private const val SMDH = 0x36C0

    /** The names in twelve languages, English second, and a picture of 48 by 48. */
    private fun about(s: ByteArray?, code: String): Identity {
        if (s == null || latin(s, 0, 4) != "SMDH") return Identity(Console.N3DS, code)
        val title = (listOf(1, 0) + (2..11)).map { wide(s, 8 + it * 0x200, 0x80) }.firstOrNull { it.isNotEmpty() }.orEmpty().replace(Regex("\\s+"), " ")
        val n = words(s)
        val all = IntArray(48 * 48)
        for (i in all.indices) {
            // Tiles of 8 by 8, and in each the points go in ever larger squares
            val tile = i / 64; val p = i % 64
            val x = tile % 6 * 8 + (p and 1) + (p shr 1 and 2) + (p shr 2 and 4)
            val y = tile / 6 * 8 + (p shr 1 and 1) + (p shr 2 and 2) + (p shr 3 and 4)
            val c = n.getShort(0x24C0 + i * 2).toInt()
            all[y * 48 + x] = argb((c shr 11 and 31) * 255 / 31, (c shr 5 and 63) * 255 / 63, (c and 31) * 255 / 31)
        }
        return Identity(Console.N3DS, code, title, Png.of(48, all, 4))
    }
}
