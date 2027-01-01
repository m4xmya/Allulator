package com.allulator.shell

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.AiFiles
import com.allulator.core.DriverOffer
import com.allulator.core.EngineId
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameEngine
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.LosslessFile
import com.allulator.core.Option
import com.allulator.core.Preparing
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/** An engine that keeps its games in memory and knows files by their ending. */
class FakeEngine(override val id: EngineId, private val ending: String, vararg titles: String) : GameEngine {
    val log = mutableListOf<String>()
    val games = titles.map { GameRef(id, it, it, "Phone storage", 0, GameStatus.READY) }.toMutableList()
    var setupError: String? = null
    var ready = true
    var bars = "0"
    var turbo = false
    var speed = 60
    var launch: (GameRef) -> Launch = { g -> Launch.Start { log += "start ${g.title}" } }
    override val drivers = FakeDrivers()
    override val lossless = FakeLossless()
    override var ai: AiFiles? = null
    override var prepares = false
    var halves: Preparing? = null
    override fun preparing(ctx: Context, game: GameRef) = halves
    override var hasFolders = false
    /** With this an engine knows its games by their place, as the one for Switch 2 does. */
    var byPlace = false
    override fun filesOf(ctx: Context, found: Found): List<File> = listOf(File(found.path))
    override fun filesOf(ctx: Context, game: GameRef): List<File> = listOf(File(game.key)).filter { it.exists() }
    override fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef {
        val now = game.copy(key = if (byPlace) moved.now(File(game.key)).path else game.key)
        games.replaceAll { if (it.uid == game.uid) now else it }
        return now
    }
    override fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? { log += "settle ${folder.name}"; return null }
    var care = "fast"
    override val hasSpeed get() = id == EngineId.WINDOWS
    override fun speed(ctx: Context, game: GameRef) =
        Setting.Choice("care", "Speed or stability", "Faster can make a game freeze or crash.", listOf(Option("fast", "Performance"), Option("careful", "Compatibility")), care) { care = it }
    var multiSave = false
    override fun importSave(ctx: Context, game: GameRef, folder: Boolean) =
        if (game.title == "No saves") null else Setting.Task("save", if (folder) "Find save in folder" else "Import save", pick = FilePick(if (folder) "Pick a folder to search for saves" else "Pick the save", folder)) { _, input, _ ->
            val name = File(input.path!!).name
            log += "save $name"
            if (folder && multiSave) TaskResult.open(Setting.Page("found", "Saves in $name") {
                listOf(SettingsSection(Topic.SAVES, "Found", listOf(
                    Setting.Task("pick1", "Backup 1") { _, _, _ -> log += "pick Backup 1"; TaskResult.done("The save is in place.") },
                    Setting.Task("pick2", "Backup 2") { _, _, _ -> log += "pick Backup 2"; TaskResult.done("The save is in place.") },
                )))
            }) else TaskResult.done("The save is in place.")
        }

    override fun needsSetup(ctx: Context) = !ready
    override fun setUp(ctx: Context, progress: Progress): String? {
        log += "setUp"
        progress.step("Copying files", 50)
        if (setupError == null) ready = true
        return setupError
    }
    override fun started(ctx: Context) { log += "started" }
    override fun games(ctx: Context): List<GameRef> = games.toList()
    override fun find(ctx: Context, picked: File): List<Found> = when {
        picked.name.endsWith(ending) -> listOf(Found(id, picked.path, picked.nameWithoutExtension, "Program"))
        picked.isDirectory -> picked.listFiles().orEmpty().filter { it.name.endsWith(ending) }.sorted().mapIndexed { i, f -> Found(id, f.path, f.nameWithoutExtension, rank = i) }
        else -> emptyList()
    }
    override fun add(ctx: Context, found: Found, progress: Progress): AddResult {
        val game = GameRef(id, found.path, found.title, "Phone storage", 0, GameStatus.READY)
        games += game
        return AddResult.added(game)
    }
    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        log += "remove ${game.title} $deleteFiles"
        games.removeAll { it.uid == game.uid }
        return null
    }
    override fun removableFiles(ctx: Context, game: GameRef) = "Phone storage/Games/${game.title}"
    override fun rename(ctx: Context, game: GameRef, name: String): String? {
        if (name == "bad") return "That name does not work."
        games.replaceAll { if (it.uid == game.uid) it.copy(title = name.ifEmpty { it.key }) else it }
        return null
    }
    var end: GameEnd? = null
    override fun ended(ctx: Context) = end.also { end = null }
    override fun play(ctx: Context, game: GameRef) = launch(game)
    override fun gameSettings(ctx: Context, game: GameRef) = listOf(
        SettingsSection(Topic.PICTURE, "Resolution", listOf(
            Setting.Choice("res", "Resolution", options = listOf(Option("720", "1280 × 720"), Option("1080", "1920 × 1080")), value = "1080") { log += "res $it" },
            Setting.Choice("bars", "Side bars", "Beside the picture", listOf(Option("0", "Same as Allulator's setting"), Option("1", "Pattern")), bars) { bars = it },
        )),
        SettingsSection(Topic.PERFORMANCE, "Speed", listOf(
            Setting.Toggle("turbo", "Keep the graphics chip fast", "Uses more battery", turbo) { turbo = it },
            Setting.Range("fps", "Frame rate limit", min = 30, max = 120, step = 5, value = speed, unit = " fps") { speed = it },
        ), "Changes count from the next start."),
        SettingsSection(Topic.ADVANCED, "Start", listOf(
            Setting.Text("args", "Arguments", value = "") { log += "args $it" },
            Setting.Page("more", "Switches", "For experts") { listOf(SettingsSection(Topic.ADVANCED, "Switches", listOf(Setting.Info("i", "Nothing", "here")))) },
            Setting.Task("reset", "Reset", "Puts everything back", danger = true, confirm = "All settings of this game go back to the recommended ones.") { _, _, _ -> log += "reset"; TaskResult.done("Done.") },
        )),
    )
    override fun settings(ctx: Context) = listOf(
        SettingsSection(Topic.STORAGE, "Logs", listOf(Setting.Info("logs", "Logs", "12 MB"))),
        SettingsSection(Topic.PERFORMANCE, "Speed", listOf(Setting.Info("cores", "Fast cores", "On"))),
    )
}

class FakeLossless : LosslessFile {
    var file: File? = null
    var refuses: String? = null
    override fun added(ctx: Context) = file != null
    override fun install(ctx: Context, dll: File): String? = refuses.also { if (it == null) file = dll }
    override fun delete(ctx: Context): String? { file = null; return null }
}

class FakeAi : AiFiles {
    val installed = mutableListOf<String>()
    override fun page(ctx: Context) = Setting.Page("ai", "Files for the AI processor", "", installed.lastOrNull() ?: "None") {
        listOf(SettingsSection(Topic.PERFORMANCE, "Add", listOf(Setting.Task("ai_get", "Download from Qualcomm", run = { _, _, _ -> installed += "Hexagon V81"; TaskResult.done("Downloaded") }))))
    }
    override fun install(ctx: Context, file: File, progress: Progress): TaskResult { installed += file.name; return TaskResult.done("Added") }
}

class FakeDrivers : GpuDrivers {
    val all = mutableListOf(GpuDriver("t1", "Turnip", "26.1"), GpuDriver("b", "Turnip", "25.0", bundled = true))
    var current = GpuDrivers.SYSTEM
    override fun list(ctx: Context) = all.toList()
    override fun default(ctx: Context) = current
    override fun setDefault(ctx: Context, id: String) { current = id }
    var refuses: String? = null
    override var online = false
    var fails = false
    override fun offers(ctx: Context) = listOf("Turnip" to "26.1", "Mesa" to "27").map { (name, version) ->
        DriverOffer("Somebody's list", name) { _, to, _ -> if (fails) throw java.io.IOException("off") else to.writeText("$name $version") }
    }
    /** What came, by its contents. */
    val installed = mutableListOf<String>()
    override fun install(ctx: Context, zip: File): String? = refuses.also {
        if (it == null) { installed += zip.readText(); all += GpuDriver(zip.readText(), zip.readText().substringBefore(' '), zip.readText().substringAfter(' ')) }
    }
    override fun delete(ctx: Context, id: String): String? { all.removeAll { it.id == id }; return null }
}
