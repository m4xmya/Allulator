package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.PhoneSearch
import com.allulator.core.Setting
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Looking through the phone for a game's saves and shaders: what both pages share. */
internal object NxSearch {
    /** A page is read again after every change on it; what lies on the phone is then still the same */
    private const val FRESH_NS = 15_000_000_000L

    private class Kept(val at: Long, val result: PhoneSearch.Result<*>)
    private val kept = ConcurrentHashMap<String, Kept>()

    /** [look] at everything but the inside of the library's own games, their prepared data and the folders preparing works in */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> find(ctx: Context, what: String, look: (File) -> T?): PhoneSearch.Result<T> {
        kept[what]?.let { if (System.nanoTime() - it.at < FRESH_NS) return it.result as PhoneSearch.Result<T> }
        val closed = Game.load(ctx).flatMap { listOf(it.gameDir, it.packDir) }.toSet()
        val open = { f: File -> f.path !in closed && !f.name.startsWith(".") && !f.name.endsWith("-work") }
        val found = PhoneSearch.find(enter = open) { f -> if (open(f)) look(f) else null }
        kept[what] = Kept(System.nanoTime(), found)
        return found
    }

    fun forget() = kept.clear()

    /** What to say when a search ended before its end, else null */
    fun cut(key: String, r: PhoneSearch.Result<*>, instead: String): Setting? =
        if (r.complete) null else Setting.Info(key, "Not every folder was searched", "The search stopped because it took too long or found too much. If something is missing here, $instead.")

    // ---- Words ----

    /** The folder a file is in; the app's own ones have no path a person could follow */
    fun where(ctx: Context, f: File): String {
        val dir = f.parentFile?.path ?: return f.path
        if (listOfNotNull(ctx.dataDir, NxDirs.external(ctx, null)?.parentFile).any { f.startsWith(it) }) return "Allulator's own folder"
        if (dir == Environment.getExternalStorageDirectory().path) return "the phone's storage"
        for (card in PhoneSearch.roots().drop(1)) {
            if (dir == card.path) return "the memory card"
            if (dir.startsWith(card.path + "/")) return "the memory card, " + dir.substring(card.path.length + 1)
        }
        return NxLibrary.place(dir)
    }

    private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.US)

    /** "12 Mar 2026, 14:05 (3 days ago)" */
    fun time(at: Long, today: LocalDate = LocalDate.now()): String {
        if (at <= 0) return "an unknown time"
        val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val days = ChronoUnit.DAYS.between(t.toLocalDate(), today)
        val ago = when {
            days < 0 -> return DATE.format(t)
            days == 0L -> "today"
            days == 1L -> "yesterday"
            days < 61 -> "$days days ago"
            days < 730 -> "${days / 30} months ago"
            else -> "${days / 365} years ago"
        }
        return "${DATE.format(t)} ($ago)"
    }
}
