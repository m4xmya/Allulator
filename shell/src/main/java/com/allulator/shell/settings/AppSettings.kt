package com.allulator.shell.settings

import android.app.Application
import android.content.Context
import com.allulator.core.AiFiles
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import com.allulator.core.FilePick
import com.allulator.core.LosslessFile
import com.allulator.core.Option
import com.allulator.core.Pads
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.shell.HomeView
import com.allulator.shell.Model
import com.allulator.shell.Over
import com.allulator.shell.PERFORMANCE_HOW
import com.allulator.shell.PERFORMANCE_OFF
import com.allulator.shell.Screen
import com.allulator.ui.ACCENT_ROW
import com.allulator.ui.SoundSet
import com.allulator.ui.ThemeChoice
import java.io.File
import java.io.IOException

/** The key of the row that picks the sounds: it is answered in the new ones, not in the old. */
internal const val SOUNDS = "sounds"
/** The rows that left and right change in place. */
internal val TURNS = setOf("home_view", "theme", SOUNDS)

/** Allulator's settings: one page per subject. The engines' rows sit under the subject they belong to, whatever engine they are from. */
fun Model.openSettings(app: Application) = open(SettingsPage("Settings", listOf(null to { rootRows(app) })))

private fun Model.rootRows(app: Application): List<SettingsSection> = listOf(
    SettingsSection(Topic.SYSTEM, "Look and sound", listOf(
        Setting.Action(ACCENT_ROW, "Icon and colour", prefs.accent.label) { show(Over.Colours) },
        Setting.Choice("theme", "Theme", options = ThemeChoice.entries.map { Option(it.name, it.label) }, value = prefs.theme.name) { prefs.theme = ThemeChoice.valueOf(it) },
        Setting.Choice(SOUNDS, "Sounds", "", SoundSet.entries.map { Option(it.name, it.label) }, prefs.sounds.name) { prefs.sounds = SoundSet.valueOf(it) },
        Setting.Range("sounds_loud", "Volume of the sounds", "Off while the phone is on silent", min = 0, max = 100, step = 10, value = prefs.loud, unit = "%") { loud(it) },
        Setting.Choice("home_view", "Home", options = HomeView.entries.map { Option(it.name, it.label) }, value = prefs.homeView.name) { prefs.homeView = HomeView.valueOf(it) },
        Setting.Toggle("home_platforms", "Group by platform", "", prefs.byPlatform) { prefs.byPlatform = it },
        Setting.Action("art", "Game art", "", if (prefs.steamGridDbKey.isEmpty()) "Off" else "On") { openArt() },
    )),
    SettingsSection(Topic.SYSTEM, "Every game", overEveryGame(app)),   // also under Picture, with the side bars
    SettingsSection(Topic.SYSTEM, "Games", listOf(
        topicRow(app, Topic.PICTURE), topicRow(app, Topic.PERFORMANCE), topicRow(app, Topic.CONTROLS), topicRow(app, Topic.SOUND),
        topicRow(app, Topic.SAVES), topicRow(app, Topic.STORAGE), topicRow(app, Topic.SYSTEM), topicRow(app, Topic.ADVANCED),
    ), "Hold a game's cover on Home for its own settings."),
    SettingsSection(Topic.SYSTEM, "About", listOf(
        Setting.Action("agreement", "What you agreed to") { go(Screen.Agreement) },
        Setting.Action("licences", "Open-source licences") { open(licencesPage(app)) },
        Setting.Action("update", "Look for a new version", "You have ${about.version}") { lookForUpdate(asked = true) },
        Setting.Toggle("updates", "Look for new versions once a day", "", prefs.updates) { prefs.updates = it },
    )),
)

private fun Model.topicRow(app: Application, topic: Topic) =
    Setting.Action("topic_${topic.name}", topic.title) { open(topicPage(app, topic)) }

/** Every engine's rows on one subject, after the rows that hold for all games. */
internal fun Model.topicPage(app: Application, topic: Topic) = SettingsPage(
    topic.title,
    listOf<Pair<com.allulator.core.GameEngine?, () -> List<SettingsSection>>>(null to { sharedRows(app, topic) }) +
        running.map { engine -> engine to { engine.settings(app).filter { it.topic == topic } } },
)

private fun Model.sharedRows(app: Application, topic: Topic): List<SettingsSection> {
    val shared = SharedDefaults.prefs(app)
    return when (topic) {
        Topic.PICTURE -> listOf(SettingsSection(topic, "Every game", listOf(
            Setting.Choice(
                SharedDefaults.SIDE_BARS, "Side bars", "What fills the empty space beside a game's picture",
                listOf(Option("0", "Black"), Option("1", "Pattern"), Option("2", "Button guide"), Option("3", "Live numbers", "Speed, heat and battery")),
                SharedDefaults.sideBars(app).toString(),
            ) { shared.edit().putInt(SharedDefaults.SIDE_BARS, it.toInt()).commit() },
        ) + overEveryGame(app), "A game's own settings win over these."))
        Topic.PERFORMANCE -> listOf(SettingsSection(topic, "This phone", listOfNotNull(
            if (performanceOff) Setting.Info("performance_mode", PERFORMANCE_OFF, PERFORMANCE_HOW) else null,
        )), SettingsSection(topic, "Drivers and files", listOfNotNull(
            if (running.any { it.drivers != null }) Setting.Action("drivers", "GPU drivers") { open(driversPage(app)) } else null,
            losslessRow(app, running.mapNotNull { it.lossless }),
        ) + running.mapNotNull { it.ai?.page(app) })).filter { it.items.isNotEmpty() }
        Topic.CONTROLS -> {
            val names = Pads.connected().map { it.name.orEmpty().ifEmpty { "Controller" } }

            listOf(SettingsSection(topic, "Controller in every game", listOf<Setting>(
                Setting.Action("pad_test", "Try your controller", names.joinToString(", ").ifEmpty { "None is connected" }) { go(Screen.Pad(PadTest(app) { back() })) },
            ) + Pads.settings(app), "Android games have controller settings of their own."))
        }
        else -> emptyList()
    }
}

private fun overEveryGame(app: Application): List<Setting> {
    val shared = SharedDefaults.prefs(app)
    return listOf(
        Setting.Toggle(SharedDefaults.OVERLAY, "Numbers over the game", "Frames per second and more", SharedDefaults.overlay(app)) { shared.edit().putBoolean(SharedDefaults.OVERLAY, it).commit() },
        Setting.Toggle(SharedDefaults.MAX_REFRESH, "Highest refresh rate", "", SharedDefaults.maxRefresh(app)) { shared.edit().putBoolean(SharedDefaults.MAX_REFRESH, it).commit() },
    )
}

/** What each button of a controller does. */
fun Model.openButtons(app: Application) = open(SettingsPage("Buttons", listOf(null to { listOf(Pads.buttons(app)) })))

// ---- Lossless.dll: picked once, although every engine keeps its own copy ----

private const val DLL = "Lossless.dll"

internal fun losslessRow(app: Application, stores: List<LosslessFile>): Setting? = when {
    stores.isEmpty() -> null
    stores.all { it.added(app) } -> Setting.Task("lossless_delete", "Delete $DLL", "", "Added", danger = true, confirm = "Games can't add frames with Lossless Scaling afterwards.") { ctx, _, _ ->
        val problem = stores.mapNotNull { it.delete(ctx) }.firstOrNull()
        if (problem == null) TaskResult.done("$DLL was deleted.") else TaskResult.failed(problem)
    }
    else -> Setting.Task("lossless", "Add $DLL", "Games can then add frames between their own. The file is in the program Lossless Scaling, which you need to own", pick = FilePick("Pick $DLL", false, listOf(".dll"))) { ctx, input, progress ->
        val file = File(input.path!!)
        progress.step(file.name, -1)
        val answers = if (file.name.equals(DLL, ignoreCase = true)) stores.map { it.install(ctx, file) } else listOf("Pick the file named $DLL.")
        val problem = answers.firstNotNullOfOrNull { it }
        when {
            problem == null -> TaskResult.done("Every game can use $DLL now.")
            answers.any { it == null } -> TaskResult.done("Some games can use $DLL now, others can't: $problem")
            else -> TaskResult.failed(problem)
        }
    }
}

// ---- graphics drivers: one list, although every engine keeps its own copy ----

/** The same driver in several engines is one row. */
internal class SharedDriver(val name: String, val version: String, val bundled: Boolean, val ids: Map<GpuDrivers, String>)

internal fun sharedDrivers(stores: Map<GpuDrivers, List<GpuDriver>>): List<SharedDriver> =
    stores.flatMap { (store, list) -> list.map { store to it } }
        .groupBy { (_, d) -> d.name.trim().lowercase() to d.version.trim().lowercase() }
        .map { (_, same) -> SharedDriver(same.first().second.name, same.first().second.version, same.all { it.second.bundled }, same.associate { it.first to it.second.id }) }
        .sortedWith(compareByDescending<SharedDriver> { it.ids.size }.thenBy { it.name.lowercase() })

private fun Model.driversPage(app: Application) = SettingsPage("GPU drivers", listOf(null to { driverRows(app) }))

private fun Model.driverRows(app: Application): List<SettingsSection> {
    val stores = running.mapNotNull { it.drivers }
    val drivers = sharedDrivers(stores.associateWith { it.list(app) })
    val current = stores.associateWith { it.default(app) }
    val system = current.values.all { it == GpuDrivers.SYSTEM }
    val used = drivers.firstOrNull { d -> d.ids.isNotEmpty() && d.ids.all { (store, id) -> current[store] == id } }
    val options = listOf(Option("", "The phone's own driver")) + drivers.map { Option(it.name + "\n" + it.version, it.name, it.version) }
    return listOf(
        SettingsSection(Topic.PERFORMANCE, "Driver", listOf(
            Setting.Choice("default", "Driver for games", "A newer driver can make games faster or fix their picture. A game's own settings win over this.", options, when { system -> ""; used != null -> used.name + "\n" + used.version; else -> "Not the same for every game" }) { choice ->
                val driver = drivers.firstOrNull { it.name + "\n" + it.version == choice }
                for (store in stores) if (driver == null) store.setDefault(app, GpuDrivers.SYSTEM) else driver.ids[store]?.let { store.setDefault(app, it) }
            },
        )),
        SettingsSection(Topic.PERFORMANCE, "Add", listOfNotNull(
            if (stores.any { it.online }) Setting.Action("download", "Download a driver", "For phones with Adreno graphics") { open(downloadsPage(app)) } else null,
            Setting.Task("install", "Install from a file", "A .zip file on this phone", pick = FilePick("Pick a driver file", false, listOf(".zip"))) { ctx, input, progress ->
                val file = File(input.path!!)
                progress.step(file.name, -1)
                installEverywhere(ctx, stores, file)?.let { TaskResult.failed(it) } ?: TaskResult.done("The driver was installed.")
            },
            Setting.Task("folder", "Install from a folder", if (running.any { it.ai != null }) "Every driver (.zip) in it, and Qualcomm's package (.aar) for the AI processor" else "Every driver (.zip) in it", pick = FilePick("Pick the folder", true)) { ctx, input, progress ->
                driverFolder(ctx, File(input.path!!), stores, running.mapNotNull { it.ai }, progress)
            },
        )),
        SettingsSection(Topic.PERFORMANCE, "Installed", drivers.filter { !it.bundled }.map { d ->
            Setting.Task("delete ${d.name} ${d.version}", "Delete ${d.name}", d.version, danger = true, confirm = "Games that use this driver go back to the default.") { ctx, _, _ ->
                val problem = d.ids.firstNotNullOfOrNull { (store, id) ->
                    if (store.default(ctx) == id) store.setDefault(ctx, GpuDrivers.SYSTEM)
                    store.delete(ctx, id)
                }
                if (problem == null) TaskResult.done("${d.name} was deleted.") else TaskResult.failed(problem)
            }
        }),
    ).filter { it.items.isNotEmpty() }
}

/** @return why no engine takes it, or null */
private fun installEverywhere(ctx: Context, stores: List<GpuDrivers>, zip: File): String? =
    stores.map { it.install(ctx, zip) }.let { answers -> if (answers.any { it == null }) null else answers.firstNotNullOfOrNull { it } ?: "No platform here uses GPU drivers." }

/** Drivers and packages for the AI processor that lie together: all of them flat, or sorted into the folders "drivers" and "npu". */
internal fun driverFolder(ctx: Context, dir: File, stores: List<GpuDrivers>, ai: List<AiFiles>, progress: Progress): TaskResult {
    val files = listOf(dir, File(dir, "drivers"), File(dir, "npu")).flatMap { d ->
        d.listFiles { f -> f.isFile && (f.name.endsWith(".zip", true) || ai.isNotEmpty() && f.name.endsWith(".aar", true)) }.orEmpty().sortedBy { it.name }
    }
    if (files.isEmpty()) return TaskResult.failed(if (ai.isEmpty()) "There is no driver (.zip) in this folder." else "There is no driver (.zip) and no AI processor package (.aar) in this folder.")
    val wrong = ArrayList<String>()
    for ((i, f) in files.withIndex()) {
        if (progress.cancelled()) return TaskResult.done("Stopped after $i of ${files.size} files.")
        progress.step(f.name, i * 100 / files.size)
        val pack = ai.isNotEmpty() && (f.name.endsWith(".aar", true) || f.parentFile?.name.equals("npu", true))
        val problem = if (pack) ai.map { it.install(ctx, f, progress) }.let { r -> if (r.any { it.ok }) null else r.first().message } else installEverywhere(ctx, stores, f)
        if (problem != null) wrong += "${f.name}: $problem"
    }
    val added = files.size - wrong.size
    return if (added == 0) TaskResult.failed(wrong.joinToString("\n")) else TaskResult.done((listOf("Added $added of ${files.size} files.") + wrong).joinToString("\n"))
}

/** What can be downloaded. Each engine asks the places that it knows; what comes is for every engine. */
private fun Model.downloadsPage(app: Application) = SettingsPage("Download a driver", running.filter { it.drivers?.online == true }.map { engine ->
    engine to {
        val stores = running.mapNotNull { it.drivers }
        val have = stores.map { s -> s.list(app).flatMap { listOf(it.id, it.name) }.map { it.trim().lowercase() }.toSet() }
        val offers = engine.drivers!!.offers(app).filter { o -> have.any { o.name.trim().lowercase() !in it } }
        if (offers.isEmpty()) listOf(SettingsSection(Topic.PERFORMANCE, "", listOf(
            Setting.Info("download_none", "Nothing to download", "The list could not be loaded. Check the connection and open this page again."),
        ))) else offers.groupBy { it.source }.map { (source, list) ->
            SettingsSection(Topic.PERFORMANCE, source, list.map { o ->
                Setting.Task("download $source ${o.name}", o.name, run = { ctx, _, progress ->
                    progress.step("Downloading", -1)
                    val zip = File(ctx.cacheDir, o.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80) + ".zip")   // some platforms show the file's name
                    try {
                        o.fetch(ctx, zip, progress)
                        installEverywhere(ctx, stores, zip)?.let { TaskResult.failed(it) } ?: TaskResult.done("${o.name} was installed.")
                    } catch (_: IOException) {
                        TaskResult.failed("The download did not finish. Check the connection and try again.")
                    } finally {
                        zip.delete()
                    }
                })
            })
        }
    }
})

// ---- game art ----

internal fun Model.openArt() = open(SettingsPage("Game art", listOf(null to {
    listOf(SettingsSection(Topic.PICTURE, "SteamGridDB", listOf(
        Setting.Text("key", "API key", "Make a free account at steamgriddb.com and copy the key from its Preferences.", prefs.steamGridDbKey, secret = true) { prefs.steamGridDbKey = it.trim(); searchArtAgain() },
        Setting.Toggle("fetch", "Get covers for games without one", "", prefs.fetchArt) { prefs.fetchArt = it; if (it) searchArtAgain() },
    ), "Only the names of your games, and what you search for, are sent."))
})))

// ---- licences ----

private fun Model.licencesPage(app: Application) = SettingsPage("Open-source licences", listOf(null to {
    listOf(SettingsSection(Topic.SYSTEM, "", about.licences.map { l ->
        Setting.Action("licence ${l.asset}", l.title, l.about) {
            go(Screen.Reading(l.title, app.assets.open(l.asset).use { it.readBytes().toString(Charsets.UTF_8) }))
        }
    }, "Allulator is free software under the GPL, version 3. Its source code: ${about.source}"))
}))
