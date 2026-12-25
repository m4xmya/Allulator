package com.allulator.retro

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** A disc image as sectors of 2048 bytes, whatever it is packed in. */
internal interface Sectors : Closeable {
    /** Null behind the end, or where the image is damaged. */
    fun read(sector: Long): ByteArray?
}

internal object Discs {
    const val SECTOR = 2048
    private const val RAW = 2352

    /** @return null when the file is no disc image this can read */
    fun open(file: File): Sectors? = runCatching {
        val head = RandomAccessFile(file, "r").use { f -> ByteArray(24).also { f.readFully(it) } }
        when (String(head, 0, 8, Charsets.ISO_8859_1)) {
            "MComprHD" -> ChdSectors(file)
            else -> when (String(head, 0, 4, Charsets.ISO_8859_1)) {
                "CISO" -> CsoSectors(file, zso = false)
                "ZISO" -> CsoSectors(file, zso = true)
                else -> PlainSectors(file)
            }
        }
    }.getOrNull()

    /** Where the 2048 bytes begin in a raw sector: behind the sync mark and the header, and behind the second header of mode 2. */
    fun dataOffset(sector: ByteArray): Int = when {
        sector.size < RAW || !isRaw(sector) -> 0
        sector[15].toInt() == 2 -> 24
        else -> 16
    }

    fun isRaw(sector: ByteArray): Boolean = sector.size >= 16 && sector[0].toInt() == 0 && sector[11].toInt() == 0 && (1..10).all { sector[it] == 0xFF.toByte() }
}

private class PlainSectors(file: File) : Sectors {
    private val f = RandomAccessFile(file, "r")
    private val size: Int
    init {
        val first = ByteArray(16)
        f.readFully(first)
        size = if (Discs.isRaw(first)) if (sync(2448)) 2448 else 2352 else Discs.SECTOR
    }

    private fun sync(at: Long): Boolean = f.length() >= at + 16 && ByteArray(16).let { f.seek(at); f.readFully(it); Discs.isRaw(it) }

    override fun read(sector: Long): ByteArray? {
        val at = sector * size
        if (sector < 0 || at + size > f.length()) return null
        val whole = ByteArray(size)
        f.seek(at)
        f.readFully(whole)
        return if (size == Discs.SECTOR) whole else Discs.dataOffset(whole).let { whole.copyOfRange(it, it + Discs.SECTOR) }
    }

    override fun close() = f.close()
}

/** .cso (each block deflated) and .zso (LZ4): a table of where each block is. */
private class CsoSectors(file: File, private val zso: Boolean) : Sectors {
    private val f = RandomAccessFile(file, "r")
    private val block: Int
    private val shift: Int
    private val blocks: Long
    private var kept = -1L
    private var data = ByteArray(0)

    init {
        val h = ByteBuffer.wrap(ByteArray(24).also { f.readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
        val total = h.getLong(8)
        block = h.getInt(16)
        shift = h.get(21).toInt()
        require(block in Discs.SECTOR..(1 shl 20) && block % Discs.SECTOR == 0 && shift in 0..20 && total > 0)
        blocks = (total + block - 1) / block
    }

    private fun entry(at: Long): Long = Integer.reverseBytes(f.apply { seek(24 + at * 4) }.readInt()).toLong() and 0xFFFFFFFFL

    override fun read(sector: Long): ByteArray? {
        val per = block / Discs.SECTOR
        val which = sector / per
        if (sector < 0 || which >= blocks) return null
        if (which != kept) {
            data = runCatching { unpack(which) }.getOrNull() ?: return null
            kept = which
        }
        val from = (sector % per).toInt() * Discs.SECTOR
        return if (from + Discs.SECTOR <= data.size) data.copyOfRange(from, from + Discs.SECTOR) else null
    }

    private fun unpack(which: Long): ByteArray {
        val a = entry(which)
        val b = entry(which + 1)
        val from = (a and 0x7FFFFFFF) shl shift
        val size = (((b and 0x7FFFFFFF) shl shift) - from).toInt()
        require(size in 1..block * 2)
        val packed = ByteArray(size)
        f.seek(from)
        f.readFully(packed)
        if (a and 0x80000000L != 0L) return packed.copyOf(block)
        return if (zso) Lz4.unpack(packed, block) else ByteArray(block).also { out ->
            val i = Inflater(true)
            try {
                i.setInput(packed)
                var at = 0
                while (at < block && !i.finished()) at += i.inflate(out, at, block - at).also { require(it > 0 || i.finished()) }
            } finally { i.end() }
        }
    }

    override fun close() = f.close()
}

internal object Lz4 {
    /** One raw LZ4 block. What comes after the last whole sequence (blocks are padded) is left. */
    fun unpack(from: ByteArray, size: Int): ByteArray {
        val out = ByteArray(size)
        var i = 0
        var o = 0
        fun more(first: Int): Int {
            var n = first
            if (first == 15) while (true) { val b = from[i++].toInt() and 0xFF; n += b; if (b != 255) break }
            return n
        }
        while (o < size && i < from.size) {
            val token = from[i++].toInt() and 0xFF
            val plain = more(token shr 4)
            require(o + plain <= size && i + plain <= from.size)
            from.copyInto(out, o, i, i + plain)
            i += plain
            o += plain
            if (o == size || i >= from.size) break
            val back = (from[i].toInt() and 0xFF) or ((from[i + 1].toInt() and 0xFF) shl 8)
            i += 2
            val again = more(token and 15) + 4
            require(back in 1..o && o + again <= size)
            repeat(again) { out[o] = out[o - back]; o++ }
        }
        return out
    }
}

/** The native reader (host/disc.cpp). */
internal object ChdFile {
    init { System.loadLibrary("alretro") }
    external fun nativeOpen(path: String): Long
    external fun nativeUnit(at: Long): Int
    external fun nativeRead(at: Long, index: Long): ByteArray?
    external fun nativeClose(at: Long)
}

private class ChdSectors(file: File) : Sectors {
    private val at = ChdFile.nativeOpen(file.path).also { require(it != 0L) }
    private val unit = ChdFile.nativeUnit(at)

    override fun read(sector: Long): ByteArray? {
        val whole = ChdFile.nativeRead(at, sector) ?: return null
        if (unit == Discs.SECTOR) return whole
        val from = Discs.dataOffset(whole)   // a track of plain sectors in a CD's frames begins at once
        return if (from + Discs.SECTOR <= whole.size) whole.copyOfRange(from, from + Discs.SECTOR) else null
    }

    override fun close() = ChdFile.nativeClose(at)
}

/** The files of a disc (ISO 9660). */
internal class DiscFiles(private val disc: Sectors) {
    class Entry(val name: String, val sector: Long, val size: Int, val folder: Boolean)

    /** The files at the top, or null when there is no file system. */
    val top: List<Entry>? = disc.read(16)?.takeIf { String(it, 1, 5, Charsets.ISO_8859_1) == "CD001" }?.let { list(entry(it, 156)) }

    private fun entry(b: ByteArray, at: Int): Entry {
        val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val name = String(b, at + 33, b[at + 32].toInt() and 0xFF, Charsets.ISO_8859_1).substringBefore(';').trimEnd('.')
        return Entry(name, n.getInt(at + 2).toLong() and 0xFFFFFFFFL, n.getInt(at + 10), b[at + 25].toInt() and 2 != 0)
    }

    private fun list(folder: Entry): List<Entry> {
        val all = ArrayList<Entry>()
        for (s in 0 until ((folder.size + Discs.SECTOR - 1) / Discs.SECTOR).coerceIn(0, 64)) {
            val b = disc.read(folder.sector + s) ?: break
            var at = 0
            while (at < Discs.SECTOR) {
                val length = b[at].toInt() and 0xFF
                if (length < 34 || at + length > Discs.SECTOR) break
                entry(b, at).takeIf { it.name.isNotEmpty() && it.name[0] > '\u0001' }?.let(all::add)
                at += length
            }
        }
        return all
    }

    /** "PSP_GAME/PARAM.SFO" */
    fun find(path: String): Entry? {
        var inside = top ?: return null
        val parts = path.split('/')
        for ((i, part) in parts.withIndex()) {
            val e = inside.firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
            if (i == parts.lastIndex) return e
            if (!e.folder) return null
            inside = list(e)
        }
        return null
    }

    fun read(e: Entry, most: Int = 1 shl 20): ByteArray? {
        val size = e.size.coerceIn(0, most)
        val out = ByteArray(size)
        for (s in 0 until (size + Discs.SECTOR - 1) / Discs.SECTOR) {
            val b = disc.read(e.sector + s) ?: return null
            b.copyInto(out, s * Discs.SECTOR, 0, minOf(Discs.SECTOR, size - s * Discs.SECTOR))
        }
        return out
    }
}

/** PARAM.SFO: what a PSP game says about itself. */
internal object Sfo {
    fun read(b: ByteArray): Map<String, String> = runCatching {
        val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        require(n.getInt(0) == 0x46535000)
        val keys = n.getInt(8)
        val data = n.getInt(12)
        (0 until n.getInt(16).coerceAtMost(256)).associate { i ->
            val at = 20 + i * 16
            val key = keys + n.getShort(at)
            val value = data + n.getInt(at + 12)
            val size = n.getInt(at + 4)
            val name = String(b, key, (key until b.size).first { b[it].toInt() == 0 } - key, Charsets.UTF_8)
            name to if (n.getShort(at + 2).toInt() == 0x0404) n.getInt(value).toString() else String(b, value, size, Charsets.UTF_8).trimEnd('\u0000')
        }
    }.getOrDefault(emptyMap())
}
