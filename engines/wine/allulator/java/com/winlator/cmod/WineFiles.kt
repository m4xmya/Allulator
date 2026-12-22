package com.winlator.cmod

import android.os.Environment
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Where things are on the phone, and what a folder may be taken for. */
internal object WineFiles {
    /** What can be added, the likeliest first. */
    val PROGRAMS = listOf("exe", "msi", "bat")

    /** Folders inside a game that hold its program: the game is what is above them. */
    private val BINARY = setOf("win64", "win32", "x64", "x86", "bin", "bin32", "bin64", "binaries", "shipping", "retail", "_retail_", "release")

    /** Also names that say nothing about the game. Only for finding its name: nothing is deleted on the strength of them. */
    private val PLAIN = BINARY + setOf("game", "windows", "windowsnoeditor", "win", "pc", "app", "build", "dist", "system", "exe", "files", "data")

    /** Android's own folders at the top of the storage. */
    private val PUBLIC = setOf(
        "alarms", "android", "audiobooks", "dcim", "documents", "download", "downloads", "movies", "music", "notifications", "pictures",
        "podcasts", "recordings", "ringtones", "screenshots", "winlator",
    )

    /** Names people give a folder of many games or of anything at all. */
    private val COLLECTION = setOf(
        "games", "my games", "mygames", "pc games", "windows games", "win games", "game library", "library", "roms", "emulators", "emulation",
        "backup", "backups", "new folder", "downloads", "download", "documents", "apps", "programs", "software", "portable", "common",
        "steamapps", "gog games", "epic games", "steam games", "iso", "isos", "temp", "tmp", "data", "stuff", "misc", "desktop", "setup", "setups",
        "installers", "program files", "program files (x86)", "programdata", "users", "public", "sdcard", "windows", "pc", "win", "game",
        "ألعاب", "العاب", "الالعاب", "الألعاب", "تنزيلات", "التنزيلات", "تحميلات", "برامج", "مجلد جديد", "jeux", "juegos", "spiele", "jogos", "игры", "游戏",
    )

    /** Collection names that are just as often a part of one game (Game/Windows/game.exe). */
    private val EITHER = setOf("windows", "pc", "win", "game", "data")

    /** Named like a part of a game: it lies directly in a place for many things, so what else is in it cannot be told. */
    fun isPart(dir: File) = lower(dir.name) in BINARY

    fun lower(name: String): String = name.lowercase(Locale.ROOT)
    fun isProgram(file: File) = lower(file.extension) in PROGRAMS

    /** With the slashes of the phone, whatever this runs on. */
    fun unix(file: File): String = file.path.replace(File.separatorChar, '/')

    fun canonical(file: File): File = try { file.canonicalFile } catch (_: IOException) { file.absoluteFile }

    /** @return true when [file] is [folder] or below it */
    fun within(file: File, folder: File): Boolean = canonical(file).toPath().startsWith(canonical(folder).toPath())

    /** The phone's storage, and the memory cards and drives in it. */
    fun storageRoots(): List<File> {
        val volumes = File("/storage").listFiles().orEmpty().filter { it.isDirectory && it.name != "emulated" && it.name != "self" }
        return listOf(Environment.getExternalStorageDirectory()) + volumes
    }

    /** `/storage/XXXX-XXXX` of a path on a memory card or a drive, whether it is connected or not. */
    fun volumeRoot(path: String): String? {
        val name = path.removePrefix("/storage/").takeIf { it != path }?.substringBefore('/') ?: return null
        return if (name.isEmpty() || name == "emulated" || name == "self") null else "/storage/$name"
    }

    fun driveC(container: Container) = File(container.rootDir, ".wine/drive_c")

    /** (letter, folder) of the drives the games of [container] see, without C: and Z:. */
    fun drives(container: Container): List<Pair<String, String>> = drives(container.drives.orEmpty())
    fun drives(text: String): List<Pair<String, String>> =
        Container.drivesIterator(text).map { it[0].orEmpty().replace(":", "").trim().uppercase(Locale.ROOT) to it[1].orEmpty() }   // one array for all rounds

    /**
     * A place that can hold more than one game, or anything else: the storage itself, Download, a folder called Games, the top of a drive.
     * Its name says nothing about a game and it is never deleted.
     */
    fun isBroad(dir: File, containers: List<Container> = emptyList()): Boolean {
        val place = canonical(dir)
        val parent = place.parentFile ?: return true
        val name = lower(place.name)
        if (name in COLLECTION && (name !in EITHER || isBroad(parent, containers))) return true
        val roots = storageRoots().map(::canonical)
        if (roots.any { it.toPath().startsWith(place.toPath()) }) return true
        if (parent in roots && name in PUBLIC) return true
        if (roots.any { within(place, File(it, "Android")) }) return true
        for (c in containers) {
            if (canonical(driveC(c)).toPath().startsWith(place.toPath())) return true
            if (drives(c).any { (_, path) -> path.isNotEmpty() && canonical(File(path)).toPath().startsWith(place.toPath()) }) return true
        }
        return false
    }

    /** The folder of the game that [program] belongs to. [forName] also climbs out of folders with a name that says nothing. */
    fun gameFolder(program: File, containers: List<Container> = emptyList(), forName: Boolean = false): File? {
        var dir = program.parentFile ?: return null
        val climb = if (forName) PLAIN else BINARY
        var steps = 0
        while (steps++ < 4 && lower(dir.name) in climb) {
            val parent = dir.parentFile ?: break
            if (isBroad(parent, containers)) break
            // Unreal: Game/Project/Binaries/Win64, with Game/Engine beside the project
            val project = lower(dir.name) == "binaries" && parent.parentFile?.let { File(it, "Engine").isDirectory && !isBroad(it, containers) } == true
            dir = if (project) parent.parentFile!! else parent
            if (project) break
        }
        return dir
    }

    /** A path as Windows sees it: the case of its letters does not matter. */
    fun ignoringCase(base: File, relative: String): File? {
        var at = base
        for (part in relative.split('/', '\\')) {
            if (part.isEmpty() || part == ".") continue
            val exact = File(at, part)
            at = if (exact.exists()) exact else at.listFiles()?.firstOrNull { it.name.equals(part, ignoreCase = true) } ?: return null
        }
        return at
    }

    /** Where [shortcut]'s program should be on the phone. The file need not exist. Null when that cannot be told. */
    fun program(shortcut: Shortcut): File? {
        val path = shortcut.path.orEmpty().trim().replace("\"", "")
        if (path.isEmpty()) return null
        File(path).let { if (it.isAbsolute) return it }
        val dos = path.replace('\\', '/')
        if (dos.length < 3 || dos[1] != ':' || dos[2] != '/') return null
        val letter = dos.substring(0, 1).uppercase(Locale.ROOT)
        val rest = dos.substring(3)
        val base = when {
            letter == "C" -> driveC(shortcut.container)
            else -> drives(shortcut.container).firstOrNull { it.first == letter }?.let { File(it.second) }
                ?: if (letter == "Z") File(shortcut.container.rootDir, "../..") else return null
        }
        return ignoringCase(base, rest) ?: File(base, rest)
    }

    /** A folder in words: "Games/Foo", "Memory card/Foo", "C:/Program Files/Foo". */
    fun words(dir: File, container: Container): String {
        val path = unix(dir)
        val shared = unix(Environment.getExternalStorageDirectory())
        val c = driveC(container).let { if (path.startsWith(unix(it))) unix(it) else unix(canonical(it)) }   // /data/user/0 is a link
        return when {
            path == shared -> "Phone storage"
            path.startsWith("$shared/") -> path.substring(shared.length + 1)
            path.startsWith("$c/") -> "C:/" + path.substring(c.length + 1)
            else -> volumeRoot(path)?.let { "Memory card" + path.substring(it.length) } ?: path
        }
    }

    /**
     * The drives of an environment with [path] reachable on one of them, or null when a letter is missing. The same text when nothing
     * is to be done: Wine finds a program by the drive that its folder is on.
     */
    fun withDriveFor(drives: String, path: String, shared: String): String? {
        val list = drives(drives)
        fun covers(folder: String) = folder.trimEnd('/').let { it.isNotEmpty() && (path == it || path.startsWith("$it/")) }
        if (list.any { covers(it.second) }) return drives
        val root = volumeRoot(path) ?: shared.takeIf { path.startsWith("$shared/") } ?: return drives
        val legacy = "/mnt/media_rw/" + root.substringAfterLast('/')
        val old = list.firstOrNull { it.second == legacy || it.second.startsWith("$legacy/") }
        val letter = old?.first ?: ('E'..'Y').map(Char::toString).firstOrNull { l -> list.none { it.first == l } } ?: return null
        return (list.filter { it.first != letter } + (letter to root)).joinToString("") { "${it.first}:${it.second}" }
    }

    /** Why Windows on this phone cannot run [file], or null. Reads its first bytes. */
    fun problem(file: File): String? = try {
        RandomAccessFile(file, "r").use { f ->
            when (lower(file.extension)) {
                "bat" -> null
                "msi" -> if (f.length() >= 8 && f.readLong() == 0xD0CF11E0A1B11AE1uL.toLong()) null else DAMAGED
                else -> exeProblem(f)
            }
        }
    } catch (_: IOException) {
        "This file can't be read."
    }

    private fun exeProblem(f: RandomAccessFile): String? {
        val dos = ByteArray(64)
        if (f.length() < 64) return DAMAGED
        f.readFully(dos)
        if (dos[0] != 'M'.code.toByte() || dos[1] != 'Z'.code.toByte()) return DAMAGED
        val at = ByteBuffer.wrap(dos).order(ByteOrder.LITTLE_ENDIAN).getInt(0x3c).toLong()
        if (at < 4 || at + 6 > f.length()) return OLD
        val head = ByteArray(6)
        f.seek(at)
        f.readFully(head)
        if (head[0] != 'P'.code.toByte() || head[1] != 'E'.code.toByte()) return OLD
        return when ((head[4].toInt() and 0xff) or ((head[5].toInt() and 0xff) shl 8)) {
            0x14c, 0x8664, 0xaa64 -> null
            else -> "This program is made for a different kind of processor."
        }
    }

    private const val DAMAGED = "This file is damaged, or it is not a Windows program."
    private const val OLD = "This is a program for DOS or a very old Windows. It can't run here."
}
