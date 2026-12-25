package com.allulator.retro

import android.content.Context
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The file a core gets for a game: mostly the game's own one. */
internal object StartFile {
    /** No program is larger than the console's memory. */
    private const val LARGEST = 2L shl 20

    /** Whether it first has to be unpacked, which takes its time. */
    fun packed(game: Game): Boolean = game.discs.isEmpty() && game.console != Console.VITA && game.path.endsWith(".zip", ignoreCase = true)

    fun of(ctx: Context, game: Game): File {
        if (packed(game)) return Packed.unpack(File(game.path), Dirs.playlist(ctx, game.id).parentFile!!, game.id)
        if (game.discs.size > 1) return Dirs.playlist(ctx, game.id).also { it.writeSafely(game.discs.joinToString("\n", postfix = "\n").toByteArray()) }
        val own = File(game.path)
        // The free BIOS starts only discs, a real one also takes a bare program, but no disc that Sony did not sign
        if (game.console != Console.PS1 || !own.extension.equals("exe", true) || own.length() > LARGEST + Discs.SECTOR || Bios.ps1(ctx).isNotEmpty()) return own
        return try { Dirs.packed(ctx, game.id).also { it.writeSafely(disc(own.readBytes())) } } catch (e: IOException) { note("a disc for ${game.id}: $e"); own }
    }

    /** A PlayStation disc with nothing but [program] on it, as an ISO 9660 image. */
    fun disc(program: ByteArray): ByteArray {
        val start = "BOOT = cdrom:\\MAIN.EXE;1\r\nTCB = 4\r\nEVENT = 10\r\nSTACK = 801FFF00\r\n".toByteArray()
        val top = 20
        val files = listOf(Triple("MAIN.EXE;1", program, top + 2), Triple("SYSTEM.CNF;1", start, top + 1))
        val sectors = top + 2 + (program.size + Discs.SECTOR - 1) / Discs.SECTOR
        val image = ByteBuffer.allocate(sectors * Discs.SECTOR)
        fun put(sector: Int, data: ByteArray) { image.position(sector * Discs.SECTOR); image.put(data) }

        val volume = ByteBuffer.allocate(Discs.SECTOR)
        volume.put(1).put("CD001".toByteArray()).put(1)
        for ((at, text) in listOf(8 to "PLAYSTATION", 40 to "ALLULATOR")) { volume.position(at); volume.put(text.padEnd(32).toByteArray()) }
        volume.position(80); volume.put(both(sectors))
        for (at in listOf(120, 124)) { volume.position(at); volume.put(byteArrayOf(1, 0, 0, 1)) }
        volume.position(128); volume.put(byteArrayOf(0, 8, 8, 0)).put(both(10))
        volume.putInt(140, Integer.reverseBytes(18)).putInt(148, 19)
        volume.position(156); volume.put(entry("\u0000", top, Discs.SECTOR, folder = true))
        volume.put(881, 1)
        put(16, volume.array())
        put(17, byteArrayOf(-1) + "CD001".toByteArray() + 1)
        // The table of folders, once for each order of bytes: only the top one
        put(18, byteArrayOf(1, 0, top.toByte(), 0, 0, 0, 1, 0, 0, 0))
        put(19, byteArrayOf(1, 0, 0, 0, 0, top.toByte(), 0, 1, 0, 0))
        val list = ByteArrayOutputStream()
        for (own in listOf("\u0000", "\u0001")) list.write(entry(own, top, Discs.SECTOR, folder = true))
        for ((name, data, at) in files) { list.write(entry(name, at, data.size, folder = false)); put(at, data) }
        put(top, list.toByteArray())
        return image.array()
    }

    private fun both(n: Int) = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(n).order(ByteOrder.BIG_ENDIAN).putInt(n).array()

    private fun entry(name: String, sector: Int, size: Int, folder: Boolean): ByteArray {
        val n = name.toByteArray(Charsets.ISO_8859_1)
        val b = ByteArray((33 + n.size + 1) / 2 * 2)
        b[0] = b.size.toByte()
        both(sector).copyInto(b, 2)
        both(size).copyInto(b, 10)
        b[18] = 100; b[19] = 1; b[20] = 1   // the first day of 2000
        if (folder) b[25] = 2
        b[28] = 1; b[31] = 1
        b[32] = n.size.toByte()
        n.copyInto(b, 33)
        return b
    }
}
