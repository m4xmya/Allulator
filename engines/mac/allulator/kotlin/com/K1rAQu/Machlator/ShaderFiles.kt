package com.K1rAQu.Machlator

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/**
 * What the runtime recorded of a game's shaders (<data>/shader_cache/pso_library), as one file to keep or to take to another phone.
 * It is written down there independent of the GPU driver and of the translator's version:
 *  - fn_<key>.bin: one shader function as the game gave it (metal_runtime_pso_library.inl, PsoLibFnHeader); the key is made from the content
 *  - states.txt: one line for each pipeline, which names its functions by key (psolib_graphics_line, parse_warm_state)
 *  - vulkan_pipelines.bin: the same for a game that brings its own Vulkan layer (mvk/pipeline_book.cpp)
 * Nothing else goes in or is taken: what a driver compiled (vk_pipeline_cache.*) only fits the phone it was made on. hot.txt, the runtime's
 * note on what to build first, is about one phone's last run and stays out too.
 */
internal object ShaderFiles {
    const val FORMAT = "allulator-mac-shaders"
    const val VERSION = 1
    const val MANIFEST = "manifest.json"
    const val STATES = "states.txt"
    const val BOOK = "vulkan_pipelines.bin"
    private val FUNCTION = Regex("fn_([0-9a-f]{16})\\.bin")

    private const val MANIFEST_MOST = 64L shl 10
    private const val STATES_MOST = 64L shl 20
    private const val FUNCTION_MOST = 64L shl 20
    private const val BOOK_MOST = 1L shl 30        // the runtime's own limit (File::kMost)
    private const val ALL_MOST = 4L shl 30
    private const val ENTRIES_MOST = 300_000

    class Info(val bundleId: String, val title: String, val version: String, val created: Long, val pipelines: Int, val functions: Int)
    /** The file is not one of ours, or not whole; the message is for the log. */
    class Bad(message: String) : IOException(message)

    // ---- what is there ----

    /** How many pipelines are recorded in [dir]. */
    fun count(dir: File): Int {
        val states = File(dir, STATES).takeIf { it.isFile }?.useLines { l -> l.count { functionsOf(it) != null } } ?: 0
        return states + (records(File(dir, BOOK))?.count { it.isPipeline } ?: 0)
    }

    private fun functions(dir: File): Map<String, File> =
        dir.listFiles().orEmpty().mapNotNull { f -> FUNCTION.matchEntire(f.name)?.let { it.groupValues[1] to f } }.toMap()

    // ---- out ----

    fun write(dir: File, out: OutputStream, bundleId: String, title: String, version: String, step: (Int) -> Boolean) {
        val fns = functions(dir).filterValues { it.length() in HEADER..FUNCTION_MOST }
        val lines = File(dir, STATES).takeIf { it.isFile }?.useLines { l -> l.filter { s -> functionsOf(s)?.all { it in fns } == true }.toCollection(LinkedHashSet()) }.orEmpty()
        val book = File(dir, BOOK)
        val records = records(book).orEmpty()
        if (lines.isEmpty() && records.none { it.isPipeline }) throw Bad("nothing recorded")
        val zip = ZipOutputStream(out)
        zip.putNextEntry(ZipEntry(MANIFEST))
        zip.write(JSONObject().put("format", FORMAT).put("version", VERSION).put("bundleId", bundleId).put("gameTitle", title).put("gameVersion", version)
            .put("created", System.currentTimeMillis()).put("pipelines", lines.size + records.count { it.isPipeline }).put("functions", fns.size).toString(1).toByteArray())
        zip.closeEntry()
        if (lines.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(STATES))
            for (l in lines) zip.write("$l\n".toByteArray())
            zip.closeEntry()
        }
        if (records.isNotEmpty()) {
            zip.putNextEntry(ZipEntry(BOOK))
            zip.write(BOOK_MAGIC)
            RandomAccessFile(book, "r").use { f -> for (r in records) zip.write(r.bytes(f)) }
            zip.closeEntry()
        }
        var n = 0
        for ((_, f) in fns) {
            if (n++ % 64 == 0 && !step(n * 100 / fns.size)) return
            zip.putNextEntry(ZipEntry(f.name))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
        zip.finish()
        zip.flush()
    }

    // ---- in ----

    /** What the file says it is; null when it is not one of ours. Quick: only the list of its entries and the manifest are read. */
    fun info(file: File): Info? = runCatching { ZipFile(file).use { info(it) } }.getOrNull()

    private fun info(zip: ZipFile): Info? {
        val entry = zip.getEntry(MANIFEST)?.takeIf { it.size in 1..MANIFEST_MOST } ?: return null
        val o = runCatching { JSONObject(zip.getInputStream(entry).use { read(it, MANIFEST_MOST) }.toString(Charsets.UTF_8)) }.getOrNull() ?: return null
        if (o.optString("format") != FORMAT || o.optInt("version") != VERSION) return null
        return Info(o.optString("bundleId"), o.optString("gameTitle"), o.optString("gameVersion"), o.optLong("created"), o.optInt("pipelines"), o.optInt("functions"))
    }

    /**
     * Adds what [file] has and [dir] lacks, and takes nothing away. Everything is unpacked into [temp] and checked first; [Bad] leaves [dir]
     * as it was. The functions go in before the lines that name them, so that a stop in between leaves nothing that points nowhere.
     *
     * @param step false stops it, before anything was added
     * @return how many pipelines are new, or -1 when it was stopped
     */
    fun merge(file: File, bundleId: String, dir: File, temp: File, step: (Int) -> Boolean): Int {
        temp.deleteRecursively()
        if (!temp.mkdirs()) throw IOException("no folder")
        try {
            val had = functions(dir).keys
            val new = LinkedHashMap<String, File>()
            val lines = LinkedHashSet<String>()
            var hasBook = false
            ZipFile(file).use { zip ->
                if (info(zip)?.bundleId != bundleId) throw Bad("not for this game")
                val entries = zip.entries().toList()
                if (entries.size > ENTRIES_MOST || entries.distinctBy { it.name }.size != entries.size) throw Bad("entries: ${entries.size}")
                for (e in entries) if (e.name != MANIFEST && e.name != STATES && e.name != BOOK && !FUNCTION.matches(e.name)) throw Bad("name ${e.name.take(60)}")
                var total = 0L
                entries.forEachIndexed { i, e ->
                    if (i % 64 == 0 && !step(i * 100 / entries.size)) return -1
                    val key = FUNCTION.matchEntire(e.name)?.groupValues?.get(1)
                    if (e.name == MANIFEST || key != null && key in had) return@forEachIndexed
                    val out = File(temp, e.name)
                    val most = when (e.name) { STATES -> STATES_MOST; BOOK -> BOOK_MOST; else -> FUNCTION_MOST }
                    total += zip.getInputStream(e).use { copy(it, out, minOf(most, ALL_MOST - total)) }
                    if (key != null) new[key] = out else if (e.name == BOOK) hasBook = true
                }
            }
            for ((key, f) in new) checkFunction(key, f, had, new.keys)
            File(temp, STATES).takeIf { it.isFile }?.forEachLine { l ->
                val fns = functionsOf(l) ?: throw Bad("line ${l.take(60)}")
                if (fns.any { it !in had && it !in new }) throw Bad("a line without its function")
                lines += l
            }
            val book = if (hasBook) File(temp, BOOK) else null
            val theirs = book?.let { records(it, whole = true) ?: throw Bad("no book") }.orEmpty()
            if (book != null) RandomAccessFile(book, "r").use { f -> theirs.forEach { it.check(f) } }

            dir.mkdirs()
            // ---- from here on something changes ----
            for ((key, f) in new) move(f, File(dir, "fn_$key.bin"))
            var added = addLines(File(dir, STATES), lines, File(temp, "states.new"))
            if (book != null) added += addRecords(File(dir, BOOK), book, theirs, File(temp, "book.new"))
            return added
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun addLines(to: File, lines: Set<String>, temp: File): Int {
        val old = if (to.isFile) to.readText() else ""
        val missing = lines - old.lineSequence().toSet()
        if (missing.isEmpty()) return 0
        temp.bufferedWriter().use { w ->
            w.write(old)
            if (old.isNotEmpty() && !old.endsWith("\n")) w.write("\n")  // cut off when the game was killed
            for (l in missing) { w.write(l); w.write("\n") }
        }
        move(temp, to)
        return missing.size
    }

    private fun addRecords(to: File, from: File, theirs: List<Record>, temp: File): Int {
        val mine = records(to).orEmpty()
        val ids = mine.mapTo(HashSet()) { it.id }
        val missing = theirs.filter { ids.add(it.id) }
        if (missing.isEmpty()) return 0
        if (mine.sumOf { it.length } + missing.sumOf { it.length } + BOOK_MAGIC.size > BOOK_MOST) return 0
        temp.outputStream().buffered().use { out ->
            out.write(BOOK_MAGIC)
            if (mine.isNotEmpty()) RandomAccessFile(to, "r").use { f -> mine.forEach { out.write(it.bytes(f)) } }
            RandomAccessFile(from, "r").use { f -> missing.forEach { out.write(it.bytes(f)) } }
        }
        move(temp, to)
        return missing.count { it.isPipeline }
    }

    private fun move(from: File, to: File) { Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING) }

    private fun copy(from: InputStream, to: File, most: Long): Long {
        val buf = ByteArray(1 shl 16)
        var n = 0L
        to.outputStream().use { out ->
            while (true) {
                val r = from.read(buf)
                if (r < 0) return n
                n += r
                if (n > most) throw Bad("too large: ${to.name}")
                out.write(buf, 0, r)
            }
        }
    }

    private fun read(from: InputStream, most: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val r = from.read(buf)
            if (r < 0) return out.toByteArray()
            out.write(buf, 0, r)
            if (out.size() > most) throw Bad("too large")
        }
    }

    // ---- a function: PsoLibFnHeader (magic, version, stage, name_len, bitcode_len, hash[32]), its name, its code ----

    private const val HEADER = 52L
    private const val MAGIC = 0x464C5350  // "PSLF"
    private const val OWN_CODE = 1
    /** A function linked of others: in place of code, the keys of those, 8 bytes each. */
    private const val LINKED = 2
    private val STAGES = setOf(0, 1, 2, 4, 6)
    private const val PRIME = 0x100000001b3L

    private fun checkFunction(key: String, f: File, had: Set<String>, new: Set<String>) {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        if (b.capacity() < HEADER || b.getInt(0) != MAGIC) throw Bad("$key: no function")
        val version = b.getInt(4)
        val stage = b.getInt(8)
        val name = b.getInt(12)
        val code = b.getInt(16)
        if (version !in OWN_CODE..LINKED || stage !in STAGES || name !in 0..4095 || code < 0 || HEADER + name + code != b.capacity().toLong()) throw Bad("$key: header")
        val at = HEADER.toInt() + name
        val made = if (version == OWN_CODE) {
            var h = -0x340d631b7bdddcdbL  // FNV-1a, 0xcbf29ce484222325
            h = (h xor stage.toLong()) * PRIME
            for (i in HEADER.toInt() until b.capacity()) h = (h xor (b.get(i).toLong() and 0xff)) * PRIME
            h
        } else {
            if (code < 16 || code % 8 != 0) throw Bad("$key: links")
            val parts = (0 until code / 8).map { b.getLong(at + it * 8) }
            if (parts.any { p -> hex(p).let { it !in had && it !in new } }) throw Bad("$key: a linked function is missing")
            parts.drop(1).fold(parts[0]) { k, p -> (0 until 8).fold(k) { h, i -> (h xor (p ushr (8 * i) and 0xff)) * PRIME } }
        }
        if (hex(if (made == 0L) 1L else made) != key) throw Bad("$key: content")
    }

    private fun hex(v: Long) = "%016x".format(v)

    // ---- a line of states.txt ----

    private val VERTEX = Regex("V2:(d[0-9a-f]{1,8},|b\\d{1,9}\\.\\d{1,9}\\.[01],|a\\d{1,9}\\.\\d{1,9}\\.\\d{1,10}\\.\\d{1,9},)*")
    private val KEY = Regex("[0-9a-f]{16}")
    private const val NONE = "0000000000000000"
    /** The samples a pixel of a multisampled pass. */
    private val SAMPLES = setOf("MS2", "MS4", "MS8")

    /** The functions a line needs; null for a line the runtime would not read, or with numbers no driver should be given. */
    fun functionsOf(line: String): List<String>? {
        if (line.length > 2000) return null  // the runtime's buffer
        val t = line.split(' ')
        fun num(i: Int, range: LongRange) = t.getOrNull(i)?.takeIf { it.length in 1..10 && it.all { c -> c in '0'..'9' } }?.toLong()?.let { it in range } == true
        fun format(i: Int) = num(i, 0L..1_100_000_000L)
        fun blend(i: Int) = num(i, 0L..1L) && (1..2).all { num(i + it, 0L..18L) } && num(i + 3, 0L..4L) && (4..5).all { num(i + it, 0L..18L) } &&
            num(i + 6, 0L..4L) && num(i + 7, 0L..15L)
        fun keys(n: Int) = t.subList(1, 1 + n).takeIf { l -> l.all { KEY.matches(it) } }?.filter { it != NONE }
        fun tail(from: Int): Boolean {
            var i = from
            if (t.getOrNull(i) == "DC") i++
            if (t.getOrNull(i) == "AC") i++
            if (t.getOrNull(i) in SAMPLES) i++
            if (t.getOrNull(i)?.startsWith("V2:") == true) { if (!VERTEX.matches(t[i])) return false; i++ }
            return i == t.size
        }
        return when (t[0]) {
            "U" -> if (t.size == 5 && (2..4).all { num(it, 1L..65536L) }) keys(1)?.takeIf { it.isNotEmpty() } else null
            "R" -> {
                val n = if (t.size >= 6 && num(5, 0L..8L)) t[5].toInt() else return null
                if (num(3, 0L..1L) && format(4) && (0 until n).all { format(6 + it * 9) && blend(7 + it * 9) } && tail(6 + n * 9)) keys(2) else null
            }
            "G" -> if (t.size >= 13 && num(3, 0L..1L) && format(4) && blend(5) && tail(13)) keys(2) else null
            else -> null
        }
    }

    // ---- vulkan_pipelines.bin: a magic, then records of 48 bytes with their content behind them ----

    private val BOOK_MAGIC = "MLBOOK01".toByteArray()
    private const val RECORD = 48
    private const val RECORD_MAGIC = 0x43455242  // "BREC"
    private const val DRAWN = 8
    private const val CONTENT_MOST = 128 shl 20

    private class Record(val at: Long, val kind: Int, val stored: Int, val size: Int, val id: Pair<Long, Long>) {
        val isPipeline get() = kind == 6 || kind == 7
        val length get() = RECORD + stored.toLong()
        fun bytes(f: RandomAccessFile) = ByteArray(length.toInt()).also { f.seek(at); f.readFully(it) }

        /** The content is what its name was made from. */
        fun check(f: RandomAccessFile) {
            if (kind == DRAWN) { if (size != 0 || stored != 0) throw Bad("book: drawn"); return }
            if (stored > size || size > CONTENT_MOST) throw Bad("book: size $size")
            val packed = bytes(f)
            val raw = if (stored == size) packed.copyOfRange(RECORD, packed.size) else ByteArray(size).also { out ->
                val z = Inflater()
                try {
                    z.setInput(packed, RECORD, stored)
                    var n = 0
                    while (n < size) n += z.inflate(out, n, size - n).also { if (it == 0) throw Bad("book: packing") }
                } catch (x: java.util.zip.DataFormatException) {
                    throw Bad("book: packing")
                } finally {
                    z.end()
                }
            }
            if (idOf(kind, raw, raw.size) != id) throw Bad("book: content")
        }
    }

    /** The whole records of a book in their order; null when it is none. As the runtime reads it, what follows a broken record does not count; [whole]: is not allowed. */
    private fun records(book: File, whole: Boolean = false): List<Record>? {
        if (!book.isFile) return null
        RandomAccessFile(book, "r").use { f ->
            val size = f.length()
            val head = ByteArray(8)
            if (size < 8 || size > BOOK_MOST) return null
            f.readFully(head)
            if (!head.contentEquals(BOOK_MAGIC)) return null
            val out = ArrayList<Record>()
            val b = ByteArray(RECORD)
            val n = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
            var at = 8L
            while (at + RECORD <= size) {
                f.seek(at)
                f.readFully(b)
                val stored = n.getInt(8)
                if (n.getInt(0) != RECORD_MAGIC || n.getLong(40) != checkOf(b) || n.getInt(4) !in 1..DRAWN || stored < 0 || n.getInt(12) < 0 || at + RECORD + stored > size) break
                out += Record(at, n.getInt(4), stored, n.getInt(12), n.getLong(24) to n.getLong(32))
                at += RECORD + stored
            }
            return if (whole && at != size) null else out
        }
    }

    /** A record's own check, which stands last in it. */
    fun checkOf(record: ByteArray): Long = idOf(0, record, 40).first

    /** pipeline_book.cpp, id_of. */
    private fun idOf(kind: Int, raw: ByteArray, size: Int): Pair<Long, Long> {
        val b = ByteBuffer.wrap(raw, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        var x = -0x61c8864680b583ebL + kind                      // 0x9E3779B97F4A7C15
        var y = -0x3d4d51c2d82b14b1L xor size.toLong()           // 0xC2B2AE3D27D4EB4F
        fun mix(w: Long) {
            x = (x xor w * -0x783c846eeebdac2bL).rotateLeft(31) * 0x4cf5ad432745937fL                       // 0x87c37b91114253d5
            y = ((y + w * -0x604de39ae16720dbL).rotateLeft(29) xor x) * 0x165667B19E3779F9L                 // 0x9FB21C651E98DF25
        }
        while (b.remaining() >= 8) mix(b.getLong())
        var last = 0L
        var shift = 0
        while (b.hasRemaining()) { last = last or ((b.get().toLong() and 0xff) shl shift); shift += 8 }
        mix(last)
        val one = stir(x + y)
        val two = stir(y xor x.rotateLeft(17))
        return if (one == 0L && two == 0L) 1L to 0L else one to two
    }

    private fun stir(v: Long): Long {
        var h = v
        h = (h xor (h ushr 33)) * -0xae502812aa7333L       // 0xff51afd7ed558ccd
        h = (h xor (h ushr 33)) * -0x3b314601e57a13adL     // 0xc4ceb9fe1a85ec53
        return h xor (h ushr 33)
    }
}
