package com.allulator.core

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One folder on the phone for each game, "Games/<its name>", with everything of it in plain sight: the game, its saves, its shaders and
 * its logs, each in a folder that says so. It stays when Allulator is uninstalled, and a game that is added out of it again has its
 * saves and shaders at once.
 *
 * The files really are there. Where an engine only looks inside the app, [link] puts a way from there to here.
 */
object GameFolders {
    const val ROOT = "Games"
    const val GAME = "game"
    const val SAVES = "saves"
    const val SHADERS = "shaders"
    const val LOGS = "logs"
    const val STATES = "saved moments"
    const val CHEATS = "cheats"
    const val TEXTURES = "textures"
    /** What was in the place of something that was brought in. Nothing is deleted by bringing something in. */
    const val OLDER = "older"

    /** Says which engine a folder belongs to, so that the Mac game never gets the saves of the Windows one with the same name. */
    private const val MARK = ".allulator"
    private const val LIST = "game_folders"
    private const val TAG = "AllulatorFolders"

    // ---- which game has which folder ----

    private var read: Pair<Long, Map<String, String>>? = null

    private fun list(ctx: Context) = File(ctx.filesDir, LIST)

    /** Any process may ask: a game's own reads what the app wrote. */
    @Synchronized private fun all(ctx: Context): Map<String, String> {
        val f = list(ctx)
        val stamp = f.lastModified() xor (f.length() shl 24)
        read?.takeIf { it.first == stamp }?.let { return it.second }
        val now = if (f.isFile) f.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap() else emptyMap()
        read = stamp to now
        return now
    }

    /** The folder of the game with this [GameRef.uid], or null when its things are not in one. */
    @JvmStatic fun of(ctx: Context, uid: String): File? = all(ctx)[uid]?.let(::File)

    /** [name] in the game's folder, made if it is not there; null when the game has no folder or its storage is not in the phone. */
    @JvmStatic fun of(ctx: Context, uid: String, name: String): File? = of(ctx, uid)?.let { File(it, name) }?.takeIf { it.isDirectory || it.mkdirs() }

    @Synchronized fun set(ctx: Context, uid: String, folder: File) = write(ctx, all(ctx) + (uid to folder.path))
    @Synchronized fun forget(ctx: Context, uid: String) { if (uid in all(ctx)) write(ctx, all(ctx) - uid) }

    private fun write(ctx: Context, now: Map<String, String>) {
        val part = File(ctx.filesDir, "$LIST.part")
        part.outputStream().use { o -> o.write(now.entries.joinToString("") { "${it.key}\t${it.value}\n" }.toByteArray()); o.fd.sync() }
        Files.move(part.toPath(), list(ctx).toPath(), StandardCopyOption.REPLACE_EXISTING)
        read = null
    }

    // ---- its place ----

    /** A name every storage takes. */
    fun safe(title: String): String =
        title.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1f]+"), " ").replace(Regex("\\s+"), " ").trim(' ', '.').take(80).trim(' ', '.').ifEmpty { "Game" }

    private fun storage(near: File): File = PhoneSearch.roots().let { all -> all.firstOrNull { near.absoluteFile.toPath().startsWith(it.absoluteFile.toPath()) } ?: all.first() }

    /** The game's folder that [file] is in already, or null: <storage>/Games/<name>/game/… */
    fun around(file: File): File? {
        val root = File(storage(file), ROOT).absoluteFile
        val folder = generateSequence(file.absoluteFile) { it.parentFile }.firstOrNull { it.parentFile == root } ?: return null
        return folder.takeIf { file.absoluteFile.toPath().startsWith(File(it, GAME).toPath()) }
    }

    /**
     * A folder for a new game on the storage that [near] is on, so that moving it there takes no time. One that an earlier game of the same
     * name and engine left behind is taken again, with the saves in it.
     */
    fun make(ctx: Context, engine: EngineId, title: String, files: List<File>, base: File? = null): File {
        val near = files.firstOrNull() ?: PhoneSearch.roots().first()
        val root = base ?: File(storage(near), ROOT)
        val taken = all(ctx).values.toSet()
        fun free(f: File) = f.path !in taken && (!f.exists() || f.isDirectory && File(f, GAME).list().isNullOrEmpty() && (mark(f) == engine.key || mark(f) == null && f.list().isNullOrEmpty()))
        // The person has made a folder for this very game already
        near.absoluteFile.let { f -> listOfNotNull(f.takeIf { files.size == 1 && it.isDirectory && it.extension.lowercase() != "app" }, f.parentFile) }.firstOrNull { f ->
            f.absoluteFile.parentFile == root.absoluteFile && f.path !in taken && mark(f).let { it == null || it == engine.key } && File(f, GAME).list().isNullOrEmpty() &&
                (f == near.absoluteFile || PhoneSearch.sameGame(f.name, title) || f.listFiles().orEmpty().all { it.absoluteFile in files.map(File::getAbsoluteFile) })
        }?.let { return it }
        val name = safe(title)
        val kind = engine.title.removeSuffix(" game")
        val folder = (sequenceOf(name, "$name ($kind)") + generateSequence(2) { it + 1 }.map { "$name ($kind $it)" }).map { File(root, it) }.first(::free)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("${folder.path} could not be made")
        return folder
    }

    private fun mark(folder: File): String? = runCatching { File(folder, MARK).readText().trim() }.getOrNull()

    /** Takes a folder away that nothing was put into. */
    fun unmake(folder: File) {
        val inside = folder.listFiles().orEmpty()
        inside.filter { it.isDirectory && it.list().isNullOrEmpty() }.forEach { it.delete() }
        if (folder.list().orEmpty().all { it == MARK }) { File(folder, MARK).delete(); folder.delete() }
    }

    // ---- a game moves in ----

    /** What was moved, for finding a file again and for putting everything back. */
    class Moved(private val pairs: List<Pair<File, File>>) {
        /** Where [file] is now. */
        fun now(file: File): File {
            val f = file.absoluteFile
            val (from, to) = pairs.firstOrNull { f.toPath().startsWith(it.first.toPath()) } ?: return file
            return if (f == from) to else File(to, f.relativeTo(from).path)
        }
        val nothing get() = pairs.isEmpty()
        internal fun back() { for ((from, to) in pairs.reversed()) runCatching {
            if (!to.toPath().startsWith(from.toPath())) return@runCatching move(to, from)
            val aside = File(from.parentFile, ".${from.name}.moving")   // it was put into a folder inside itself
            move(to, aside); unmake(from); move(aside, from)
        }.onFailure { Log.e(TAG, "back to $from", it) } }
    }

    /**
     * Moves a game's own [files] to [folder]/game. One folder becomes that folder itself, unless its name says what it is ("Moon.app").
     * Either all of them are there in the end, or all are where they were.
     */
    fun moveGame(files: List<File>, folder: File, progress: Progress = Progress.None): Moved {
        val into = File(folder, GAME)
        val all = files.map { it.absoluteFile }
        if (!into.list().isNullOrEmpty()) throw IOException("${into.path} is not empty")
        val single = all.singleOrNull()?.takeIf { it.isDirectory && it.extension.lowercase() != "app" }
        into.delete()
        val done = ArrayList<Pair<File, File>>()
        try {
            if (single != null) { move(single, into, progress); done += single to into } else {
                if (!into.isDirectory && !into.mkdirs()) throw IOException("${into.path} could not be made")
                for (f in all) { val to = File(into, f.name); move(f, to, progress); done += f to to }
            }
        } catch (e: IOException) {
            Moved(done).back()
            throw e
        }
        return Moved(done)
    }

    /**
     * Adds a game and puts it into a folder of its own. A game that cannot be moved (a drive that is read only, one of Windows' own C: drive)
     * is played from where it is, and still has its folder for the rest.
     */
    fun add(ctx: Context, engine: GameEngine, found: Found, progress: Progress): AddResult {
        if (!engine.hasFolders) return engine.add(ctx, found, progress)
        val picked = File(found.path)
        val files = runCatching { engine.filesOf(ctx, found) }.onFailure { Log.w(TAG, "files of ${found.path}", it) }.getOrDefault(emptyList())
            ?: return engine.add(ctx, found, progress)
        val old = around(picked)
        val before = if (files.isEmpty() && old == null) engine.games(ctx).mapTo(HashSet()) { it.key } else emptySet()
        val folder = old ?: try { make(ctx, engine.id, found.title, files) } catch (e: IOException) { Log.w(TAG, "folder", e); return engine.add(ctx, found, progress) }
        val moved = if (old != null || files.isEmpty()) null else try {
            progress.step("Moving ${found.title} into its folder", -1)
            moveGame(files, folder, progress)
        } catch (e: IOException) { Log.w(TAG, "${found.path} stays where it is", e); null }
        if (progress.cancelled()) { moved?.back(); if (old == null) unmake(folder); return AddResult.cancelled() }
        val r = try { engine.add(ctx, if (moved == null) found else found.at(moved.now(picked).path), progress) } catch (e: Throwable) { moved?.back(); if (old == null) unmake(folder); throw e }
        val game = r.game
        if (game == null || game.key in before) { moved?.back(); if (old == null) unmake(folder); return r }   // one that was there already is moved only when the person asks for it
        settle(ctx, engine, game, folder, progress)
        return r
    }

    /** Whether the game's own sheet offers to put it into a folder. */
    fun offers(ctx: Context, engine: GameEngine, game: GameRef): Boolean = engine.hasFolders && of(ctx, game.uid) == null

    /** Puts a game of the library into a folder of its own. @return the game as it is known from now on, or why it stays */
    fun moveIn(ctx: Context, engine: GameEngine, game: GameRef, progress: Progress): Pair<GameRef?, String?> {
        val files = try { engine.filesOf(ctx, game) } catch (e: IOException) { return null to (e.message ?: "The game cannot be moved now.") }
        val old = files.firstOrNull()?.let(::around)
        val folder = try { old ?: make(ctx, engine.id, game.title, files) } catch (e: IOException) { return null to "The folder could not be made. Is there free space?" }
        var now = game
        if (old == null && files.isNotEmpty()) {
            progress.step("Moving ${game.title} into its folder", -1)
            val moved = try { moveGame(files, folder, progress) } catch (e: IOException) {
                Log.w(TAG, "${game.uid} stays where it is", e)
                unmake(folder)
                return null to (if (progress.cancelled()) "Nothing was moved." else "The game could not be moved. Is there free space, and can its folder be written to?")
            }
            now = runCatching { engine.moved(ctx, game, moved) }.onFailure { Log.e(TAG, "moved", it) }.getOrNull() ?: run {
                moved.back(); unmake(folder)
                return null to "The game could not be moved. It is where it was."
            }
        }
        return now to settle(ctx, engine, now, folder, progress)
    }

    /** [folder] is the game's from now on, and what it has inside the app moves there. @return what did not work, or null */
    fun settle(ctx: Context, engine: GameEngine, game: GameRef, folder: File, progress: Progress = Progress.None): String? {
        set(ctx, game.uid, folder)
        runCatching { File(folder, MARK).takeIf { !it.exists() }?.writeText(engine.id.key) }
        return runCatching { engine.settle(ctx, game, folder, progress) }.getOrElse { Log.e(TAG, "settle ${game.uid}", it); it.message ?: it.javaClass.simpleName }
    }

    // ---- moving ----

    /**
     * Moves a file or a folder to a place that is free. On one storage that takes no time. To another one it is copied, and what was
     * copied is compared before the first one goes.
     */
    fun move(from: File, to: File, progress: Progress = Progress.None) {
        if (to.exists()) throw FileAlreadyExistsException(to.path)
        val a = from.absoluteFile.toPath(); val b = to.absoluteFile.toPath()
        if (b.startsWith(a)) {   // a folder becomes a folder inside itself: Games/Zelda is to be Games/Zelda/game
            val aside = File(from.absoluteFile.parentFile, ".${from.name}.moving")
            move(from, aside, progress)
            try { to.absoluteFile.parentFile!!.mkdirs(); move(aside, to, progress) } catch (e: IOException) { from.delete(); move(aside, from); throw e }
            return
        }
        to.absoluteFile.parentFile?.mkdirs()
        try { Files.move(a, b, StandardCopyOption.ATOMIC_MOVE); return } catch (e: IOException) { if (!from.exists()) throw e }
        val size = size(from)
        if (to.absoluteFile.parentFile!!.usableSpace < size + SPARE) throw IOException("no space for $size bytes")
        val part = File("${to.path}.part")
        try {
            var done = 0L
            copyAll(from, part) { n -> done += n; if (progress.cancelled()) throw IOException("cancelled"); if (size > 0) progress.step("Moving ${from.name}", (done * 100 / size).toInt()) }
            if (size(part) != size) throw IOException("the copy of ${from.name} is not whole")
            Files.move(part.toPath(), b)
        } catch (e: IOException) { wipe(part); throw e }
        if (!wipe(from)) Log.w(TAG, "$from is still there beside its copy")
    }

    /** Deletes a file or a folder, and of a link only the link. Kotlin's own deleteRecursively goes through links and deletes what they lead to. */
    fun wipe(f: File): Boolean = !Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS) || runCatching { paths(f).asReversed().forEach(::unlinkOrDelete) }.isSuccess

    private fun unlinkOrDelete(p: Path) { if (links.read(p.toFile()) != null) links.remove(p.toFile()) else Files.delete(p) }

    private const val SPARE = 32L shl 20

    fun size(f: File): Long = if (f.isFile) f.length() else walk(f).filter { it.isFile }.sumOf { it.length() }

    /** Everything below [f]. Links are not followed. */
    private fun walk(f: File): List<File> = paths(f).map(Path::toFile)
    private fun paths(f: File): List<Path> = ArrayList<Path>().also { all ->
        fun go(p: Path) {
            all.add(p)
            if (links.read(p.toFile()) == null && Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) Files.newDirectoryStream(p).use { s -> s.sorted().forEach(::go) }
        }
        go(f.toPath())
    }

    private fun copyAll(from: File, to: File, wrote: (Long) -> Unit) {
        wipe(to)
        val buffer = ByteArray(1 shl 20)
        for (f in walk(from)) {
            if (links.read(f) != null) throw IOException("${f.path} is a link")
            val out = if (f == from) to else File(to, f.relativeTo(from).path)
            if (f.isDirectory) { if (!out.isDirectory && !out.mkdirs()) throw IOException("${out.path} could not be made"); continue }
            f.inputStream().use { i -> out.outputStream().use { o -> while (true) { val n = i.read(buffer); if (n < 0) break; o.write(buffer, 0, n); wrote(n.toLong()) }; o.fd.sync() } }
            out.setLastModified(f.lastModified())
        }
    }

    /** Whether nothing is in it that anyone would miss. */
    fun empty(dir: File): Boolean = !dir.exists() || dir.isDirectory && walk(dir).none { it.isFile || links.read(it) != null }

    private fun day() = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())

    /** A free name in the game's "older" folder. */
    fun older(folder: File, name: String): File = File(folder, OLDER).let { dir ->
        dir.mkdirs()
        generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$name ${day()}" else "$name ${day()} ($it)") }.first { !it.exists() }
    }

    /**
     * Brings what an engine has kept inside the app to the game's folder. What is in the folder already is the game's own from before
     * Allulator was installed anew, and stays: the other goes to "older".
     */
    fun bring(inside: File, outside: File, folder: File, progress: Progress = Progress.None) {
        if (!empty(inside)) {
            if (outside.isDirectory && empty(outside)) wipe(outside)
            move(inside, if (outside.exists()) older(folder, outside.name) else outside, progress)
        }
    }

    /**
     * Files and folders the person picked for this game do not stay behind outside: what they were taken from goes to the game's "older"
     * folder, once its content is in place. Without a folder for the game they stay where they are.
     */
    fun putAway(ctx: Context, uid: String, used: List<File>, name: String = "brought in") {
        val folder = of(ctx, uid) ?: return
        val outside = used.map { it.absoluteFile }.filter { f -> f.exists() && !f.toPath().startsWith(folder.absoluteFile.toPath()) && PhoneSearch.roots().any { f.toPath().startsWith(it.absoluteFile.toPath()) && f != it.absoluteFile } }
        if (outside.isEmpty()) return
        val to = older(folder, name)
        val top = outside.map { it.parentFile!!.toPath() }.reduce { a, b -> generateSequence(a) { it.parent }.first { b.startsWith(it) } }.toFile()
        for (f in outside) try {
            move(f, File(to, f.relativeTo(top).path))
            generateSequence(f.parentFile) { it.parentFile }.takeWhile { it != top && it.list().isNullOrEmpty() }.forEach { it.delete() }
        } catch (e: IOException) { Log.w(TAG, "$f stays where it is", e) }
        // The folder they were in, but never one of the phone's own
        if (top.list().isNullOrEmpty() && PhoneSearch.roots().none { top == it.absoluteFile || top.parentFile == it.absoluteFile }) top.delete()
    }

    // ---- ways from inside the app ----

    /** Makes and reads the ways; tests on a computer that has no links put their own here. */
    interface Links {
        fun make(at: File, to: File)
        /** Where the way at [at] leads, or null when there is none at that place. */
        fun read(at: File): File?
        /** Takes the way itself away, never what it leads to. */
        fun remove(at: File)
    }

    var links: Links = object : Links {
        override fun make(at: File, to: File) { Files.createSymbolicLink(at.toPath(), to.toPath()) }
        override fun read(at: File): File? = at.toPath().takeIf { Files.isSymbolicLink(it) }?.let { Files.readSymbolicLink(it).toFile() }
        override fun remove(at: File) { Files.delete(at.toPath()) }
    }

    /**
     * From now on the engine finds [outside] where it looks, at [inside]. What was at that place comes along ([bring]). A way that led to
     * another game's folder is turned.
     */
    fun link(inside: File, outside: File, folder: File) {
        val now = links.read(inside)
        if (now != null) {
            if (now.absoluteFile == outside.absoluteFile && outside.isDirectory) return
            links.remove(inside)
        } else if (inside.exists()) {
            bring(inside, outside, folder)
            if (inside.exists() && !wipe(inside)) throw IOException("${inside.path} is in the way")
        }
        if (!outside.isDirectory && !outside.mkdirs()) throw IOException("${outside.path} could not be made")
        inside.absoluteFile.parentFile!!.mkdirs()
        links.make(inside, outside)
    }

    /** Takes a way away again. What it leads to stays, and a folder that is no way stays too. */
    fun unlink(inside: File) { if (links.read(inside) != null) links.remove(inside) }

    /** Whether the engine may go through [file]: it is reached by a way of ours, or really is below [base]. */
    @JvmStatic fun within(file: File, base: File): Boolean {
        val real = runCatching { file.toPath().toRealPath() }.getOrElse { file.absoluteFile.toPath().normalize() }
        val top = runCatching { base.toPath().toRealPath(*emptyArray<LinkOption>()) }.getOrElse { base.absoluteFile.toPath().normalize() }
        return real.startsWith(top)
    }
}
