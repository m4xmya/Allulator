package com.allulator.core

import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The saves of a system that has to keep them inside the app (Windows, macOS: their files need more than the phone's shared storage can do),
 * once more in the game's own folder. After the game was played the folder gets what is new, and what the person puts into the folder is
 * there at the next start.
 *
 * @param outside the folder on the phone
 * @param list where it is written down how both sides were the last time
 * @param older makes a free folder for what loses its place; nothing is deleted by a file that was changed on both sides
 */
class SaveMirror(private val outside: File, private val list: File, private val older: () -> File) {
    private class Seen(val inside: String, val outside: String)

    /** How many files went each way. */
    class Result(val out: Int, val back: Int)

    private fun sign(f: File?) = if (f == null || !f.isFile) "-" else "${f.length()}:${f.lastModified()}"

    private fun known(): Map<String, Seen> = if (!list.isFile) emptyMap() else
        list.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 3 }?.let { it[0] to Seen(it[1], it[2]) } }.toMap()

    /** Whether the person changed something in the folder since the last time. */
    fun changedOutside(): Boolean { val k = known(); return files().any { (rel, f) -> k[rel]?.outside != sign(f) } }

    private fun files(): Map<String, File> = if (!outside.isDirectory) emptyMap() else
        outside.walkTopDown().filter { it.isFile && !it.name.endsWith(PART) }.associateBy { it.relativeTo(outside).path.replace('\\', '/') }

    /**
     * Makes both sides the same.
     *
     * @param inside the saves of now, by their place below the system's folder of the person
     * @param place where such a file belongs inside the app, or null for one that may not be there
     * @param before once, before the first file inside the app is changed: keeps the saves of now. false stops everything
     */
    fun sync(inside: Map<String, File>, place: (String) -> File?, before: () -> Boolean = { true }): Result {
        val known = known()
        val there = files()
        val now = LinkedHashMap<String, Seen>()
        var out = 0; var back = 0
        var asked = false
        val aside by lazy(older)
        // A Windows that was made anew, or a place that was not found this time: that is no game that deleted its saves
        val lost = known.isNotEmpty() && known.keys.none { it in inside || place(it)?.isFile == true }
        fun note(rel: String, i: File, o: File) { now[rel] = Seen(sign(i), sign(o)) }
        fun copy(from: File, to: File) {
            to.parentFile?.mkdirs()
            val part = File(to.path + PART)
            try {
                from.inputStream().use { i -> part.outputStream().use { o -> i.copyTo(o); o.fd.sync() } }
                if (part.length() != from.length()) throw IOException("${to.name} is not whole")
                part.setLastModified(from.lastModified())
                Files.move(part.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally { part.delete() }
        }
        try {
            for (rel in (inside.keys + there.keys).sorted()) {
                val i = inside[rel] ?: place(rel)?.takeIf { it.isFile }; val o = there[rel]
                val k = known[rel].takeUnless { i == null && (lost || place(rel)?.parentFile?.isDirectory != true) }
                val newInside = sign(i) != (k?.inside ?: "-"); val newOutside = sign(o) != (k?.outside ?: "-")
                if (i != null && o != null && (!newInside && !newOutside || k == null && same(i, o))) { note(rel, i, o); continue }
                val takeOutside = o != null && newOutside && (i == null || !newInside || o.lastModified() > i.lastModified())
                if (takeOutside) {
                    val to = i ?: place(rel) ?: continue
                    if (!asked) { asked = true; if (!before()) throw IOException("the saves of now could not be kept") }
                    if (i != null && newInside && k != null) copy(i, File(aside, rel))
                    copy(o!!, to); back++; note(rel, to, o)
                } else if (i != null) {
                    if (o != null && newOutside) copy(o, File(aside, rel))
                    val to = File(outside, rel)
                    copy(i, to); out++; note(rel, i, to)
                } else if (o != null && !o.delete()) Log.w("SaveMirror", "$rel is still in the folder")   // the game deleted it
            }
        } finally {
            // Also after a stop half way: what was done is known, the rest is done the next time
            for ((rel, k) in known) if (rel !in now && (rel in inside || rel in there)) now[rel] = k
            list.parentFile?.mkdirs()
            val part = File(list.path + PART)
            part.writeText(now.entries.joinToString("") { "${it.key}\t${it.value.inside}\t${it.value.outside}\n" })
            Files.move(part.toPath(), list.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return Result(out, back)
    }

    private fun same(a: File, b: File): Boolean {
        if (a.length() != b.length()) return false
        val x = ByteArray(1 shl 16); val y = ByteArray(1 shl 16)
        java.io.DataInputStream(a.inputStream()).use { i -> java.io.DataInputStream(b.inputStream()).use { j ->
            var left = a.length()
            while (left > 0) { val n = minOf(left, x.size.toLong()).toInt(); i.readFully(x, 0, n); j.readFully(y, 0, n); if (!x.contentEquals(y)) return false; left -= n }
        } }
        return true
    }

    private companion object { const val PART = ".allulator-part" }
}
