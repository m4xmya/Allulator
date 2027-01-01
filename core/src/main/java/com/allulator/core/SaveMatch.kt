package com.allulator.core

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Finds out where files that a person picked belong among a game's saves, for the systems whose games keep them where they like
 * (Windows, macOS). All paths have "/" in them and are below the system's folder of the person.
 */
object SaveMatch {
    /**
     * @param picked the files by their place in what was picked; what was picked is the first part of each ("SaveGames/1.sav", or "1.sav" alone)
     * @param now the game's saves
     * @param roots the system's own folders that may hold saves ("AppData/Roaming")
     * @return each picked file with its place, or null when that cannot be told
     */
    fun place(picked: Collection<String>, now: Collection<String>, roots: List<String>): Map<String, String>? {
        if (picked.isEmpty()) return null
        // A copy of the whole path says it itself
        for (root in roots.sortedByDescending { it.length }) {
            val hits = picked.mapNotNull { p -> at(p, root)?.let { p to root + p.substring(it + root.length) } }
            if (hits.isNotEmpty()) return hits.toMap()
        }
        // The same names as now: most of the files say which folder is meant
        val byName = now.groupBy { it.substringAfterLast('/').lowercase(Locale.ROOT) }
        val votes = HashMap<Triple<Int, String, String>, MutableList<List<String>>>()
        for (p in picked) {
            val parts = p.split('/')
            for (n in byName[parts.last().lowercase(Locale.ROOT)].orEmpty()) for (skip in parts.indices) {
                val rest = parts.drop(skip).joinToString("/")
                val prefix = if (skip == 0) "" else parts.take(skip).joinToString("/") + "/"
                if (n.equals(rest, true) || n.endsWith("/$rest", true))
                    votes.getOrPut(Triple(skip, n.dropLast(rest.length), prefix)) { ArrayList() }.add(parts)
            }
        }
        votes.entries.groupBy { it.value.size }.maxByOrNull { it.key }?.value?.let { best ->
            // As much of the path as fits: "Slot1/a.sav" must not be taken for "Slot2/a.sav"
            val skip = best.minOf { it.key.first }
            val top = best.filter { it.key.first == skip }
            val bases = top.map { it.key.second }.distinctBy { it.lowercase(Locale.ROOT) }
            val prefixes = top.map { it.key.third }.distinctBy { it.lowercase(Locale.ROOT) }
            if (bases.size != 1 || prefixes.size != 1) return null
            val matched = top.flatMap { it.value }
            // Keep only the matched folder itself when other sibling folders sit next to it
            val deeper = if (matched.all { it.size > skip + 1 }) matched.map { it.take(skip + 1).joinToString("/") + "/" }.distinctBy { it.lowercase(Locale.ROOT) }.singleOrNull() else null
            return put(picked, skip, bases[0], deeper ?: prefixes[0])
        }
        // A folder of the same name (at the top or nested inside what was picked)
        val dirs = now.flatMapTo(LinkedHashSet()) { n -> n.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" } }
        val pickedDirs = picked.flatMapTo(LinkedHashSet()) { p -> p.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" } }
        val dirMatches = pickedDirs.mapNotNull { pd ->
            val seg = pd.substringAfterLast('/')
            dirs.filter { it.substringAfterLast('/').equals(seg, true) }.singleOrNull()?.let { pd to it }
        }
        val topMatches = dirMatches.filter { (pd, target) ->
            dirMatches.none { (otherPd, otherTarget) -> pd.startsWith("$otherPd/") && target.equals("$otherTarget/${pd.removePrefix("$otherPd/")}", true) }
        }
        if (topMatches.size == 1) {
            val (pd, target) = topMatches[0]
            return put(picked, pd.count { it == '/' } + 1, "$target/", "$pd/")
        }
        // The one folder with files of this kind
        val kinds = now.map(::kind).filter { it.isNotEmpty() }.toSet()
        val matching = picked.filter { kind(it).isNotEmpty() && kind(it) in kinds }
        if (matching.isNotEmpty()) {
            val matchedKinds = matching.map(::kind).toSet()
            val targetDirs = now.filter { kind(it) in matchedKinds }.map { it.substringBeforeLast('/', "") }.distinct()
            val sourceDirs = matching.map { it.substringBeforeLast('/', "") }.distinct()
            if (targetDirs.size == 1 && sourceDirs.size == 1) {
                val src = sourceDirs[0]
                val dst = targetDirs[0]
                return put(matching, if (src.isEmpty()) 0 else src.count { it == '/' } + 1, if (dst.isEmpty()) "" else "$dst/", if (src.isEmpty()) "" else "$src/")
            }
        }
        return null
    }

    private fun put(picked: Collection<String>, skip: Int, base: String, prefix: String = "") =
        picked.filter { prefix.isEmpty() || it.startsWith(prefix, ignoreCase = true) }
            .mapNotNull { p -> p.split('/').drop(skip).takeIf { it.isNotEmpty() }?.let { p to base + it.joinToString("/") } }
            .toMap().takeIf { it.isNotEmpty() }

    private fun kind(p: String) = p.substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.ROOT)

    private fun at(p: String, root: String): Int? =
        if (p.startsWith("$root/", true)) 0 else p.indexOf("/$root/", ignoreCase = true).takeIf { it >= 0 }?.plus(1)
}

/** What a person picked as a save, a file, a .zip or a folder, as files with their place in it. */
object SavePick {
    private const val MOST_FILES = 20_000
    private const val MOST_BYTES = 8L shl 30

    /** @param temp an empty folder for what is in a .zip. @throws IOException when it cannot be read or is far too large for saves */
    fun read(from: File, temp: File): Map<String, File> = when {
        from.isDirectory -> LinkedHashMap<String, File>().also { all ->
            var bytes = 0L
            for (f in from.walkTopDown()) if (f.isFile) {
                bytes += f.length()
                if (all.size >= MOST_FILES || bytes > MOST_BYTES) throw IOException("too large for saves")
                all[from.name + "/" + f.relativeTo(from).path.replace('\\', '/')] = f
            }
        }
        from.extension.equals("zip", true) -> LinkedHashMap<String, File>().also { all ->
            var bytes = 0L
            val top = temp.canonicalFile.toPath()
            ZipFile(from).use { z ->
                for (e in z.entries()) {
                    if (e.isDirectory) continue
                    val rel = e.name.replace('\\', '/').trimStart('/')
                    val to = File(temp, rel)
                    if (rel.split('/').any { it == ".." || it.isEmpty() } || !to.canonicalFile.toPath().startsWith(top)) throw IOException("${e.name} leads out of the file")
                    if (all.size >= MOST_FILES) throw IOException("too large for saves")
                    to.parentFile!!.mkdirs()
                    z.getInputStream(e).use { i -> to.outputStream().use { o ->
                        val b = ByteArray(1 shl 16)
                        while (true) { val n = i.read(b); if (n < 0) break; bytes += n; if (bytes > MOST_BYTES) throw IOException("too large for saves"); o.write(b, 0, n) }
                    } }
                    if (e.time > 0) to.setLastModified(e.time)
                    all[rel] = to
                }
            }
        }
        from.isFile -> mapOf(from.name to from)
        else -> throw IOException("$from is not there")
    }
}
