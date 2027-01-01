package com.winlator.cmod

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.PhoneSearch
import com.allulator.core.Progress
import com.allulator.core.SaveMatch
import com.allulator.core.SavePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.ui.library.formatBinarySize
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** "Search for game saves": where a Windows game's saves are, in its environment, beside its files and as copies on the phone. */
internal object WineSaves {
    enum class Kind { ENVIRONMENT, GAME_FOLDER, ARCHIVE, FOLDER }
    class Hit(val kind: Kind, val file: File, val bytes: Long, val changed: Long, val files: Int)

    /** Where Windows games keep their saves, below the user's folder. */
    private val PLACES = listOf("Documents/My Games", "Saved Games", "Documents", "AppData/LocalLow", "AppData/Local", "AppData/Roaming")
    private val FOLDERS = setOf("save", "saves", "saved", "savegame", "savegames", "savedgames", "savedata", "gamesaves", "userdata", "profile", "profiles")
    private const val CUSTOM = ".ludashi-save-folder/"   // GameSaveManager's mark for a folder that was entered by hand

    private fun user(game: Shortcut) = File(WineFiles.driveC(game.container), "users/${ImageFs.USER}")

    // ---- the search ----

    private class Known(val key: String, val at: Long, val hits: List<Hit>, val complete: Boolean)
    @Volatile private var known: Known? = null
    fun forget() { known = null }

    /** On the phone's storage. Kept for a while: the page is read again after every tap on it. */
    private fun onPhone(game: Shortcut, key: String): Known {
        known?.let { if (it.key == key && System.currentTimeMillis() - it.at < 180_000) return it }
        val names = names(game)
        val own = GameFolders.around(WineFiles.program(game) ?: File(""))   // what is in the game's own folder is no copy from elsewhere
        val found = PhoneSearch.find(enter = { it.absoluteFile != own && !isGameFolder(it, 0) }) { f -> if (f.absoluteFile == own) null else look(f, names) }
        return Known(key, System.currentTimeMillis(), found.hits.sortedByDescending { it.changed }, found.complete).also { known = it }
    }

    /** The names a save can go by: the game's, its program's, and those of the folders that are its saves already. */
    private fun names(game: Shortcut): List<String> =
        (listOf(WineLibrary.title(game), game.name) + listOfNotNull(WineFiles.program(game)?.nameWithoutExtension) + here(game).map { it.name }).distinct()

    fun look(file: File, names: List<String>): Hit? {
        if (names.none { PhoneSearch.sameGame(if (file.isDirectory) file.name else file.nameWithoutExtension, it) || PhoneSearch.sameGame(file.parentFile?.name.orEmpty(), it) && !file.isDirectory }) return null
        // the folder that Allulator puts its copies in has the game's name too: the copies in it are what is looked for
        if (file.isDirectory) return if (isGameFolder(file) || file.list().orEmpty().any { it == "save.json" || it.endsWith(".zip", true) }) null else measure(Kind.FOLDER, file).takeIf { it.files > 0 }
        return if (WineFiles.lower(file.extension) == "zip" && isCopy(file)) Hit(Kind.ARCHIVE, file, file.length(), file.lastModified(), 1) else null
    }

    /** A folder with programs in it is the game itself, which has the same name as its saves. */
    private fun isGameFolder(dir: File, depth: Int = 2): Boolean = dir.listFiles().orEmpty().any {
        if (it.isDirectory) depth > 0 && isGameFolder(it, depth - 1) else WineFiles.lower(it.extension).let { e -> e == "exe" || e == "dll" || e == "pak" }
    }

    /** A copy made here, or by another program that packs a Windows user's folder. */
    fun isCopy(zip: File): Boolean = try {
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            generateSequence { z.nextEntry }.take(50).any { e -> readable(e.name.replace('\\', '/').trimStart('/')) }
        }
    } catch (_: IOException) { false } catch (_: IllegalArgumentException) { false }

    /** Whether GameSaveManager puts a file of this name inside a copy where it belongs. */
    private fun readable(name: String): Boolean {
        if (name.startsWith(CUSTOM)) return true
        val parts = name.split('/')
        val below = if (parts.size > 3 && parts[0].equals("drive_c", true) && parts[1].equals("users", true)) parts.drop(3) else parts
        return below.size > 1 && (below[0] == "AppData" || below[0] == "Saved Games" || below[0] == "Documents")
    }

    /**
     * The part of a path from "AppData", "Saved Games" or "Documents" on, or null.
     *
     * @param path below the storage it is in. Android has a "Documents" of its own at the top, which says nothing about Windows.
     */
    fun place(path: String): String? {
        val parts = path.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        val app = parts.indices.lastOrNull { parts[it].equals("AppData", true) && parts.getOrNull(it + 1)?.lowercase() in setOf("local", "locallow", "roaming") && it + 2 < parts.size }
        val i = app ?: parts.indices.lastOrNull { val p = parts[it]; it < parts.lastIndex && (p.equals("Saved Games", true) || p.equals("My Games", true) || p.equals("Documents", true) && it > 0) } ?: return null
        return (if (parts[i].equals("My Games", true)) listOf("Documents") + parts.drop(i) else parts.drop(i)).joinToString("/")
    }

    /** The game's folders in its environment, the likeliest first. */
    fun here(game: Shortcut): List<File> {
        val user = user(game)
        val chosen = GameSaveManager.getSaveFolder(game)
        if (chosen.isNotEmpty()) return listOfNotNull(WineFiles.ignoringCase(WineFiles.driveC(game.container), chosen.substring(3).replace('\\', '/')))
        return GameSaveManager.rediscoverSaveRoots(game).map { File(user, it) }.filter { it.isDirectory }
    }

    private fun beside(game: Shortcut): List<File> {
        val folder = WineFiles.program(game)?.let { WineFiles.gameFolder(it) ?: it.parentFile } ?: return emptyList()
        return PhoneSearch.find(listOf(folder), limit = 6, timeMs = 3000) { f -> f.takeIf { it.isDirectory && PhoneSearch.plain(it.name) in FOLDERS && !isGameFolder(it) } }.hits
    }

    /** Folders in the environment that belong to no game by their name, for the person to know them by. */
    private fun others(game: Shortcut, not: List<File>): List<File> {
        val user = user(game)
        val skip = setOf("microsoft", "temp", "my games", "my music", "my pictures", "my videos", "templates", "crashdumps", "wine", "winetricks")
        return PLACES.flatMap { File(user, it).listFiles().orEmpty().toList() }
            .filter { it.isDirectory && !Files.isSymbolicLink(it.toPath()) && WineFiles.lower(it.name) !in skip && not.none { n -> WineFiles.within(it, n) || WineFiles.within(n, it) } }
            .map { it to measure(Kind.ENVIRONMENT, it) }.filter { it.second.files > 0 }.sortedByDescending { it.second.changed }.take(15).map { it.first }
    }

    private fun measure(kind: Kind, folder: File): Hit {
        var bytes = 0L; var changed = 0L; var files = 0
        for (f in folder.walkTopDown().maxDepth(8).onEnter { !Files.isSymbolicLink(it.toPath()) }) {
            if (!f.isFile) continue
            bytes += f.length(); changed = maxOf(changed, f.lastModified()); files++
            if (files >= 5000) break
        }
        return Hit(kind, folder, bytes, changed, files)
    }

    // ---- using what was found ----

    /** Puts a copy where the game reads its saves. Those of now are copied first, so that this can be undone. */
    fun use(game: Shortcut, hit: Hit): TaskResult {
        // Not the automatic copy: that one has a fixed name, and may be the very copy that is to be used
        val now = GameSaveManager.backup(game, false)
        if (!now.ok && now.error !in NOTHING_YET) return TaskResult.failed("The saves of now could not be copied first, so nothing was changed. Check the free space.")
        val undo = if (!now.ok) "" else " The ones from before are kept: \"Put the last copy back\" brings them back."
        return try {
            if (hit.kind == Kind.ARCHIVE) {
                val r = GameSaveManager.restore(game, hit.file)
                if (r.ok && r.fileCount > 0) TaskResult.done("${files(r.fileCount)} put in place.$undo")
                else TaskResult.failed(if (r.error == "Set the save folder before restoring this backup") "Enter the folder of the saves first." else "This copy could not be read.")
            } else {
                val to = target(game, hit.file) ?: return TaskResult.failed("It is not known where this game keeps its saves. Start the game once and save in it, then search again.")
                TaskResult.done("${files(copy(hit.file, to))} put in place.$undo")
            }
        } catch (e: IOException) {
            TaskResult.failed("The files could not be copied. Check the free space.")
        }
    }

    /** Copies the saves of now, before something takes their place. False when that did not work. */
    fun keep(game: Shortcut): Boolean = GameSaveManager.backup(game, false).let { it.ok || it.error in NOTHING_YET }

    // ---- bringing saves in ----

    /** Both rows, here and in the game's own sheet. */
    fun importing(ctx: Context, key: String, folder: Boolean, work: (Context, (Shortcut) -> TaskResult) -> TaskResult): Setting.Task? {
        val game = WineLibrary.open(ctx, key) ?: return null
        if (folder) return Setting.Task(
            "saveImportFolder", "Find save in folder", "Looks through a folder and its subfolders",
            pick = FilePick("Pick a folder to search for saves", true),
        ) { c, input, progress ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
            work(c) { g -> bringFromFolder(c, g, key, from, progress, work) }
        }
        val some = here(game).any { d -> d.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.any { it.isFile } }
        return Setting.Task("saveImport", "Import save", "",
            confirm = if (some) "The game's saves of now are copied first. Then these take their place." else null,
            pick = FilePick("Pick the save", false)) { c, input, progress ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
            progress.step("Putting the saves in place", -1)
            work(c) { g ->
                bring(c, g, from).also {
                    if (!it.ok) return@also
                    WineHome.turn(c, g)
                    GameFolders.putAway(c, WineHome.uid(key), listOf(from))
                }
            }
        }
    }

    /** Scans [folder] and its subfolders for saves of [game], without copying unrelated files or modifying [folder]. */
    private fun bringFromFolder(
        ctx: Context,
        game: Shortcut,
        key: String,
        folder: File,
        progress: Progress,
        work: (Context, (Shortcut) -> TaskResult) -> TaskResult,
    ): TaskResult {
        if (!folder.isDirectory) return TaskResult.failed("Pick a folder.")
        progress.step("Looking in ${folder.name}", -1)
        val names = names(game)
        val own = GameFolders.around(WineFiles.program(game) ?: File(""))?.canonicalFile
        val home = WineHome(ctx, game)
        val top = WineFiles.program(game)?.let { WineFiles.gameFolder(it) ?: it.parentFile }
        val now = home.files().keys + if (top == null) emptyList() else beside(game).flatMap { d -> d.walkTopDown().filter { it.isFile }.map { BESIDE + it.relativeTo(top).path.replace(File.separatorChar, '/') } }

        fun skip(d: File): Boolean = Files.isSymbolicLink(d.toPath()) || d.canonicalFile == own || isGameFolder(d, 0)
        fun matchZip(f: File): Hit? {
            if (!f.isFile || WineFiles.lower(f.extension) != "zip" || f.length() !in 22L..(512L shl 20)) return null
            look(f, names)?.let { return it }
            val entries = runCatching {
                ZipFile(f).use { z -> z.entries().asSequence().filter { !it.isDirectory }.take(500).map { it.name.replace('\\', '/').trimStart('/') }.toList() }
            }.getOrNull() ?: return null
            if (entries.isEmpty()) return null
            val fitsPath = SaveMatch.place(entries, now, WineHome.ROOTS)?.isNotEmpty() == true
            val namedInside = isCopy(f) && entries.any { e -> e.split('/').any { seg -> names.any { PhoneSearch.sameGame(seg, it) } } }
            return if (fitsPath || namedInside) Hit(Kind.ARCHIVE, f, f.length(), f.lastModified(), entries.size) else null
        }

        val scan = { f: File ->
            when {
                progress.cancelled() -> null
                f.isDirectory -> if (skip(f)) null else look(f, names)
                else -> matchZip(f)
            }
        }
        val direct = scan(folder)
        val r = if (direct != null) PhoneSearch.Result(listOf(direct), true) else PhoneSearch.find(
            roots = listOf(folder), limit = 40, timeMs = 30_000L, maxDepth = 14,
            enter = { !progress.cancelled() && !skip(it) },
            look = scan,
        )
        if (progress.cancelled()) return TaskResult.failed("Stopped. Nothing was changed.")
        val hits = pruneWineAncestors(r.hits.filter { it.file.exists() }).sortedByDescending { it.changed }

        if (hits.size == 1) {
            progress.step("Putting the saves in place", -1)
            return applyFound(ctx, game, hits.single()).also { if (it.ok) WineHome.turn(ctx, game) }
        }
        if (hits.size > 1) {
            val some = here(game).any { d -> d.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.any { it.isFile } }
            return TaskResult.open(Setting.Page("wine.save.in.${folder.path}", "Saves in ${folder.name}") { _ ->
                val items = hits.map { hit ->
                    val label = runCatching { hit.file.canonicalFile.relativeTo(folder.canonicalFile).path.replace('\\', '/') }.getOrDefault(hit.file.name).ifEmpty { hit.file.name }
                    val detail = listOfNotNull(size(hit), date(hit.changed)).joinToString()
                    Setting.Task(
                        "wine.save.pick.${hit.file.path}", label, detail, danger = some,
                        confirm = if (some) "The game's saves of now are copied first. Then these take their place." else null,
                    ) { c, _, p ->
                        p.step("Putting the saves in place", -1)
                        work(c) { g -> applyFound(c, g, hit).also { if (it.ok) WineHome.turn(c, g) } }
                    }
                }
                listOf(SettingsSection(Topic.SAVES, "Found in ${folder.name}", items, "Pick the save to copy into ${WineLibrary.title(game)}. The folder you searched is not changed."))
            })
        }

        // Fallback when nothing matched by game name or archive: match subfolders by the game's existing save files/names via SaveMatch
        val matched = matchFolderByExisting(ctx, game, folder, home, top, now, ::skip)
        if (matched != null) return matched.also { if (it.ok) WineHome.turn(ctx, game) }
        return TaskResult.failed(when {
            now.isEmpty() -> "No save for ${WineLibrary.title(game)} was found in ${folder.name}. Start the game and save in it once, so that Allulator knows where its saves belong, then try again."
            !r.complete -> "No save for ${WineLibrary.title(game)} was found, and ${folder.name} is too big to search all of it. Pick a folder closer to the save."
            else -> "No save for ${WineLibrary.title(game)} was found in ${folder.name}. Nothing was changed."
        })
    }

    private fun pruneWineAncestors(hits: List<Hit>): List<Hit> {
        if (hits.size < 2) return hits
        val paths = hits.map { hit -> runCatching { hit.file.canonicalPath }.getOrElse { hit.file.absolutePath } }
        return hits.filterIndexed { i, h ->
            if (!h.file.isDirectory) true else paths.indices.none { j -> j != i && paths[j].startsWith(paths[i] + File.separator) }
        }
    }

    private fun applyFound(ctx: Context, game: Shortcut, hit: Hit): TaskResult =
        if (hit.kind == Kind.ARCHIVE && !isCopy(hit.file)) bring(ctx, game, hit.file) else use(game, hit)

    private fun matchFolderByExisting(
        ctx: Context,
        game: Shortcut,
        folder: File,
        home: WineHome,
        top: File?,
        now: Collection<String>,
        skip: (File) -> Boolean,
    ): TaskResult? {
        if (now.isEmpty()) return null
        val picked = LinkedHashMap<String, File>()
        var bytes = 0L
        for (f in folder.walkTopDown().maxDepth(12).onEnter { !skip(it) }) {
            if (!f.isFile) continue
            bytes += f.length()
            if (picked.size >= 5_000 || bytes > (2L shl 30)) break
            picked[folder.name + "/" + f.relativeTo(folder).path.replace('\\', '/')] = f
        }
        if (picked.isEmpty()) return null
        val places = SaveMatch.place(picked.keys, now, WineHome.ROOTS)?.mapNotNull { (p, rel) ->
            (if (rel.startsWith(BESIDE)) File(top!!, rel.removePrefix(BESIDE)) else home.place(rel))?.let { picked.getValue(p) to it }
        }
        if (places.isNullOrEmpty()) return null
        if (!keep(game)) return TaskResult.failed("The saves of now could not be copied first, so nothing was changed. Check the free space.")
        return try {
            for ((f, to) in places) {
                to.parentFile!!.mkdirs()
                f.copyTo(to, overwrite = true)
                to.setLastModified(f.lastModified())
            }
            TaskResult.done("${files(places.size)} put in place.")
        } catch (e: IOException) {
            TaskResult.failed("The saves could not be read or copied. Check the free space.")
        }
    }

    private fun bring(ctx: Context, game: Shortcut, from: File): TaskResult {
        if (!from.isDirectory && WineFiles.lower(from.extension) == "zip" && isCopy(from)) return use(game, Hit(Kind.ARCHIVE, from, from.length(), from.lastModified(), 1))
        val temp = File(ctx.cacheDir, "wine-part-saves")
        try {
            GameFolders.wipe(temp)
            temp.mkdirs()
            val picked = SavePick.read(from, temp)
            val home = WineHome(ctx, game)
            // Some games keep their saves beside their program
            val top = WineFiles.program(game)?.let { WineFiles.gameFolder(it) ?: it.parentFile }
            val now = home.files().keys + if (top == null) emptyList() else beside(game).flatMap { d -> d.walkTopDown().filter { it.isFile }.map { BESIDE + it.relativeTo(top).path.replace(File.separatorChar, '/') } }
            val places = SaveMatch.place(picked.keys, now, WineHome.ROOTS)?.mapNotNull { (p, rel) ->
                (if (rel.startsWith(BESIDE)) File(top!!, rel.removePrefix(BESIDE)) else home.place(rel))?.let { picked.getValue(p) to it }
            }
            if (places.isNullOrEmpty()) return when {
                now.isEmpty() -> TaskResult.failed("Start the game and save in it once, so that Allulator knows where its saves belong. Then try again.")
                else -> TaskResult.failed("There are no saves of ${WineLibrary.title(game)} in ${if (from.isDirectory) "this folder" else "this file"}.")
            }
            if (!keep(game)) return TaskResult.failed("The saves of now could not be copied first, so nothing was changed. Check the free space.")
            for ((f, to) in places) {
                to.parentFile!!.mkdirs()
                f.copyTo(to, overwrite = true)
                to.setLastModified(f.lastModified())
            }
            return TaskResult.done("${files(places.size)} put in place.")
        } catch (e: IOException) {
            return TaskResult.failed("The saves could not be read or copied. Check the free space.")
        } finally {
            GameFolders.wipe(temp)
        }
    }

    private const val BESIDE = "beside/"

    private val NOTHING_YET = setOf("No save files to back up", "Wine profile not found", "The configured save folder does not exist")
    private fun files(count: Int) = if (count == 1) "1 file was" else "$count files were"

    /** Where a folder from the phone belongs: the place its own path names, or the game's folder. */
    private fun target(game: Shortcut, from: File): File? {
        val chosen = GameSaveManager.getSaveFolder(game).isNotEmpty()
        val here = here(game)
        if (chosen) return here.firstOrNull()
        val storage = PhoneSearch.roots().firstOrNull { WineFiles.within(from, it) }
        place(if (storage == null) from.path else from.relativeTo(storage).path)?.let { return File(user(game), it) }
        return here.firstOrNull { it.name.equals(from.name, true) } ?: here.singleOrNull()
    }

    private fun copy(from: File, to: File): Int {
        var count = 0
        for (f in from.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }) {
            val out = File(to, f.relativeTo(from).path)
            if (f.isDirectory) { if (!out.isDirectory && !out.mkdirs()) throw IOException("folder") } else if (f.isFile) { f.copyTo(out, overwrite = true); out.setLastModified(f.lastModified()); count++ }
        }
        return count
    }

    // ---- the page ----

    fun page(key: String, work: (Context, (Shortcut) -> TaskResult) -> TaskResult) =
        Setting.Page("saveSearch", "Search for game saves") { c -> WineLibrary.open(c, key)?.let { rows(it, key, work) }.orEmpty() }

    private fun rows(game: Shortcut, key: String, work: (Context, (Shortcut) -> TaskResult) -> TaskResult): List<SettingsSection> {
        val here = here(game)
        val chosen = GameSaveManager.getSaveFolder(game).isNotEmpty()
        val phone = onPhone(game, key)
        val mine = here.map { measure(Kind.ENVIRONMENT, it) }
        fun words(hit: Hit) = listOfNotNull(size(hit), date(hit.changed)).joinToString()
        fun where(f: File) = WineFiles.words(f, game.container)
        fun use(hit: Hit) = Setting.Task("save_use_${hit.file.path}", hit.file.name, "${where(hit.file.parentFile ?: hit.file)}\n${words(hit)}", "Use", danger = true,
            confirm = "The game's saves of now are copied first. Then these take their place.") { c, _, progress ->
            progress.step("Putting the saves in place", -1)
            work(c) { use(it, hit) }
        }
        return listOf(
            SettingsSection(Topic.SAVES, "This game's saves", mine.map { Setting.Info("save_here_${it.file.path}", it.file.name, "${where(it.file)}\n${words(it)}") }
                .ifEmpty { listOf(Setting.Info("save_none", "None found", "Play the game and save in it, or choose its folder below.")) }),
            SettingsSection(Topic.SAVES, "Beside the game", beside(game).map { val h = measure(Kind.GAME_FOLDER, it); Setting.Info("save_beside_${it.path}", it.name, "${where(it)}\n${words(h)}") },
                "These are part of the game's own folder. Copying the folder copies them too."),
            SettingsSection(Topic.SAVES, "Copies on this phone", phone.hits.map(::use), if (phone.complete) "" else "The phone has very many files. Not all of them could be looked at."),
            SettingsSection(Topic.SAVES, "Other folders in this Windows", if (chosen) emptyList() else others(game, here).map { f ->
                Setting.Task("save_choose_${f.path}", f.name, "${where(f)}\n${words(measure(Kind.ENVIRONMENT, f))}", "Choose", confirm = "This becomes the folder of the game's saves. Copies are made of it from now on.") { c, _, _ ->
                    work(c) { g ->
                        GameSaveManager.setLocations(g, "C:\\" + f.relativeTo(WineFiles.driveC(g.container)).path.replace('/', '\\'), GameSaveManager.getBackupLocation(g))
                        TaskResult.done("Chosen.")
                    }
                }
            }, "Is one of them this game's? Then choose it."),
            SettingsSection(Topic.SAVES, "", listOf(Setting.Task("save_again", "Search again") { _, _, _ -> forget(); TaskResult.done() })),
        ).filter { it.items.isNotEmpty() }
    }

    private fun size(hit: Hit) = formatBinarySize(hit.bytes) + if (hit.kind == Kind.ARCHIVE) "" else if (hit.files == 1) " in 1 file" else " in ${hit.files} files"
    private fun date(time: Long) = if (time <= 0) null else DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.ENGLISH).format(Date(time))
}
