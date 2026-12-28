package com.allulator.shell.add

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import com.allulator.core.PhoneSearch
import java.io.File
import java.text.Collator

/** For a file that may be called anything, such as a save. */
val ANY_FILE = listOf("")

/** The endings of files that can be a game. Which engine takes one is found out from the file itself. */
val GAME_FILES = listOf(".exe", ".msi", ".bat", ".nup", ".nsp", ".nx", ".dmg",
    // the consoles': disc images, their lists, and programs
    ".cue", ".chd", ".iso", ".img", ".bin", ".pbp", ".cso", ".zso", ".ciso", ".m3u", ".mds", ".mdf", ".ecm", ".nrg", ".gz", ".elf", ".prx", ".vpk", ".zip", ".pkg",
    ".z64", ".n64", ".v64", ".nds", ".dsi", ".ids", ".3ds", ".cci", ".cxi", ".app", ".3dsx", ".zcci", ".zcxi", ".z3dsx", ".axf", ".cia",
    ".rvz", ".gcm", ".gcz", ".wia", ".tgc", ".dol", ".wbfs", ".gbc", ".gb", ".sgb", ".gba")

/** Folders with many things in them, one of which can be a game. */
private val COLLECTIONS = setOf("games", "roms", "download", "downloads", "documents", "emulation", "emulators")

/** What the engines are asked about when the whole phone is looked through: they look into a folder themselves. */
internal fun placesOfGames(roots: List<File> = PhoneSearch.roots()): List<File> {
    fun games(dir: File) = dir.listFiles().orEmpty().filter { f -> f.isFile && !f.name.startsWith(".") && GAME_FILES.any { f.name.endsWith(it, ignoreCase = true) } }.sortedBy { it.name.lowercase() }
    return roots.flatMap(::games) + PhoneSearch.folders(roots).flatMap { dir ->
        if (dir.name.lowercase() in COLLECTIONS) dir.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name.lowercase() } + games(dir) else listOf(dir)
    }
}

/** A row of the file list. */
class Entry(val file: File, val folder: Boolean, val label: String = file.name)

object Files {
    /** Where looking starts: the phone's storage, its Downloads, and each card or drive that is in. */
    fun places(ctx: Context): List<Entry> {
        val phone = Environment.getExternalStorageDirectory()
        val list = mutableListOf(Entry(phone, true, "Phone storage"))
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).takeIf(File::isDirectory)?.let { list += Entry(it, true, "Downloads") }
        val volumes = (ctx.getSystemService(Context.STORAGE_SERVICE) as? StorageManager)?.storageVolumes.orEmpty()
        for (v in volumes) {
            val dir = v.directory ?: continue
            if (!v.isPrimary && dir.canRead()) list += Entry(dir, true, v.getDescription(ctx) ?: dir.name)
        }
        return list
    }

    /** Folders first, then files with one of [endings], by name as people sort them. Hidden ones are left out. */
    fun list(dir: File, endings: List<String>): List<Entry> {
        val names = Collator.getInstance()
        return dir.listFiles().orEmpty()
            .filter { !it.name.startsWith(".") }
            .map { Entry(it, it.isDirectory) }
            .filter { e -> e.folder || endings.any { e.file.name.endsWith(it, ignoreCase = true) } }
            .sortedWith(compareByDescending<Entry> { it.folder }.then { a, b -> names.compare(a.label, b.label) })
    }

    /** The folder above, or null at a place's top. */
    fun above(dir: File, places: List<Entry>): File? =
        if (places.any { it.file == dir && it.label != "Downloads" }) null else dir.parentFile?.takeIf { up -> places.any { up.path.startsWith(it.file.path) } }
}
