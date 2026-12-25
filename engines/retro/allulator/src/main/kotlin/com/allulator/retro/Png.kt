package com.allulator.retro

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater

/** Writes the small pictures that cartridges have as a PNG. */
internal object Png {
    /** @param colors a square of [side] by [side], alpha first, @param times how many points each one becomes: the library would blur them */
    fun of(side: Int, colors: IntArray, times: Int): ByteArray {
        val size = side * times
        val lines = ByteBuffer.allocate(size * (1 + size * 4))
        for (y in 0 until size) {
            lines.put(0)
            for (x in 0 until size) colors[y / times * side + x / times].let { c -> lines.putInt((c shl 8) or (c ushr 24)) }
        }
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(-119, 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        out.part("IHDR", ByteBuffer.allocate(13).putInt(size).putInt(size).put(8).put(6).array())
        out.part("IDAT", deflate(lines.array()))
        out.part("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun ByteArrayOutputStream.part(name: String, data: ByteArray) {
        val all = name.toByteArray(Charsets.ISO_8859_1) + data
        write(ByteBuffer.allocate(4).putInt(data.size).array())
        write(all)
        write(ByteBuffer.allocate(4).putInt(CRC32().apply { update(all) }.value.toInt()).array())
    }

    private fun deflate(data: ByteArray): ByteArray {
        val d = Deflater()
        val out = ByteArrayOutputStream()
        val b = ByteArray(1 shl 14)
        try { d.setInput(data); d.finish(); while (!d.finished()) out.write(b, 0, d.deflate(b)) } finally { d.end() }
        return out.toByteArray()
    }
}
