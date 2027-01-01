package com.allulator.core

import android.os.Environment
import java.io.File

/**
 * Looks through the phone's storage and its memory cards, for saves and shaders the person already has there. Nothing is read from the
 * network. The nearest folders come first, so a search that runs out of time has seen the likeliest places.
 */
object PhoneSearch {
    /** @param complete false when the time was up before everything was seen, or there was more than the list may hold */
    class Result<T>(val hits: List<T>, val complete: Boolean)

    private const val TIME_MS = 20_000L
    private const val DEPTH = 9

    /** Android's own folders at the top of a storage with nothing of a game in them, and what no app may read. */
    private val NEVER = setOf("dcim", "pictures", "movies", "music", "ringtones", "alarms", "notifications", "podcasts", "audiobooks", "recordings", "screenshots", "lost.dir", "\$recycle.bin", "system volume information")
    private val CLOSED = setOf("data", "obb", "media")

    /** The phone's storage, then the cards and drives in it. */
    fun roots(): List<File> {
        val cards = File("/storage").listFiles().orEmpty().filter { it.isDirectory && it.name != "emulated" && it.name != "self" }.sorted()
        return listOf(Environment.getExternalStorageDirectory()) + cards
    }

    /** The folders at the top of [roots] that may hold a game. */
    fun folders(roots: List<File> = roots()): List<File> = roots.flatMap { root ->
        root.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") && it.name.lowercase() !in NEVER && it.name.lowercase() != "android" }.sortedBy { it.name.lowercase() }
    }

    /**
     * Calls [look] with every file and folder below [roots]. What it answers is a hit, and a folder that is a hit is not entered.
     *
     * @param enter false for a folder that is not worth entering
     */
    @JvmOverloads
    fun <T : Any> find(roots: List<File> = roots(), limit: Int = 40, timeMs: Long = TIME_MS, maxDepth: Int = DEPTH, enter: (File) -> Boolean = { true }, look: (File) -> T?): Result<T> {
        val end = System.nanoTime() + timeMs * 1_000_000
        val hits = ArrayList<T>()
        var level = roots
        for (depth in 0 until maxDepth) {
            val next = ArrayList<File>()
            for (dir in level) {
                val inside = dir.listFiles() ?: continue
                inside.sortBy { it.name }
                for (f in inside) {
                    if (System.nanoTime() > end) return Result(hits, false)
                    val folder = f.isDirectory
                    if (folder && closed(f, dir, depth)) continue
                    val hit = look(f)
                    if (hit != null) {
                        if (hits.size == limit) return Result(hits, false)
                        hits += hit
                    } else if (folder && enter(f)) next += f
                }
            }
            if (next.isEmpty()) break
            level = next
        }
        return Result(hits, true)
    }

    private fun closed(f: File, parent: File, depth: Int): Boolean {
        val name = f.name.lowercase()
        return when {
            name.startsWith(".thumb") || name.startsWith(".trash") -> true
            depth == 0 -> name in NEVER
            depth == 1 -> parent.name.equals("Android", ignoreCase = true) && name in CLOSED
            else -> false
        }
    }

    /** "Castlevania: Belmont's Curse" and "castlevania_belmonts_curse" are the same name. */
    @JvmStatic fun plain(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }

    /** Whether a file or folder called [name] is likely about the game [title]. Short names must be the same, longer ones may be a part. */
    @JvmStatic fun sameGame(name: String, title: String): Boolean {
        val a = plain(name)
        val b = plain(title)
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || minOf(a.length, b.length) >= 6 && (a.contains(b) || b.contains(a))
    }
}
