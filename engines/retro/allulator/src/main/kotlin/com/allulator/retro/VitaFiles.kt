package com.allulator.retro

import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * One thing in an archive or a folder of the PS Vita.
 *
 * @param id its title id ("PCSE00000"): the name of its folder on the console
 * @param version what its maker calls this version
 * @param program a checksum of its program, 0 without one
 * @param problem why it can't be installed, or null
 */
internal class VitaContent(val id: String, val title: String, val kind: Kind, val version: String, val size: Long, val program: Long, val icon: ByteArray?, val problem: String?) {
    enum class Kind { GAME, UPDATE, EXTRA }
}

/** Reads what the core will install, without the core: the same rules as its own (vita3k/interface.cpp). */
internal object VitaFiles {
    private const val ABOUT = "sce_sys/param.sfo"
    private const val PROGRAM = "eboot.bin"
    const val ENCRYPTED = "This game is encrypted. Allulator takes homebrew and games that are decrypted already."

    /** The game first, then its updates and what else is there. */
    fun of(file: File): List<VitaContent> = runCatching {
        when {
            file.isDirectory -> folders(file).mapNotNull(::folder)
            isPackage(file) -> listOf(VitaContent("", "", VitaContent.Kind.GAME, "", file.length(), 0, null, ENCRYPTED))
            file.extension.equals("pkg", ignoreCase = true) -> emptyList()
            else -> archive(file)
        }.sortedBy { it.kind }
    }.getOrDefault(emptyList())

    fun isGame(dir: File): Boolean = File(dir, ABOUT).isFile

    /** What the installed game [app] says about itself. */
    fun about(app: File): Map<String, String> = runCatching { Sfo.read(File(app, ABOUT).readBytes()) }.getOrDefault(emptyMap())

    /** @return a checksum of the program in [app], 0 without one */
    fun program(app: File): Long = runCatching {
        val sum = CRC32()
        File(app, PROGRAM).inputStream().use { s -> val part = ByteArray(1 shl 16); while (true) { val n = s.read(part); if (n < 0) break; sum.update(part, 0, n) } }
        sum.value
    }.getOrDefault(0)

    /** The console's own packages, which only it can open. */
    private fun isPackage(f: File): Boolean = f.inputStream().use { s -> ByteArray(4).also { s.read(it) } }.contentEquals(byteArrayOf(0x7F, 'P'.code.toByte(), 'K'.code.toByte(), 'G'.code.toByte()))

    private fun archive(file: File): List<VitaContent> = ZipFile(file).use { z ->
        val all = z.entries().toList().filter { !it.isDirectory }
        fun read(e: ZipEntry, most: Long) = if (e.size in 1..most) z.getInputStream(e).use { it.readBytes() } else null
        all.filter { it.name == ABOUT || it.name.endsWith("/$ABOUT") }.mapNotNull { e ->
            val base = e.name.removeSuffix(ABOUT)
            val own = all.filter { it.name.startsWith(base) }
            content(Sfo.read(read(e, 1L shl 20) ?: return@mapNotNull null), own.map { it.name.removePrefix(base) }, own.sumOf { it.size.coerceAtLeast(0) }, own.firstOrNull { it.name == base + PROGRAM }?.crc ?: 0) { name ->
                own.firstOrNull { it.name == base + name }?.let { read(it, 4L shl 20) }
            }
        }
    }

    /** The folder itself, or the ones in it: a game with its update is two folders beside each other. */
    private fun folders(dir: File): List<File> = if (isGame(dir)) listOf(dir) else dir.walkTopDown().maxDepth(4).filter { it.isDirectory && isGame(it) }.toList()

    private fun folder(dir: File): VitaContent? {
        val files = dir.walkTopDown().filter { it.isFile }.toList()
        return content(about(dir), files.map { it.relativeTo(dir).path.replace('\\', '/') }, files.sumOf { it.length() }, program(dir)) { name -> File(dir, name).takeIf { it.isFile && it.length() < 4 shl 20 }?.readBytes() }
    }

    private fun content(about: Map<String, String>, files: List<String>, size: Long, program: Long, read: (String) -> ByteArray?): VitaContent? {
        val id = about["TITLE_ID"].orEmpty().takeIf { it.matches(Regex("[A-Za-z0-9_-]{4,16}")) } ?: return null
        val category = about["CATEGORY"].orEmpty()
        val kind = when { category == "ac" -> VitaContent.Kind.EXTRA; "gp" in category -> VitaContent.Kind.UPDATE; else -> VitaContent.Kind.GAME }
        val problem = when {
            "sce_module/steroid.suprx" in files -> "This copy was made with Vitamin. The PS Vita engine can't play those."
            id.startsWith("PCS") && files.any { it.startsWith("sce_sys/package/") } -> ENCRYPTED
            kind == VitaContent.Kind.GAME && PROGRAM !in files -> "The game's program is missing in this copy (eboot.bin)."
            else -> null
        }
        return VitaContent(id, about["TITLE"].orEmpty().replace(Regex("\\s+"), " ").trim(), kind, about["APP_VER"].orEmpty(), size, program, read("sce_sys/icon0.png"), problem)
    }
}

/** What a PS Vita's own system files are: the parts of its system that are installed. */
internal object VitaSystem {
    /** @return the name of the part and whether it is there */
    fun parts(ctx: android.content.Context): List<Pair<String, Boolean>> = listOf("The system" to "vs0", "The fonts" to "sa0").map { (name, dir) ->
        name to !File(Dirs.vitaDrives(ctx), dir).list().isNullOrEmpty()
    }

    fun complete(ctx: android.content.Context): Boolean = parts(ctx).all { it.second }

    /** Its modules that can take the place of the built-in ones, by their name. */
    fun modules(ctx: android.content.Context): List<String> = File(Dirs.vitaDrives(ctx), "vs0/sys/external").listFiles().orEmpty().filter { it.isFile && it.extension == "suprx" }.map { it.nameWithoutExtension }.sorted()
}
