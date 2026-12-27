package com.allulator.retro

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import com.allulator.core.ActivityAction
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameEngine
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/** The games of one console as Allulator sees them. The consoles share everything but what is in [Console], [Rows], [Bios] and [Saves]. */
open class ConsoleBridge internal constructor(protected val console: Console) : GameEngine {
    override val id: EngineId = console.id

    /** One store for all consoles: only the first one shows it to the app. */
    override val drivers: GpuDrivers? get() = Drivers.takeIf { console == Console.entries.first() }

    override fun unavailable(ctx: Context): String? =
        if ("arm64-v8a" in Build.SUPPORTED_ABIS) null else "${console.look.label} games need a phone with a 64-bit ARM processor."

    // ---- the core's own files ----

    private fun files() = "retro/system_${console.key}.zip"
    private fun stamp(ctx: Context) = File(Dirs.system(ctx, console), ".files")

    /** They change only with the app. */
    private fun version(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime.toString()

    override fun needsSetup(ctx: Context): Boolean = console.hasFiles && runCatching { stamp(ctx).readText() }.getOrNull() != version(ctx)

    override fun setUp(ctx: Context, progress: Progress): String? = runCatching {
        val dir = Dirs.system(ctx, console)
        var n = 0
        ZipInputStream(ctx.assets.open(files()).buffered()).use { z ->
            generateSequence { z.nextEntry }.forEach { e ->
                val to = File(dir, e.name)
                if (e.isDirectory || !to.canonicalPath.startsWith(dir.canonicalPath + File.separator)) return@forEach
                to.parentFile?.mkdirs()
                to.outputStream().use(z::copyTo)
                if (++n % 20 == 0) progress.step("Getting ${console.look.label} ready", -1)
            }
        }
        stamp(ctx).writeText(version(ctx))
        null
    }.getOrElse { note("files of ${console.key}: $it"); "The files for ${console.look.label} games could not be put in place. Is there free space?" }

    // ---- the library ----

    override fun games(ctx: Context): List<GameRef> = Library.all(ctx).filter { it.console == console }.map { ref(ctx, it) }

    internal fun ref(ctx: Context, g: Game): GameRef = ref(ctx, g, missing(ctx, g))

    override fun find(ctx: Context, picked: File): List<Found> = try {
        Finder.find(console, picked)
    } catch (t: Throwable) {
        note("find in $picked: $t")
        emptyList()
    }

    override fun add(ctx: Context, found: Found, progress: Progress): AddResult = try {
        progress.step("Reading the game", -1)
        Finder.add(ctx, console, found)
    } catch (e: Exception) {
        note("adding ${found.path}: $e")
        AddResult.failed("The game could not be added. Check that its files can be read and try again.")
    }

    // ---- the game's own folder ----

    override val hasFolders get() = true

    override fun filesOf(ctx: Context, found: Found): List<File> {
        if (Library.all(ctx).any { found.path in it.files.map(File::getPath) || found.path == it.path }) return emptyList()
        val hit = Finder.search(File(found.path), System.currentTimeMillis() + 10_000).firstOrNull() ?: return emptyList()
        return together(all(Game("", console, hit.file.path, hit.title, discs = hit.discs.map(File::getPath))))
    }

    override fun filesOf(ctx: Context, game: GameRef): List<File> = Library.find(ctx, game.key)?.let { together(all(it)) }.orEmpty()

    /** A list of tracks names them by where they are beside it: files of several folders stay. */
    private fun together(files: List<File>) = files.takeIf { l -> l.distinctBy { it.absoluteFile.parentFile }.size == 1 }.orEmpty()

    override fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef? {
        val g = Library.find(ctx, game.key) ?: return null
        val new = g.copy(path = moved.now(File(g.path)).path, discs = g.discs.map { moved.now(File(it)).path })
        if (!File(new.path).isFile) return null
        Library.put(ctx, new)
        return ref(ctx, new)
    }

    override fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? {
        val g = Library.find(ctx, game.key) ?: return GONE
        if (RetroEnd.running(ctx)) return "Quit the running game first."
        return try { Home(ctx, g).settle(); null } catch (e: IOException) {
            note("the folder of ${g.id}: $e")
            "The saves could not be moved into the game's folder. They are where they were."
        }
    }

    override fun importSave(ctx: Context, game: GameRef, folder: Boolean): Setting.Task? = Library.find(ctx, game.key)?.let { Saves(ctx, it).importing(folder) }

    /** Everything the game's image is made of. */
    private fun all(g: Game): List<File> = g.files.flatMap { listOf(it) + Lists.parts(it) }.distinctBy { it.absolutePath }.filter { it.isFile }

    override fun removableFiles(ctx: Context, game: GameRef): String? = Library.find(ctx, game.key)?.let(::all)?.takeIf { it.isNotEmpty() }?.let { files ->
        if (files.size == 1) files[0].path else "${files.size} files in ${files[0].parent}"
    }

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        val g = Library.find(ctx, game.key) ?: return null
        if (RetroEnd.running(ctx) && Starts.last(ctx) == g.id) return "This game is running. Quit it first, then remove it."
        val files = if (deleteFiles) all(g) else emptyList()
        Library.remove(ctx, g.id)
        Dirs.icon(ctx, g.id).delete()
        Dirs.made(ctx, g.id).forEach(File::delete)
        if (!deleteFiles) return null
        // With the files go the settings and the saved moments; what the game saved stays for the day it comes back.
        Dirs.states(ctx, g.id).deleteRecursively()
        Values.forget(ctx, g.id)
        Starts.forget(ctx, g.id)
        val left = files.count { !it.delete() }
        return if (left == 0) null else "The game was removed, but $left of its files could not be deleted. They are in ${files[0].parent}."
    }

    override fun rename(ctx: Context, game: GameRef, name: String): String? {
        val g = Library.find(ctx, game.key) ?: return GONE
        val typed = name.replace(Regex("\\s+"), " ").trim().take(80).trim()
        Library.put(ctx, g.copy(name = typed.takeIf { it != g.title }.orEmpty()))
        return null
    }

    // ---- a start ----

    override fun play(ctx: Context, game: GameRef): Launch {
        val g = Library.find(ctx, game.key) ?: return Launch.Blocked(GONE)
        if (RetroEnd.running(ctx) && Starts.last(ctx) == g.id && !RetroEnd.gone(ctx)) return Launch.Start { it.startActivity(Intent(it, window(console)).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)) }
        if (!RetroEnd.gone(ctx)) return Launch.Blocked("Another game is still running. Go back to it and quit it, then try again.")
        before(ctx, g)?.let { return it }
        if (States(ctx, g.id).place.isFile) return Launch.Choose(g.shown, listOf(Launch.Pick("Go on from where you left", start(g, true)), Launch.Pick("Start the game", start(g, false))))
        return Launch.Start(start(g, false))
    }

    /** Why the game can't start now, or null. */
    internal open fun before(ctx: Context, g: Game): Launch.Blocked? {
        if (!Environment.isExternalStorageManager()) return Launch.Blocked("Allulator may not read files yet. Allow access to all files in Android's settings, then start the game again.",
            Setting.Task("retro_files", "Allow access to files") { c, _, _ ->
                runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .fold({ TaskResult.done() }, { TaskResult.failed("Android's settings could not be opened.") })
            })
        problem(g)?.let { return Launch.Blocked(it) }
        if (needsSetup(ctx)) setUp(ctx, Progress.None)?.let { return Launch.Blocked(it) }   // the first start of the app was told to go on without it
        if (console == Console.DS) {
            val file = File(g.path)
            val only = Cartridges.onlyDsi(file)
            val dsi = only || Values(ctx, console, g.id)["melonds_console_mode"] == "dsi"
            val missing = if (dsi || Cartridges.locked(file)) Bios.missing(ctx, dsi) else emptyList()
            if (missing.isNotEmpty()) return Launch.Blocked((if (only) "This game is only for the DSi, which needs the files of real consoles." else if (dsi) "The console is set to the DSi in this game's settings. That needs the files of real consoles."
                else "This copy is encrypted, and only the BIOS of a real DS can open it.") + " Still missing: ${missing.joinToString(", ")}.", Bios.add(console))
        }
        if (console == Console.PS2 && Bios.ps2(ctx).isEmpty()) return Launch.Blocked("PlayStation 2 games need the BIOS of a console. Copy it from your own one and pick the file here.", Bios.add(console))
        return null
    }

    private fun window(c: Console): Class<out Activity> = if (c == Console.VITA) VitaActivity::class.java else RetroActivity::class.java

    private fun start(g: Game, place: Boolean) = ActivityAction { a: Activity ->
        Starts.note(a, g.id)
        try {
            a.startActivity(Intent(a, window(g.console)).putExtra(RetroActivity.GAME, g.id).putExtra(RetroActivity.PLACE, place))
            @Suppress("DEPRECATION") a.overridePendingTransition(0, 0)
        } catch (e: RuntimeException) {
            note("start of ${g.id}: $e")
            Toast.makeText(a, "The game could not be started.", Toast.LENGTH_LONG).show()
        }
    }

    override fun ended(ctx: Context): GameEnd? = RetroEnd.look(ctx, console)

    // ---- settings ----

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> {
        val g = Library.find(ctx, game.key) ?: return emptyList()
        val v = Values(ctx, console, g.id)
        val r = Rows(ctx, v)
        return sections(r, driver = true) + listOf(
            SettingsSection(Topic.SAVES, "Saves", Saves(ctx, g).rows() + States(ctx, g.id).kept() + r.keepPlace()),
            SettingsSection(Topic.SYSTEM, "Cheats", if (console == Console.PS2) listOf(cheatFile()) else r.cheats()),
            SettingsSection(Topic.STORAGE, "Files", listOf(Setting.Info("file", if (g.discs.size > 1) "${g.discs.size} discs" else if (console.hasDiscs) "Disc" else "File", g.files.joinToString("\n") { it.path }))),
            SettingsSection(Topic.ADVANCED, "Everything", listOf(everything(r)) + listOfNotNull(reset(v))),
        ).filter { it.items.isNotEmpty() }
    }

    internal fun reset(v: Values): Setting? = if (!v.changed) null else
        Setting.Task("reset", "As for all ${console.look.label} games", "", confirm = "Take back every setting that was changed for this game?") { _, _, _ -> v.reset(); TaskResult.done() }

    internal fun sections(r: Rows, driver: Boolean) = listOf(
        SettingsSection(Topic.PICTURE, "Graphics", r.graphics()),
        SettingsSection(Topic.PICTURE, "Screen", r.screen()),
        SettingsSection(Topic.PERFORMANCE, "Speed", r.speed() + listOfNotNull(r.fast())),
        SettingsSection(Topic.PERFORMANCE, "GPU driver", if (driver) listOfNotNull(r.driver()) else emptyList()),
        SettingsSection(Topic.CONTROLS, "Touch controls", r.touch(), "Move, size and hide the buttons in the menu of the running game."),
        SettingsSection(Topic.CONTROLS, "Controller", r.controller()),
        SettingsSection(Topic.SOUND, "Sound", r.sound()),
        SettingsSection(Topic.SYSTEM, "Console", r.system() + r.menuPauses()),
    )

    internal fun everything(r: Rows) = Setting.Page("everything", "Every setting of the console", "In the words of its makers.") { r.everything() }

    private fun cheatFile() = Setting.Task("cheat_file", "Add a file of cheats", "A .pnach file for this game. Turn on Enable Cheats too, under Every setting of the console.",
        pick = com.allulator.core.FilePick("Pick the file", false, listOf(".pnach"))) { c, input, _ ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        runCatching { File(Dirs.ps2Cheats(c), from.name).writeSafely(from.readBytes()) }.fold({ TaskResult.done("Added") }, { TaskResult.failed("The file could not be copied.") })
    }

    override fun settings(ctx: Context): List<SettingsSection> {
        val name = console.look.label
        val r = Rows(ctx, Values(ctx, console, null))
        // One row for all consoles, on the first one's page
        val shared = if (console == Console.entries.first()) listOf(SettingsSection(Topic.PERFORMANCE, "Older consoles", listOf(Resolution.row(ctx)))) else emptyList()
        return shared + listOf(SettingsSection(Topic.SYSTEM, "$name games", own(ctx) +
            Setting.Page("retro_${console.key}", "Settings for all $name games") { c ->
                val now = Rows(c, Values(c, console, null))
                sections(now, driver = false) + SettingsSection(Topic.SAVES, "Saves", if (console == Console.VITA) emptyList() else listOf(now.keepPlace())) + SettingsSection(Topic.ADVANCED, "Everything", listOf(everything(r)))
            }))
    }

    /** What the console itself needs, or can have: a BIOS. */
    internal open fun own(ctx: Context): List<Setting> = Bios.rows(ctx, console)

    /** Why the game's files can't be played now, or null. */
    internal open fun missing(ctx: Context, g: Game): String? =
        if (Environment.isExternalStorageManager()) problem(g) else null   // without the permission no file can be seen, and that says nothing about the game: its start asks for it

    companion object {
        private const val GONE = "This game is not in the library any more. Add it again."

        /** One for each console, in the order of [Console]. */
        val all: List<GameEngine> = Console.entries.map { if (it == Console.VITA) VitaBridge() else ConsoleBridge(it) }

        internal fun problem(g: Game): String? {
            val gone = g.files.firstOrNull { !it.isFile } ?: g.files.flatMap(Lists::parts).firstOrNull { !it.isFile } ?: return null
            val drive = gone.path.split('/').take(3).joinToString("/")
            return if (drive.startsWith("/storage/") && !drive.startsWith("/storage/emulated") && !File(drive).isDirectory) "The drive this game is on is not connected. Connect it and try again."
            else "${gone.name} is not there any more. If you moved it, add the game again from its new place."
        }

        internal fun ref(ctx: Context, g: Game, wrong: String?): GameRef {
            return GameRef(g.console.id, g.id, g.shown, File(g.path).parent.orEmpty(), Starts.played(ctx, g.id), if (wrong == null) GameStatus.READY else GameStatus.MISSING,
                Dirs.icon(ctx, g.id).takeIf { it.isFile }, wrong.orEmpty())
        }
    }
}
