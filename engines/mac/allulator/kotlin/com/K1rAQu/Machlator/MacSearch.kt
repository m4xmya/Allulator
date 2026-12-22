package com.K1rAQu.Machlator

import com.allulator.core.PhoneSearch
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The search of a settings page through the phone's own storage. Its result counts for a while: a page is read again after each thing done on it. */
internal object MacSearch {
    private const val KEEP_NS = 180_000_000_000L
    private class Kept(val at: Long, val result: PhoneSearch.Result<*>)
    private val kept = HashMap<String, Kept>()

    /** @param key what is looked for, and for which game */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> find(key: String, look: (File) -> T?): PhoneSearch.Result<T> {
        synchronized(kept) { kept[key] }?.let { if (System.nanoTime() - it.at < KEEP_NS) return it.result as PhoneSearch.Result<T> }
        // A game's own files are many, and nothing that is looked for lies in a Mac program.
        val r = PhoneSearch.find(enter = { !it.name.endsWith(".app", true) }, look = look)
        synchronized(kept) { kept[key] = Kept(System.nanoTime(), r) }
        return r
    }

    fun forget() = synchronized(kept) { kept.clear() }

    /** What closes the list: that nothing was found, that not everything was seen, and another try. */
    fun rest(key: String, r: PhoneSearch.Result<*>, nothing: String): List<Setting> = listOfNotNull(
        if (r.hits.isEmpty()) Setting.Info("${key}_none", nothing, "Looked on the phone and its memory cards.") else null,
        if (r.complete) null else Setting.Info("${key}_part", "Not every folder was seen", "There was too much to look through. Put the file in a folder at the top of " +
            "the storage, then search again."),
        Setting.Task("${key}_again", "Search again", "Only on this phone, never on the internet.", run = { _, _, _ -> forget(); TaskResult.done() }),
    )

    fun day(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(Date(ms))
}
