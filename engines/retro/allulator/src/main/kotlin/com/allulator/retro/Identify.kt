package com.allulator.retro

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What a file is: which console, and which game.
 *
 * @param serial the number on the disc ("SLUS-00594"), or empty
 * @param title the game's own name where the disc has it, or empty
 * @param icon a picture from the disc, or null
 * @param problem why it can't be played, or null
 */
internal class Identity(val console: Console, val serial: String = "", val title: String = "", val icon: ByteArray? = null, val problem: String? = null)

internal object Identify {
    /** What cannot be a game, however it ends: the smallest one is a homebrew program. */
    private const val SMALLEST = 2048L

    /** The endings of all consoles together. */
    val endings: Set<String> = Console.entries.flatMapTo(sortedSetOf()) { it.endings }

    fun of(file: File): Identity? {
        val ending = file.extension.lowercase()
        if (ending !in endings) return null
        return runCatching {
            when (ending) {
                "m3u" -> Lists.discs(file).firstOrNull()?.let { of(it) }
                "cue" -> Lists.tracks(file).firstOrNull()?.let { disc(it) }
                "mds" -> disc(File(file.path.dropLast(3) + "mdf"))
                "ecm" -> Identity(Console.PS1)   // only its core can read these
                "pbp" -> pbp(file)
                "exe", "elf", "axf", "prx" -> program(file)
                "vpk", "pkg" -> vita(file)
                "zip" -> vita(file) ?: Packed.of(file)
                "gz", "nrg" -> Identity(Console.PS2)
                "gcm", "rvz", "wia", "gcz", "tgc", "dol", "wbfs" -> GameCube.of(file)
                "iso", "ciso" -> GameCube.of(file) ?: disc(file)
                "bin" -> Cartridges.of(file) ?: disc(file)
                in CARTRIDGES -> Cartridges.of(file)
                else -> disc(file)
            }
        }.getOrNull()
    }

    private val CARTRIDGES = listOf(Console.N64, Console.DS, Console.N3DS, Console.GBC, Console.GBA).flatMapTo(HashSet()) { it.endings } - setOf("bin", "zip", "elf", "axf")

    /** An archive or a folder of the PS Vita. */
    fun vita(file: File): Identity? = VitaFiles.of(file).firstOrNull()?.let { Identity(Console.VITA, it.id, it.title, it.icon, it.problem) }

    private fun disc(file: File): Identity? {
        if (!file.isFile || file.length() < SMALLEST) return null
        program(file)?.let { return it }
        return Discs.open(file)?.use { of(it) }
    }

    fun of(disc: Sectors): Identity? {
        val files = DiscFiles(disc)
        if (files.top == null) return null
        files.find("PSP_GAME/PARAM.SFO")?.let { e ->
            val about = files.read(e)?.let(Sfo::read).orEmpty()
            return Identity(Console.PSP, about["DISC_ID"].orEmpty(), oneLine(about["TITLE"]), files.find("PSP_GAME/ICON0.PNG")?.let { files.read(it) })
        }
        files.find("SYSTEM.CNF")?.let { e ->
            val text = files.read(e, 4096)?.toString(Charsets.ISO_8859_1).orEmpty()
            boot(text, "BOOT2")?.let { return Identity(Console.PS2, serial(it)) }
            boot(text, "BOOT")?.let { return Identity(Console.PS1, serial(it)) }
        }
        return if (files.find("PSX.EXE") != null) Identity(Console.PS1) else null
    }

    private fun boot(text: String, key: String): String? = Regex("(?im)^\\s*$key\\s*=\\s*(\\S+)").find(text)?.groupValues?.get(1)

    /** "cdrom0:\SLUS_209.63;1" is SLUS-20963. */
    fun serial(boot: String): String = Regex("([A-Za-z]{4})[_-]?(\\d{3})\\.?(\\d{2})").find(boot.substringAfterLast('\\').substringAfterLast('/').substringAfterLast(':'))
        ?.let { "${it.groupValues[1].uppercase()}-${it.groupValues[2]}${it.groupValues[3]}" }.orEmpty()

    private fun oneLine(text: String?) = text.orEmpty().replace(Regex("\\s+"), " ").trim()

    /** A program without a disc: PlayStation's own kind, or an ELF file, whose processor tells the console. */
    private fun program(file: File): Identity? {
        val b = ByteArray(52)
        RandomAccessFile(file, "r").use { if (it.length() < b.size) return null else it.readFully(b) }
        if (String(b, 0, 8, Charsets.ISO_8859_1) == "PS-X EXE") return Identity(Console.PS1)
        if (String(b, 0, 4, Charsets.ISO_8859_1) == "~PSP") return Identity(Console.PSP)
        if (b[0].toInt() != 0x7F || String(b, 1, 3, Charsets.ISO_8859_1) != "ELF") return null
        val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        if (b[4].toInt() != 1) return null   // 32 bit
        if (b[5].toInt() == 2) return if (b[18].toInt() == 0 && b[19].toInt() == 20) Identity(Console.GAMECUBE) else null   // big endian: PowerPC
        if (n.getShort(18).toInt() == 40 && file.extension.lowercase() in Console.N3DS.endings) return Identity(Console.N3DS)   // ARM
        if (n.getShort(18).toInt() != 8) return null   // MIPS
        return when {
            n.getShort(16).toInt() and 0xFFFF == 0xFFA0 || n.getInt(36) and 0xFF0000 == 0xA20000 -> Identity(Console.PSP)
            n.getInt(36) and 0xFF0000 == 0x920000 -> Identity(Console.PS2)
            else -> null
        }
    }

    /** A PSP program, or a PlayStation disc packed for the PSP: both are called EBOOT.PBP. */
    private fun pbp(file: File): Identity? = RandomAccessFile(file, "r").use { f ->
        val head = ByteArray(40).also { f.readFully(it) }
        val n = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        if (n.getInt(0) != 0x50425000) return null
        fun part(i: Int): ByteArray? {
            val from = n.getInt(8 + i * 4)
            val size = n.getInt(12 + i * 4) - from
            if (size !in 1..(4 shl 20)) return null
            return ByteArray(size).also { f.seek(from.toLong()); f.readFully(it) }
        }
        val about = part(0)?.let(Sfo::read).orEmpty()
        val data = ByteArray(8).also { f.seek(n.getInt(36).toLong()); f.read(it) }
        val disc = String(data, Charsets.ISO_8859_1).let { it.startsWith("PSISOIMG") || it.startsWith("PSTITLEI") }
        val id = about["DISC_ID"].orEmpty()
        Identity(if (disc) Console.PS1 else Console.PSP, if (disc) serial(id).ifEmpty { id } else id, oneLine(about["TITLE"]), part(1))
    }
}

/** Files that name others: playlists of discs, and a disc's tracks. */
internal object Lists {
    fun discs(m3u: File): List<File> = lines(m3u).filter { !it.startsWith("#") }.map { beside(m3u, it) }

    fun tracks(cue: File): List<File> = lines(cue).mapNotNull { line ->
        Regex("(?i)^FILE\\s+(?:\"([^\"]+)\"|(\\S+))").find(line)?.let { m -> beside(cue, m.groupValues[1].ifEmpty { m.groupValues[2] }) }
    }

    /** What belongs to the image [f] and is no game of its own. */
    fun parts(f: File): List<File> = runCatching {
        when (f.extension.lowercase()) {
            "m3u" -> discs(f).flatMap { listOf(it) + parts(it) }
            "cue" -> tracks(f)
            "mds" -> listOf(File(f.path.dropLast(3) + "mdf"))
            else -> emptyList()
        }
    }.getOrDefault(emptyList())

    private fun lines(f: File): List<String> = if (f.length() > 1 shl 20) emptyList() else f.readText().removePrefix("\uFEFF").lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun beside(list: File, name: String): File = File(name).takeIf { it.isAbsolute } ?: File(list.absoluteFile.parentFile, name.replace('\\', '/'))
}
