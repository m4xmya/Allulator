package com.allulator.core

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

/** Links for the tests of every module: those of the system, or on a Windows computer, where only an administrator may make them, its junctions. */
class PlainLinks : GameFolders.Links {
    private val windows = File.separatorChar == '\\'

    override fun make(at: File, to: File) {
        if (!windows) { Files.createSymbolicLink(at.toPath(), to.toPath()); return }
        val p = ProcessBuilder("cmd", "/c", "mklink", "/J", at.absolutePath, to.absolutePath).redirectErrorStream(true).start()
        val said = p.inputStream.readBytes().decodeToString()
        check(p.waitFor() == 0) { said }
    }

    override fun read(at: File): File? {
        val a = try { Files.readAttributes(at.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) } catch (_: NoSuchFileException) { return null }
        if (!a.isSymbolicLink && !a.isOther) return null
        return runCatching { Files.readSymbolicLink(at.toPath()) }.getOrElse { runCatching { at.toPath().toRealPath() }.getOrDefault(File("gone").toPath()) }.toFile()
    }

    override fun remove(at: File) = Files.delete(at.toPath())
}
