package com.winlator.cmod

import android.content.Context
import android.util.Log
import com.allulator.core.GameRef
import com.winlator.cmod.WineFiles.canonical
import com.winlator.cmod.WineFiles.lower
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.ui.library.formatBinarySize
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap

/** Takes a game out of the library, and deletes its folder when it is certain that nothing else is in it. */
internal object WineRemoval {
    private const val TAG = "WineRemoval"

    /** What was named in the question: only that may be deleted. */
    private val named = ConcurrentHashMap<String, String>()

    /** Things a person puts into a folder and a game does not. */
    private val PERSONAL = setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "ods", "heic", "apk", "kdbx", "psd", "vcf", "eml")

    fun removableFiles(ctx: Context, game: GameRef): String? {
        named.remove(game.key)
        val shortcut = WineLibrary.open(ctx, game.key) ?: return null
        val folder = folder(ctx, shortcut) ?: return null
        named[game.key] = folder.path
        return "${WineFiles.words(folder, shortcut.container)} (${size(folder)})"
    }

    /** @return why it did not work, or null */
    fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        val shortcut = WineLibrary.open(ctx, game.key) ?: return null   // gone already
        if (WineLaunch.isRunning(game.key)) return "Close the game first, then remove it."
        return WineLibrary.editing(shortcut.container.id) {
            if (!deleteFiles) runCatching { WineSteam.giveBack(ctx, shortcut) }
            if (deleteFiles) {
                val folder = folder(ctx, shortcut)
                val asked = named.remove(game.key)
                if (folder == null || asked != folder.path)
                    return@editing "It is not certain any more which files belong to this game, so nothing was deleted. Remove it without its files, and delete them in a file manager."
                val left = delete(folder)
                if (left > 0) return@editing "$left files in ${WineFiles.words(folder, shortcut.container)} could not be deleted. The game stays in the library, so you can try again."
            }
            forget(ctx, shortcut)
        }.let { if (it == null) WineLibrary.BUSY else it.ifEmpty { null } }
    }

    private fun forget(ctx: Context, shortcut: Shortcut): String {
        val container = shortcut.container
        val icon = shortcut.iconFile?.takeIf { WineFiles.within(it, File(container.rootDir, ".local")) }
        ShortcutsFragment.disableShortcutOnScreen(ctx, shortcut)
        WineRuns.forget(ctx, WineLibrary.key(shortcut))
        if (WineLibrary.entryFiles(shortcut).any { !it.delete() }) return "The game could not be taken out of the library. Try again."
        if (icon != null && WineLibrary.shortcuts(ctx, container).none { it.iconFile == icon }) icon.delete()
        return ""
    }

    /** The folder that is this game's and nothing else's, or null when that is not certain. */
    fun folder(ctx: Context, shortcut: Shortcut): File? = WineFiles.program(shortcut)?.takeIf { it.isFile }?.let { folder(ctx, it, shortcut) }

    /** @param shortcut the game's entry, or null for one that is not in the library yet */
    fun folder(ctx: Context, program: File, shortcut: Shortcut?): File? {
        val all = WineLibrary.containers(ctx)
        val folder = canonical(WineFiles.gameFolder(canonical(program), all) ?: return null)
        if (!folder.isDirectory || WineFiles.isPart(folder) || WineFiles.isBroad(folder, all)) return null

        val c = shortcut?.let { canonical(WineFiles.driveC(it.container)) }
        if (c != null && WineFiles.within(folder, c)) {
            val top = lower(c.toPath().relativize(folder.toPath()).getName(0).toString())
            if (top in setOf("windows", "users", "programdata")) return null
        } else if (WineFiles.storageRoots().none { WineFiles.within(folder, it) }) return null

        for (container in all) for (other in WineLibrary.shortcuts(ctx, container)) {
            if (other.file == shortcut?.file) continue
            if (WineFiles.program(other)?.let { WineFiles.within(it, folder) } == true) return null
        }
        if (folder.listFiles().orEmpty().any { lower(it.extension) in PERSONAL }) return null
        return folder.takeIf { WineFinder(all).isOneGame(it) }
    }

    fun bytes(folder: File): Long {
        var sum = 0L
        walk(folder) { _, size -> sum += size; true }
        return sum
    }

    private fun size(folder: File): String {
        var bytes = 0L
        val end = System.nanoTime() + 3_000_000_000
        var all = true
        walk(folder) { _, size ->
            bytes += size
            (System.nanoTime() < end).also { if (!it) all = false }
        }
        return formatBinarySize(bytes) + if (all) "" else "+"
    }

    /** Links are not followed: what they point to is not the game's. */
    private fun walk(folder: File, file: (Path, Long) -> Boolean) {
        runCatching {
            Files.walkFileTree(folder.toPath(), object : SimpleFileVisitor<Path>() {
                override fun visitFile(path: Path, attrs: BasicFileAttributes) = if (file(path, attrs.size())) FileVisitResult.CONTINUE else FileVisitResult.TERMINATE
                override fun visitFileFailed(path: Path, e: IOException) = FileVisitResult.CONTINUE
            })
        }
    }

    /** @return how many files are still there */
    private fun delete(folder: File): Int {
        var left = 0
        fun drop(path: Path) {
            try { Files.delete(path) } catch (e: IOException) {
                Log.w(TAG, "delete $path", e)
                left++
            }
        }
        Files.walkFileTree(folder.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(path: Path, attrs: BasicFileAttributes) = FileVisitResult.CONTINUE.also { drop(path) }
            override fun visitFileFailed(path: Path, e: IOException) = FileVisitResult.CONTINUE.also { left++ }
            override fun postVisitDirectory(dir: Path, e: IOException?) = FileVisitResult.CONTINUE.also { if (left == 0) drop(dir) }
        })
        return left
    }
}
