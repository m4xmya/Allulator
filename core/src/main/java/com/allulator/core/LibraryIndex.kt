package com.allulator.core

import java.io.File
import java.io.IOException

/**
 * The merged library: every engine's games in one list, the last played first, then by title. The list is kept in a file, so
 * Home has something to draw before the engines have read theirs (that can take a second: Winlator reads every container).
 *
 * Not thread safe by itself except [games], which any thread may read. The app loads on one worker thread.
 */
class LibraryIndex(private val file: File) {
    @Volatile var games: List<GameRef> = emptyList()
        private set

    /** Engines whose list could not be read in the last [refresh], with the reason. Their games stay as they were. */
    @Volatile var errors: Map<EngineId, String> = emptyMap()
        private set

    /** The list as it was when the app last ran. Unreadable or from another version: empty, and the next [refresh] makes it anew. */
    fun loadCached() {
        games = try {
            val lines = file.readLines()
            if (lines.firstOrNull() != HEADER) emptyList() else lines.drop(1).mapNotNull(::decode)
        } catch (e: IOException) {
            emptyList()
        }
    }

    /**
     * Asks every loader for its games. One that throws keeps its engine's old games and is named in [errors]: a broken engine
     * must not empty the others' part of Home.
     */
    fun refresh(loaders: Map<EngineId, () -> List<GameRef>>): List<GameRef> {
        val failed = mutableMapOf<EngineId, String>()
        val all = loaders.flatMap { (id, load) ->
            try {
                load()
            } catch (e: Exception) {
                failed[id] = e.message ?: e.javaClass.simpleName
                games.filter { it.engine == id }
            } catch (e: LinkageError) {   // an engine's native library that does not load on this phone
                failed[id] = e.message ?: e.javaClass.simpleName
                games.filter { it.engine == id }
            }
        }
        errors = failed
        games = sort(all.distinctBy { it.uid })
        save()
        return games
    }

    private fun save() {
        val tmp = File(file.path + ".tmp")
        try {
            file.parentFile?.mkdirs()
            tmp.writeText(games.joinToString("\n", HEADER + "\n", transform = ::encode))
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (e: IOException) {
            tmp.delete()   // only a cache: the next refresh writes it again
        }
    }

    companion object {
        private const val HEADER = "allulator-library 1"

        fun sort(games: List<GameRef>): List<GameRef> =
            games.sortedWith(compareByDescending<GameRef> { it.lastPlayed }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.uid })

        internal fun encode(g: GameRef): String = listOf(
            g.engine.key, g.key, g.title, g.source, g.lastPlayed.toString(), g.status.name, g.icon?.path ?: "", g.detail,
        ).joinToString("\t") { it.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r") }

        internal fun decode(line: String): GameRef? {
            val f = line.split('\t').map(::unescape)
            if (f.size != 8) return null
            return GameRef(
                engine = EngineId.of(f[0]) ?: return null,
                key = f[1],
                title = f[2],
                source = f[3],
                lastPlayed = f[4].toLongOrNull() ?: return null,
                status = GameStatus.entries.firstOrNull { it.name == f[5] } ?: return null,
                icon = f[6].ifEmpty { null }?.let(::File),
                detail = f[7],
            )
        }

        private fun unescape(s: String): String {
            if ('\\' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i++]
                if (c != '\\' || i == s.length) { out.append(c); continue }
                when (val e = s[i++]) {
                    't' -> out.append('\t')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    else -> out.append(e)
                }
            }
            return out.toString()
        }
    }
}
