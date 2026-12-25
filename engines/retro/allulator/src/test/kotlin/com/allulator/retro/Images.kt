package com.allulator.retro

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Disc images as small as they can be: what the tests look into. */
internal object Images {
    private fun le(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()

    private fun record(name: String, sector: Int, size: Int, folder: Boolean): ByteArray {
        val n = name.toByteArray(Charsets.ISO_8859_1)
        val b = ByteArray((33 + n.size + 1) / 2 * 2)
        b[0] = b.size.toByte()
        le(sector).copyInto(b, 2)
        le(size).copyInto(b, 10)
        if (folder) b[25] = 2
        b[32] = n.size.toByte()
        n.copyInto(b, 33)
        return b
    }

    /** An ISO 9660 image with [files] ("FOLDER/NAME" to what is in it), one folder deep. */
    fun iso(files: Map<String, ByteArray>): ByteArray {
        val folders = files.keys.filter { '/' in it }.map { it.substringBefore('/') }.distinct()
        val sectors = ArrayList<ByteArray>()
        val first = 17
        fun put(data: ByteArray): Int { val at = first + 1 + folders.size + sectors.size; data.toList().chunked(2048).forEach { sectors += it.toByteArray().copyOf(2048) }; return at }
        fun list(own: Int, inside: String?): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(record("\u0000", own, 2048, true))
            out.write(record("\u0001", first, 2048, true))
            if (inside == null) folders.forEachIndexed { i, f -> out.write(record(f, first + 1 + i, 2048, true)) }
            for ((path, data) in files) if (path.substringBefore('/', "") == inside.orEmpty()) out.write(record(path.substringAfter('/') + ";1", put(data), data.size, false))
            return out.toByteArray().copyOf(2048)
        }
        val top = list(first, null)
        val below = folders.mapIndexed { i, f -> list(first + 1 + i, f) }
        val volume = ByteArray(2048).also { "\u0001CD001".toByteArray().copyInto(it); record("\u0000", first, 2048, true).copyInto(it, 156) }
        val out = ByteArrayOutputStream()
        out.write(ByteArray(16 * 2048))
        out.write(volume)
        (listOf(top) + below + sectors).forEach(out::write)
        return out.toByteArray()
    }

    /** The same as raw sectors of a CD, mode 2. */
    fun raw(iso: ByteArray, size: Int = 2352): ByteArray {
        val out = ByteArrayOutputStream()
        iso.toList().chunked(2048).forEach { s ->
            val b = ByteArray(size)
            for (i in 1..10) b[i] = -1
            b[15] = 2
            s.toByteArray().copyInto(b, 24)
            out.write(b)
        }
        return out.toByteArray()
    }

    fun cso(iso: ByteArray, zso: Boolean = false): ByteArray {
        val blocks = iso.toList().chunked(2048).map { it.toByteArray().copyOf(2048) }
        val packed = blocks.mapIndexed { i, b -> if (i % 3 == 0) b to true else (if (zso) literals(b) else deflate(b)) to false }
        val out = ByteArrayOutputStream()
        out.write((if (zso) "ZISO" else "CISO").toByteArray())
        out.write(ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(24).putLong(iso.size.toLong()).putInt(2048).put(1).put(0).putShort(0).array())
        var at = 24 + (blocks.size + 1) * 4
        for ((b, plain) in packed) { out.write(le(if (plain) at or Int.MIN_VALUE else at)); at += b.size }
        out.write(le(at))
        packed.forEach { out.write(it.first) }
        return out.toByteArray()
    }

    private fun deflate(b: ByteArray): ByteArray = Deflater(9, true).run {
        setInput(b); finish()
        ByteArray(4096).let { it.copyOf(deflate(it)) }.also { end() }
    }

    /** An LZ4 block without any repetition. */
    private fun literals(b: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0xF0)
        var n = b.size - 15
        while (n >= 255) { write(255); n -= 255 }
        write(n)
        write(b)
    }.toByteArray()

    fun sfo(about: Map<String, String>): ByteArray {
        val keys = ByteArrayOutputStream()
        val data = ByteArrayOutputStream()
        val index = ByteArrayOutputStream()
        for ((k, v) in about) {
            val value = (v + "\u0000").toByteArray()
            index.write(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putShort(keys.size().toShort()).putShort(0x0204).putInt(value.size).putInt(value.size).putInt(data.size()).array())
            keys.write((k + "\u0000").toByteArray())
            data.write(value)
        }
        val at = 20 + index.size()
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(0x46535000).putInt(0x101).putInt(at).putInt(at + keys.size()).putInt(about.size).array() +
            index.toByteArray() + keys.toByteArray() + data.toByteArray()
    }

    val PNG = byteArrayOf(-119, 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10, 0, 0)

    fun ps1(serial: String = "SLUS_005.94") = raw(iso(mapOf("SYSTEM.CNF" to "BOOT = cdrom:\\$serial;1\r\nTCB = 4\r\n".toByteArray(), "DATA/A.BIN" to ByteArray(5000) { it.toByte() })))
    fun ps2(serial: String = "SLUS_209.63") = iso(mapOf("SYSTEM.CNF" to "BOOT2 = cdrom0:\\$serial;1\r\nVER = 1.00\r\n".toByteArray()))
    fun psp(title: String = "Night\nFerry", id: String = "ULUS10041") = iso(mapOf("PSP_GAME/PARAM.SFO" to sfo(mapOf("DISC_ID" to id, "TITLE" to title)), "PSP_GAME/ICON0.PNG" to PNG))

    fun zip(files: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { o ->
        ZipOutputStream(o).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d); z.closeEntry() } }
    }.toByteArray()

    /** What a PS Vita game is made of, below [base]. */
    fun vitaFiles(base: String = "", id: String = "ALLU00001", title: String = "Night\nFerry", version: String = "01.00", category: String = "gd") = mapOf(
        "${base}sce_sys/param.sfo" to sfo(mapOf("TITLE_ID" to id, "TITLE" to title, "CATEGORY" to category, "APP_VER" to version)), "${base}sce_sys/icon0.png" to PNG, "${base}eboot.bin" to ByteArray(5000) { it.toByte() })
    fun vita(id: String = "ALLU00001") = zip(vitaFiles(id = id))

    /** EBOOT.PBP: a table of eight parts, the first of them what it says about itself. */
    fun pbp(about: Map<String, String>, data: String): ByteArray {
        val parts = listOf(sfo(about), PNG, ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0), ByteArray(0), data.toByteArray().copyOf(4096))
        val head = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).putInt(0x50425000).putInt(0x10000)
        var at = 40
        for (p in parts) { head.putInt(at); at += p.size }
        return head.array() + parts.reduce { a, b -> a + b }
    }

    fun File.with(data: ByteArray): File { parentFile?.mkdirs(); writeBytes(data); return this }
    fun File.with(text: String): File = with(text.toByteArray())
}
