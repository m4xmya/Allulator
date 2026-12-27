package com.winlator.cmod

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import android.util.Log
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Progress
import com.allulator.core.TaskResult
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.ExeIconExtractor
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.MSLink
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The Windows games: one .desktop file each, on the desktop of the environment (container) they run in. A game's key is the path of
 * that file. It stays the same when the game gets a new name (kept in [TITLE]) or moves to another environment (kept in [KEY]).
 */
internal object WineLibrary {
    private const val TAG = "WineLibrary"
    private const val PREFS = "allulator_wine"
    private const val DEFAULT_ENVIRONMENT = "default_environment"
    private const val UNFINISHED = ".adding"

    const val TITLE = "allulatorTitle"
    const val KEY = "allulatorKey"
    const val LAST_RUN = "lastRunAt"

    const val BUSY = "A Windows game is running, or its files are being changed. Close the game and try again."

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---- environments ----

    fun manager(ctx: Context): ContainerManager = ContainerManager(ctx.applicationContext)

    fun containers(ctx: Context): List<Container> = try {
        manager(ctx).containers.sortedBy { it.id }
    } catch (t: RuntimeException) {
        Log.e(TAG, "containers", t)
        emptyList()
    }

    /** The environment that new games go to. The person is not asked for it. */
    fun defaultContainer(ctx: Context, all: List<Container> = containers(ctx)): Container? {
        val id = prefs(ctx).getInt(DEFAULT_ENVIRONMENT, 0)
        return all.firstOrNull { it.id == id } ?: all.minByOrNull { it.id }
    }

    fun setDefaultContainer(ctx: Context, id: Int) = prefs(ctx).edit().putInt(DEFAULT_ENVIRONMENT, id).apply()

    /** Runs [work] while no game can start in the environment. @return null when it is in use */
    fun <T : Any> editing(id: Int, work: () -> T): T? {
        if (!ContainerSessionGate.edit(id)) return null
        try { return work() } finally { ContainerSessionGate.edited(id) }
    }

    /** "/home/xuser-1": the environment's folder as Linux programs inside the image see it. */
    fun home(ctx: Context, container: Container): String {
        val image = WineFiles.unix(ImageFs.find(ctx).rootDir)
        val root = WineFiles.unix(container.rootDir)
        return if (root.startsWith(image)) root.substring(image.length) else ImageFs.HOME_PATH
    }

    // ---- reading ----

    fun games(ctx: Context): List<GameRef> {
        val all = containers(ctx)
        return all.flatMap { c -> shortcuts(ctx, c).map { ref(it, all.size > 1) } }
    }

    /** One broken file must not take the others with it. */
    fun shortcuts(ctx: Context, container: Container): List<Shortcut> {
        val files = container.desktopDir.listFiles().orEmpty().sortedBy { it.name }
        val out = ArrayList<File>()
        for (f in files) when (WineFiles.lower(f.extension)) {
            "desktop" -> out += f
            "lnk" -> {   // an installer's own shortcut
                val desktop = File(f.parentFile, f.name.dropLast(4) + ".desktop")
                if (!desktop.exists() && !isJunk(f.nameWithoutExtension) && runCatching { MSLink.createDesktopFile(f, ctx) }.isSuccess && desktop.isFile) out += desktop
            }
        }
        return out.mapNotNull { f ->
            runCatching { Shortcut(container, f) }.onFailure { Log.w(TAG, f.name, it) }.getOrNull()?.takeIf { !it.path.isNullOrBlank() }
        }
    }

    private fun isJunk(name: String) = Regex("(?i)uninstall|read ?me|manual|website|web site|license|support").containsMatchIn(name)

    fun key(shortcut: Shortcut): String = shortcut.getExtra(KEY).ifEmpty { shortcut.file.path }

    /** The game with [key], read anew from its file, or null when it is gone. */
    fun open(ctx: Context, key: String): Shortcut? {
        val all = containers(ctx)
        val file = File(key)
        if (file.isFile) {
            all.firstOrNull { it.desktopDir == file.parentFile }?.let { c ->
                runCatching { Shortcut(c, file) }.getOrNull()?.takeIf { key(it) == key }?.let { return it }
            }
        }
        return all.asSequence().flatMap { shortcuts(ctx, it) }.firstOrNull { it.getExtra(KEY) == key }
    }

    fun title(shortcut: Shortcut): String = shortcut.getExtra(TITLE).ifBlank { shortcut.name }

    fun ref(shortcut: Shortcut, several: Boolean): GameRef {
        val program = WineFiles.program(shortcut)
        val there = program?.isFile == true
        val card = program?.let { WineFiles.volumeRoot(WineFiles.unix(it)) }
        val folder = program?.parentFile?.let { WineFiles.words(it, shortcut.container) }.orEmpty()
        return GameRef(
            EngineId.WINDOWS, key(shortcut), title(shortcut), if (several) shortcut.container.name else folder,
            shortcut.getExtra(LAST_RUN).toLongOrNull() ?: 0, if (there) GameStatus.READY else GameStatus.MISSING, shortcut.iconFile,
            when {
                there -> ""
                card != null && !File(card).isDirectory -> "Its memory card is not connected"
                else -> "Files not found"
            },
        )
    }

    // ---- adding ----

    fun add(ctx: Context, found: Found, progress: Progress): AddResult {
        val program = File(found.path).absoluteFile
        if (!program.isFile || !WineFiles.isProgram(program)) return AddResult.failed("This file is not there any more: ${program.name}")
        WineFiles.problem(program)?.let { return AddResult.failed(it) }
        val path = WineFiles.unix(program)
        badCharacter(program)?.let {
            return AddResult.failed("Windows does not allow \"$it\" in the name of a file or folder. Rename it and add the game again.")
        }
        val all = containers(ctx)
        // what an installer put on an environment's own C: drive only runs there
        val container = all.firstOrNull { WineFiles.within(program, WineFiles.driveC(it)) } ?: defaultContainer(ctx, all) ?: return AddResult.failed("Windows support is not set up yet. Finish the setup, then add the game again.")
        val existing = all.flatMap { shortcuts(ctx, it) }
        existing.firstOrNull { s -> WineFiles.program(s)?.let { WineFiles.canonical(it) } == WineFiles.canonical(program) }
            ?.let { return AddResult.added(ref(it, all.size > 1)) }

        progress.step("Adding ${found.title}", -1)
        mapDrive(container, path)?.let { return AddResult.failed(it) }
        if (progress.cancelled()) return AddResult.cancelled()

        val name = freeName(WineNames.fileName(found.title.ifBlank { program.nameWithoutExtension }), container, all, existing)
        val made = ArrayList<File>()
        return try {
            val file = write(ctx, container, name, path, made)
            val icons = container.getIconsDir(64)
            icons.mkdirs()
            val icon = File(icons, "$name.png")
            if (!icon.exists()) {   // a game without a picture is still a game
                made += icon
                runCatching { ExeIconExtractor.extractIcon(program, icon) }
            }
            if (progress.cancelled()) {
                made.forEach(File::delete)
                AddResult.cancelled()
            } else AddResult.added(ref(Shortcut(container, file), all.size > 1))
        } catch (e: Exception) {
            Log.e(TAG, "add", e)
            made.forEach(File::delete)
            AddResult.failed("The game could not be added. Check that the phone has free space and try again.")
        }
    }

    private fun badCharacter(program: File): Char? =
        generateSequence(program) { it.parentFile }.takeWhile { it.name.isNotEmpty() }.firstNotNullOfOrNull { f -> f.name.firstOrNull { it in "\\:*?\"<>|" || it.isISOControl() } }

    /** Puts the program's storage on a drive of the environment. @return what is wrong, or null */
    fun mapDrive(container: Container, path: String): String? {
        val shared = WineFiles.unix(Environment.getExternalStorageDirectory())
        val now = container.drives.orEmpty()
        val drives = WineFiles.withDriveFor(now, path, shared) ?: return "All drive letters of the Windows environment are in use, so this storage can't be added to it."
        if (drives == now) return null
        return editing(container.id) {
            container.drives = drives
            container.saveData()
            ""
        }.let { if (it == null) BUSY else null }
    }

    /** Also different from the names in other environments: saves are backed up by name. And from the key of a game that moved away. */
    private fun freeName(name: String, container: Container, all: List<Container>, existing: List<Shortcut>): String {
        val names = existing.flatMap { listOf(it.file.nameWithoutExtension, title(it)) }.mapTo(HashSet()) { WineFiles.lower(it) }
        val keys = existing.mapTo(HashSet(), ::key)
        return WineNames.unique(name) { n ->
            WineFiles.lower(n) in names || File(container.desktopDir, "$n.desktop").path in keys ||
                all.any { c -> listOf("desktop", "lnk", "bat").any { File(c.desktopDir, "$n.$it").exists() } }
        }
    }

    private fun write(ctx: Context, container: Container, name: String, path: String, made: MutableList<File>): File {
        val dir = container.desktopDir
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("no desktop folder")
        val file = File(dir, "$name.desktop")
        val part = File(dir, ".$name$UNFINISHED")
        made += part
        part.writeText(
            "[Desktop Entry]\nName=$name\nExec=env WINEPREFIX=\"${home(ctx, container)}/.wine\" wine \"$path\"\n" +
                "Type=Application\nIcon=$name\ncontainer_id:${container.id}\n",
        )
        if (file.exists()) throw IOException("name taken")
        Files.move(part.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE)
        made += file
        return file
    }

    /** What a killed [add] left behind. */
    fun cleanUp(ctx: Context) {
        for (c in containers(ctx)) c.desktopDir.listFiles().orEmpty().filter { it.name.startsWith(".") && it.name.endsWith(UNFINISHED) }.forEach(File::delete)
        leftovers(ctx).forEach(FileUtils::delete)
    }

    /** Downloads and copies of environments that were stopped with the app. Only while none is under way. */
    fun leftovers(ctx: Context): List<File> =
        ctx.cacheDir.listFiles().orEmpty().filter { it.name.startsWith("wine-runtime-") || it.name.startsWith("wine-part-") } +
            File(ImageFs.find(ctx).rootDir, "home").listFiles().orEmpty().filter { it.name.startsWith(".copy-") }

    // ---- changing ----

    /** Changes one game's file. Reads it first: the game itself writes to it too. */
    fun edit(ctx: Context, key: String, change: Shortcut.() -> Unit) {
        check(!WineLaunch.isRunning(key)) { "Close the game first: it keeps its settings while it runs." }
        val shortcut = checkNotNull(open(ctx, key)) { "This game is not in the library any more." }
        shortcut.change()
        shortcut.saveData()
    }

    /** [work] with a game while it cannot be started. */
    fun work(ctx: Context, key: String, work: (Shortcut) -> TaskResult): TaskResult {
        if (WineLaunch.isRunning(key)) return TaskResult.failed("Close the game first.")
        val game = open(ctx, key) ?: return TaskResult.failed("This game is not in the library any more.")
        return editing(game.container.id) { work(game) } ?: TaskResult.failed(BUSY)
    }

    /** Another title. The entry's own name stays: saves and play time are kept under it. Empty: that name again. */
    fun rename(ctx: Context, key: String, title: String) = edit(ctx, key) { putExtra(TITLE, WineNames.clean(title).takeIf { it.isNotEmpty() && it != name }) }

    /** Points the game to another program (it was moved, or the wrong one was picked). @return what is wrong, or null */
    fun setProgram(ctx: Context, key: String, program: File): String? {
        val shortcut = open(ctx, key) ?: return "This game is not in the library any more."
        if (WineLaunch.isRunning(key)) return "Close the game first."
        if (!program.isFile || !WineFiles.isProgram(program)) return "This is not a Windows program."
        WineFiles.problem(program)?.let { return it }
        badCharacter(program)?.let { return "Windows does not allow \"$it\" in the name of a file or folder. Rename it first." }
        val path = WineFiles.unix(program.absoluteFile)
        mapDrive(shortcut.container, path)?.let { return it }
        val exec = "Exec=env WINEPREFIX=\"${home(ctx, shortcut.container)}/.wine\" wine \"$path\""
        return rewrite(shortcut.file, shortcut.file) { if (it.startsWith("Exec=")) exec else it }
    }

    /** Copies the lines of [from] to [to], changed by [line], through a file beside it. @return what is wrong, or null */
    private fun rewrite(from: File, to: File, line: (String) -> String): String? {
        val part = File(to.parentFile, ".${to.nameWithoutExtension}$UNFINISHED")
        return try {
            part.writeText(from.readLines().joinToString("\n", postfix = "\n", transform = line))
            Files.move(part.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            null
        } catch (e: IOException) {
            Log.e(TAG, "rewrite", e)
            part.delete()
            "The change could not be saved. Check that the phone has free space."
        }
    }

    /** Moves the game's entry to another environment: its files stay where they are. @return what is wrong, or null */
    fun move(ctx: Context, key: String, environment: Int): String? {
        val shortcut = open(ctx, key) ?: return "This game is not in the library any more."
        val from = shortcut.container
        val all = containers(ctx)
        val to = all.firstOrNull { it.id == environment } ?: return "This environment is not there any more."
        if (to.id == from.id) return null
        val program = WineFiles.program(shortcut) ?: return "The game's program was not found."
        if (WineFiles.within(program, WineFiles.driveC(from))) return "This game is installed inside its environment. To move it, install it again in the other one."
        return editing(from.id) {
            mapDrive(to, WineFiles.unix(program)) ?: run {
                to.desktopDir.mkdirs()
                val others = all.flatMap { shortcuts(ctx, it) }
                val old = shortcut.file.nameWithoutExtension
                val name = if (File(to.desktopDir, "$old.desktop").exists()) freeName(old, to, all, others) else old
                val file = File(to.desktopDir, "$name.desktop")
                rewrite(shortcut.file, file) { line ->
                    when {
                        line.startsWith("Exec=") -> "Exec=env WINEPREFIX=\"${home(ctx, to)}/.wine\" wine \"${WineFiles.unix(program)}\""
                        line.startsWith("container_id:") -> "container_id:${to.id}"
                        else -> line
                    }
                } ?: run {
                    for (size in listOf(64, 48, 32, 16)) {
                        val icon = shortcut.iconFile?.takeIf { it.parentFile == from.getIconsDir(size) } ?: continue
                        to.getIconsDir(size).mkdirs()
                        FileUtils.copy(icon, File(to.getIconsDir(size), icon.name))
                    }
                    val moved = Shortcut(to, file)
                    moved.putExtra(KEY, key)
                    // the processor emulation belongs to the kind of Windows environment
                    if (from.wineVersion.contains("arm64ec") != to.wineVersion.contains("arm64ec"))
                        for (extra in listOf("emulator", "box64Version", "fexcoreVersion")) moved.putExtra(extra, null)
                    moved.saveData()
                    entryFiles(shortcut).forEach(File::delete)
                    ""
                }
            }
        }.let { if (it == null) BUSY else it.ifEmpty { null } }
    }

    /** The files that make the entry. The .lnk goes first: a new .desktop would be made from it. */
    fun entryFiles(shortcut: Shortcut): List<File> {
        val base = File(shortcut.file.parentFile, shortcut.file.nameWithoutExtension).path
        return listOf("lnk", "bat", "desktop").map { File("$base.$it") }.filter(File::exists)
    }
}
