package com.allulator.retro

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater

/** The discs of the GameCube in all the ways they are kept, and programs without one. */
internal object GameCube {
    private const val DISC = 0xC2339F3D.toInt()
    private const val WII = 0x5D1C9EA3
    private const val IS_WII = "This is a Wii game. Allulator plays the discs of the GameCube."

    fun of(file: File): Identity? = FileBytes(file).use { b ->
        if (file.extension.equals("dol", true)) return if (program(b)) Identity(Console.GAMECUBE) else null
        val h = head(b) ?: return null
        val n = ByteBuffer.wrap(h)
        if (n.getInt(0) == 0x57424653 || n.getInt(0x18) == WII) return Identity(Console.GAMECUBE, problem = IS_WII)   // "WBFS"
        if (n.getInt(0x1C) != DISC) return null
        Identity(Console.GAMECUBE, String(h, 0, 6, Charsets.ISO_8859_1).filter { it.isLetterOrDigit() })
    }

    /** The first 32 bytes of the disc: the game's number, and at their end what kind of disc it is. */
    private fun head(b: Bytes): ByteArray? {
        val h = b.at(0, 0x80) ?: return null
        val n = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        return when (String(h, 0, 4, Charsets.ISO_8859_1)) {
            "RVZ\u0001", "WIA\u0001" -> b.at(0x58, 32)   // the start of the disc is in the header, not packed
            "CISO" -> b.at(0x8000, 32)   // behind a table of the blocks that are there
            else -> when (n.getInt(0)) {
                0xB10BC001.toInt() -> packed(b, n)
                0xA2380FAE.toInt() -> b.at(Integer.reverseBytes(n.getInt(8)).toLong(), 32)   // a disc inside another one
                else -> h.copyOf(32)
            }
        }
    }

    /** .gcz: each block deflated by itself. */
    private fun packed(b: Bytes, n: ByteBuffer): ByteArray? {
        val block = n.getInt(24)
        val count = n.getInt(28)
        if (block !in 0x800..(1 shl 24) || count !in 1..(1 shl 22)) return null
        val at = ByteBuffer.wrap(b.at(32, 16) ?: return null).order(ByteOrder.LITTLE_ENDIAN)
        val from = at.getLong(0)
        val data = 32L + count * 12L + (from and Long.MAX_VALUE)
        if (from < 0) return b.at(data, 32)   // not packed
        val size = if (count > 1) ((at.getLong(8) and Long.MAX_VALUE) - from).toInt() else n.getLong(8).toInt()
        if (size !in 1..block * 2) return null
        val i = Inflater()
        return try { i.setInput(b.at(data, size) ?: return null); ByteArray(32).takeIf { i.inflate(it) == 32 } } finally { i.end() }
    }

    /** A .dol has no mark of its own: a table of parts, the first one right behind it, and where the program begins. */
    private fun program(b: Bytes): Boolean {
        val n = ByteBuffer.wrap(b.at(0, 0x100) ?: return false)
        val memory = 0x80003000.toInt()..0x81800000.toInt()
        return n.getInt(0) == 0x100 && n.getInt(0x48) in memory && n.getInt(0xE0) in memory
    }

    /** The folder of the memory card's files goes by the region of the disc. */
    fun region(number: String): String = when (number.getOrNull(3)) { 'E', 'B', 'N' -> "USA"; 'J', 'K', 'Q', 'T', 'W' -> "JAP"; else -> "EUR" }
}
