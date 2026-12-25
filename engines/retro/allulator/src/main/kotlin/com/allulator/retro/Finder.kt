package com.allulator.retro

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.Found
import java.io.File

/** Finds console games in what the person picked. */
internal object Finder {
    private const val TIME_MS = 12_000L
    private const val DEPTH = 4
    private const val MOST = 5_000

    /** @param discs all discs of the game, when there are several */
    class Hit(val file: File, val what: Identity, val title: String, val discs: List<File>)

    private var last: Pair<String, List<Hit>>? = null
    private var at = 0L

    /** The consoles ask one after the other about the same pick: it is looked through once. */
    @Synchronized private fun look(picked: File): List<Hit> {
        val now = System.currentTimeMillis()
        val key = "${picked.path} ${picked.length()} ${picked.lastModified()}"
        last?.let { (of, hits) -> if (of == key && now - at < 5_000) return hits }
        return search(picked, now + TIME_MS).also { last = key to it; at = System.currentTimeMillis() }
    }

    fun find(console: Console, picked: File): List<Found> = look(picked).filter { it.what.console == console }.map { h ->
        val inside = h.file.parentFile?.path.orEmpty().removePrefix(picked.path).replace('\\', '/').trim('/')
        val note = listOf(if (h.discs.size > 1) "${h.discs.size} discs" else "", h.what.serial, inside).filter { it.isNotEmpty() }.joinToString(" · ")
        Found(console.id, h.file.path, h.title, note, if (h.what.problem == null) 0 else 20, h.what.problem)
    }

    fun search(picked: File, until: Long): List<Hit> {
        if (picked.isFile) {
            // One track of a disc stands for the disc.
            val beside = picked.parentFile?.listFiles().orEmpty().filter { it.isFile }
            val list = beside.firstOrNull { it != picked && it.extension.lowercase() in LISTS && picked.absolutePath in Lists.parts(it).map(File::getAbsolutePath) && Identify.of(it) != null }
            val file = list ?: picked
            val what = Identify.of(file) ?: return emptyList()
            return listOf(hit(file, what, discs(what.console, file, beside)))
        }
        if (VitaFiles.isGame(picked)) return listOfNotNull(Identify.vita(picked)?.let { hit(picked, it, emptyList()) })
        val files = ArrayList<File>()
        val folders = ArrayList<File>()   // a PS Vita game that is not packed
        var level = listOf(picked)
        repeat(DEPTH) {
            val next = ArrayList<File>()
            for (dir in level) for (f in dir.listFiles().orEmpty().sortedBy { it.name.lowercase() }) {
                if (files.size >= MOST || System.currentTimeMillis() > until) break
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) { if (VitaFiles.isGame(f)) folders += f else next += f } else if (f.extension.lowercase() in Identify.endings) files += f
            }
            level = next
        }
        val parts = files.filter { it.extension.lowercase() in LISTS }.flatMap(Lists::parts).mapTo(HashSet(), File::getAbsolutePath)
        val seen = HashSet<String>()
        val hits = ArrayList<Hit>()
        for (f in files) {
            if (System.currentTimeMillis() > until) break
            if (f.absolutePath in parts || f.absolutePath in seen) continue
            val what = Identify.of(f) ?: continue
            val discs = discs(what.console, f, files.filter { it.parentFile == f.parentFile && it.absolutePath !in parts })
            seen += discs.map(File::getAbsolutePath)
            hits += hit(discs.firstOrNull() ?: f, what, discs)
        }
        for (f in folders) if (System.currentTimeMillis() <= until) Identify.vita(f)?.let { hits += hit(f, it, emptyList()) }
        return hits
    }

    private fun hit(file: File, what: Identity, discs: List<File>): Hit = Hit(file, what, what.title.ifEmpty { title(if (file.name.equals("EBOOT.PBP", true)) file.parentFile?.name ?: file.name else file.name) }, discs)

    /** A core that reads no playlists has no way to the next disc: each one is a game there. */
    private fun discs(console: Console, file: File, beside: List<File>) = if ("m3u" in console.endings) together(file, beside) else emptyList()

    private val LISTS = setOf("m3u", "cue", "mds")
    private val DISC = Regex("(?i)[\\s_.-]*[(\\[]?\\b(?:disc|disk|cd)[\\s_]*([0-9]{1,2}|[a-d])(?:[\\s_]*of[\\s_]*\\d+)?\\b[)\\]]?")

    /** "Game (Disc 1).chd" and its other discs in the same folder, in their order. Empty for a game on one disc. */
    fun together(file: File, beside: List<File>): List<File> {
        fun rest(f: File) = DISC.find(f.name)?.let { f.name.removeRange(it.range).lowercase() }
        fun number(f: File) = DISC.find(f.name)?.groupValues?.get(1)?.lowercase()?.let { it.toIntOrNull() ?: (it[0] - 'a' + 1) } ?: 0
        val own = rest(file) ?: return emptyList()
        return (beside + file).distinct().filter { it.extension.equals(file.extension, ignoreCase = true) && rest(it) == own }.sortedBy(::number).takeIf { it.size > 1 }.orEmpty()
    }

    /** "Legend of Dragoon, The (USA) (Disc 1).chd" is "The Legend of Dragoon". */
    fun title(file: String): String {
        val base = file.substringBeforeLast('.')
        val plain = base.replace(DISC, " ").replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ").replace('_', ' ').replace(Regex("\\s+"), " ").trim(' ', '-', '.')
        val the = Regex("^(.*?), (The|A|An|Le|La|Les|Die|Der|Das)\\b(.*)$").find(plain)?.groupValues?.let { "${it[2]} ${it[1]}${it[3]}" } ?: plain
        return the.trim().ifEmpty { base }
    }

    fun add(ctx: Context, console: Console, found: Found): AddResult {
        val file = File(found.path)
        if (!file.isFile) return AddResult.failed("${file.name} is not there any more. Pick it again.")
        val hit = search(file, System.currentTimeMillis() + TIME_MS).firstOrNull()?.takeIf { it.what.console == console }
            ?: return AddResult.failed("${file.name} could not be read. The file may be damaged.")
        hit.what.problem?.let { return AddResult.failed(it) }
        val title = if (console == Console.PS2) Ps2Names.of(ctx, hit.what.serial) ?: hit.title else hit.title
        val new = Game(Library.id(console, hit.file.absolutePath), console, hit.file.absolutePath, title, hit.what.serial, discs = hit.discs.map(File::getAbsolutePath))
        val game = Library.same(Library.all(ctx), new)?.let { new.copy(id = it.id, name = it.name) } ?: new
        hit.what.icon?.takeIf { it.size > 8 && it[1] == 'P'.code.toByte() }?.let { runCatching { Dirs.icon(ctx, game.id).writeSafely(it) } }
        Library.put(ctx, game)
        return AddResult.added(ConsoleBridge.ref(ctx, game, null))
    }
}

/** The names of PlayStation 2 games by their number, from the list that the core comes with. */
internal object Ps2Names {
    fun of(ctx: Context, serial: String): String? {
        if (serial.isEmpty()) return null
        val list = File(Dirs.system(ctx, Console.PS2), "pcsx2/resources/GameIndex.yaml")
        return runCatching { list.useLines { of(it, serial) } }.getOrNull()
    }

    fun of(lines: Sequence<String>, serial: String): String? {
        var here = false
        for (line in lines) {
            if (!line.startsWith(" ") && line.isNotEmpty()) { if (here) return null; here = line.startsWith("$serial:") }
            else if (here) {
                val t = line.trim()
                if (t.startsWith("name-en:")) return clean(t.substringAfter(':'))
                if (t.startsWith("name:")) clean(t.substringAfter(':')).let { n -> if (n.all { it.code < 0x250 }) return n }   // else its English name follows
            }
        }
        return null
    }

    private fun clean(text: String) = text.trim().replace(Regex("\"\\s+#.*$"), "").trim('"').replace(Regex("\\s*\\[Disc \\d+ of \\d+]"), "").trim()
}
