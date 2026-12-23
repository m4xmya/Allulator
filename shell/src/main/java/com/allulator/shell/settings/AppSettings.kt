package com.allulator.shell.settings

import android.app.Application
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import com.allulator.core.FilePick
import com.allulator.core.LosslessFile
import com.allulator.core.Option
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.shell.HomeView
import com.allulator.shell.Model
import com.allulator.shell.Over
import com.allulator.shell.Screen
import com.allulator.ui.ACCENT_ROW
import com.allulator.ui.SoundSet
import com.allulator.ui.ThemeChoice
import java.io.File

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
        Setting.Choice(SOUNDS, "Sounds", "For moving, choosing and starting a game", SoundSet.entries.map { Option(it.name, it.label) }, prefs.sounds.name) { prefs.sounds = SoundSet.valueOf(it) },
        Setting.Range("sounds_loud", "How loud the sounds are", "They are off while the phone is on silent", min = 0, max = 100, step = 10, value = prefs.loud, unit = " %") { loud(it) },
        Setting.Choice("home_view", "Home", options = HomeView.entries.map { Option(it.name, it.label) }, value = prefs.homeView.name) { prefs.homeView = HomeView.valueOf(it) },
        Setting.Action("art", "Game art", "Covers and banners", if (prefs.steamGridDbKey.isEmpty()) "Off" else "On") { open(artPage()) },
    )),
    SettingsSection(Topic.SYSTEM, "Every game", overEveryGame(app)),   // also under Picture, with the side bars
    SettingsSection(Topic.SYSTEM, "Games", listOf(
        topicRow(app, Topic.PICTURE, "Side bars, overlay, refresh rate"),
        topicRow(app, Topic.PERFORMANCE, "Graphics drivers, frame generation, speed"),
        topicRow(app, Topic.CONTROLS, "Controllers, touch controls, rumble"),
        topicRow(app, Topic.SOUND, "How loud the games are"),
        topicRow(app, Topic.SAVES, "Back up and restore, and where they are kept"),
        topicRow(app, Topic.STORAGE, "Games folders, what takes space, and cleaning it"),
        topicRow(app, Topic.SYSTEM, "Compatibility files and checks"),
        topicRow(app, Topic.ADVANCED, "For experts"),
    ), "Each game also has settings of its own: hold its cover on Home."),
    SettingsSection(Topic.SYSTEM, "About", listOf(
        Setting.Action("agreement", "What you agreed to", "Your own, original games only") { go(Screen.Agreement) },
        Setting.Action("licences", "Open-source licences", "The projects Allulator is built on") { open(licencesPage(app)) },
        Setting.Action("update", "Look for a new version", "You have ${about.version}") { lookForUpdate(asked = true) },
        Setting.Toggle("updates", "Look by itself", "Once a day, on GitHub", prefs.updates) { prefs.updates = it },
    )),
)

private fun Model.topicRow(app: Application, topic: Topic, note: String) =
    Setting.Action("topic_${topic.name}", topic.title, note) { open(topicPage(app, topic)) }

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
        Topic.PERFORMANCE -> listOf(SettingsSection(topic, "Graphics", listOfNotNull(
            if (running.any { it.drivers != null }) Setting.Action("drivers", "Graphics drivers", "A newer driver can make games faster or fix their picture") { open(driversPage(app)) } else null,
            losslessRow(app, running.mapNotNull { it.lossless }),
        ))).filter { it.items.isNotEmpty() }
        Topic.CONTROLS -> {
            val names = Pads.connected().map { it.name.orEmpty().ifEmpty { "Controller" } }

            listOf(SettingsSection(topic, "Controllers", listOf<Setting>(
                Setting.Action("pad_test", "Try your controller", names.joinToString(", ").ifEmpty { "None is connected" }) { go(Screen.Pad(PadTest(app) { back() })) },
            ) + Pads.settings(app), "The same for an Xbox or PlayStation controller, a Razer Kishi and any other, in every Windows, Switch 2 and Mac game. Android games have their own."))
        }
        else -> emptyList()
    }
}

private fun overEveryGame(app: Application): List<Setting> {
    val shared = SharedDefaults.prefs(app)
    return listOf(
        Setting.Toggle(SharedDefaults.OVERLAY, "Numbers over the game", "Frames per second and more", SharedDefaults.overlay(app)) { shared.edit().putBoolean(SharedDefaults.OVERLAY, it).commit() },
        Setting.Toggle(SharedDefaults.MAX_REFRESH, "Highest refresh rate", "Runs the screen at its fastest during a game", SharedDefaults.maxRefresh(app)) { shared.edit().putBoolean(SharedDefaults.MAX_REFRESH, it).commit() },
    )
}

/** What each button of a controller does. */
fun Model.openButtons(app: Application) = open(SettingsPage("Buttons", listOf(null to { listOf(Pads.buttons(app)) })))

// ---- Lossless.dll: picked once, although every engine keeps its own copy ----

private const val DLL = "Lossless.dll"

internal fun losslessRow(app: Application, stores: List<LosslessFile>): Setting? = when {
    stores.isEmpty() -> null
    stores.all { it.added(app) } -> Setting.Task("lossless_delete", "Delete $DLL", "Every game can add frames with it", "Added", danger = true, confirm = "Games can't add frames with Lossless Scaling afterwards.") { ctx, _, _ ->
        val problem = stores.mapNotNull { it.delete(ctx) }.firstOrNull()
        if (problem == null) TaskResult.done("$DLL was deleted.") else TaskResult.failed(problem)
    }
    else -> Setting.Task("lossless", "Add $DLL", "From your own copy of the program Lossless Scaling. Games can then add frames between their own", pick = FilePick("Pick $DLL", false, listOf(".dll"))) { ctx, input, progress ->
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

private fun Model.driversPage(app: Application) = SettingsPage("Graphics drivers", listOf(null to { driverRows(app) }))

private fun Model.driverRows(app: Application): List<SettingsSection> {
    val stores = running.mapNotNull { it.drivers }
    val drivers = sharedDrivers(stores.associateWith { it.list(app) })
    val current = stores.associateWith { it.default(app) }
    val system = current.values.all { it == GpuDrivers.SYSTEM }
    val used = drivers.firstOrNull { d -> d.ids.isNotEmpty() && d.ids.all { (store, id) -> current[store] == id } }
    val options = listOf(Option("", "The phone's own driver")) + drivers.map { Option(it.name + "\n" + it.version, it.name, it.version) }
    return listOf(
        SettingsSection(Topic.PERFORMANCE, "Driver", listOf(
            Setting.Choice("default", "Driver for games", "Games can also choose their own", options, when { system -> ""; used != null -> used.name + "\n" + used.version; else -> "Not the same for every game" }) { choice ->
                val driver = drivers.firstOrNull { it.name + "\n" + it.version == choice }
                for (store in stores) if (driver == null) store.setDefault(app, GpuDrivers.SYSTEM) else driver.ids[store]?.let { store.setDefault(app, it) }
            },
            Setting.Task("install", "Install a driver", "From a driver file (.zip) on this phone", pick = FilePick("Pick a driver file", false, listOf(".zip"))) { ctx, input, progress ->
                val file = File(input.path!!)
                val answers = stores.map { progress.step(file.name, -1); it.install(ctx, file) }
                if (answers.any { it == null }) TaskResult.done("The driver was installed.") else TaskResult.failed(answers.firstNotNullOf { it })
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

// ---- game art ----

private fun Model.artPage() = SettingsPage("Game art", listOf(null to {
    listOf(SettingsSection(Topic.PICTURE, "SteamGridDB", listOf(
        Setting.Text("key", "Your key", if (prefs.steamGridDbKey.isEmpty()) "Not set" else "Set", prefs.steamGridDbKey) { prefs.steamGridDbKey = it.trim(); searchArtAgain() },
        Setting.Toggle("fetch", "Get art by itself", "For games that have none", prefs.fetchArt) { prefs.fetchArt = it; if (it) searchArtAgain() },
    ), "Covers come from steamgriddb.com. Make a free account there, copy the API key from its Preferences, and paste it here. Only the names of your games are sent. You can also choose a picture of your own for any game."))
}))

// ---- licences ----

private fun Model.licencesPage(app: Application) = SettingsPage("Open-source licences", listOf(null to {
    listOf(SettingsSection(Topic.SYSTEM, "", about.licences.map { l ->
        Setting.Action("licence ${l.asset}", l.title, l.about) {
            go(Screen.Reading(l.title, app.assets.open(l.asset).use { it.readBytes().toString(Charsets.UTF_8) }))
        }
    }, "Allulator is free software under the GPL, version 3. Its source code: ${about.source}"))
}))
