package com.allulator.retro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * One console game of the library.
 *
 * @param path what was picked: an image, a .cue, a playlist
 * @param title its own name, @param name the person's name for it, or empty
 * @param discs the images of a game that comes on several, in their order; empty for one disc
 */
internal data class Game(
    val id: String, val console: Console, val path: String, val title: String, val serial: String = "", val name: String = "", val discs: List<String> = emptyList(),
) {
    val shown: String get() = name.ifEmpty { title }
    val files: List<File> get() = discs.ifEmpty { listOf(path) }.map(::File)
}

/** The list of the console games. Only Allulator's main process writes it. */
internal object Library {
    private var read: Pair<Long, List<Game>>? = null

    @Synchronized fun all(ctx: Context): List<Game> {
        val f = Dirs.library(ctx)
        val stamp = f.lastModified() xor (f.length() shl 20)
        read?.takeIf { it.first == stamp }?.let { return it.second }
        val games = if (f.isFile) runCatching { parse(f.readText()) }.onFailure {
            note("the library can't be read: $it")
            runCatching { f.copyTo(File(f.path + ".damaged"), overwrite = true) }   // the next game that is added writes a new one
        }.getOrDefault(emptyList()) else emptyList()
        read = stamp to games
        return games
    }

    fun find(ctx: Context, id: String): Game? = all(ctx).firstOrNull { it.id == id }

    /** Puts [game] in, in the place of the one with its id. */
    @Synchronized fun put(ctx: Context, game: Game) = write(ctx, all(ctx).filter { it.id != game.id } + game)
    @Synchronized fun remove(ctx: Context, id: String) = write(ctx, all(ctx).filter { it.id != id })

    private fun write(ctx: Context, games: List<Game>) {
        Dirs.library(ctx).writeSafely(text(games).toByteArray())
        read = null
    }

    /**
     * The entry a new game takes over: the same file added again, or the same game whose files are gone, which was moved. It keeps its
     * settings and saves then.
     */
    fun same(games: List<Game>, new: Game): Game? =
        games.firstOrNull { it.path == new.path } ?: games.firstOrNull { it.console == new.console && it.files.none(File::exists) &&
            (if (new.serial.isEmpty()) it.title == new.title else it.serial == new.serial) }

    fun id(console: Console, path: String): String =
        console.key + "-" + MessageDigest.getInstance("SHA-1").digest(path.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    fun text(games: List<Game>): String = JSONArray(games.map { g ->
        JSONObject().put("id", g.id).put("console", g.console.key).put("path", g.path).put("title", g.title).put("serial", g.serial).put("name", g.name).put("discs", JSONArray(g.discs))
    }).toString(1)

    fun parse(text: String): List<Game> {
        val all = JSONArray(text)
        return (0 until all.length()).mapNotNull { i ->
            val o = all.getJSONObject(i)
            val discs = o.optJSONArray("discs") ?: JSONArray()
            Game(o.getString("id"), Console.of(o.getString("console")) ?: return@mapNotNull null, o.getString("path"), o.getString("title"), o.optString("serial"), o.optString("name"),
                (0 until discs.length()).map(discs::getString))
        }
    }
}
