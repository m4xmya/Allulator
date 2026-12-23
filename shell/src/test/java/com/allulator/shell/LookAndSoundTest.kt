package com.allulator.shell

import android.app.Application
import android.content.Intent
import android.content.pm.ShortcutManager
import android.view.KeyEvent as Press
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.allulator.core.EngineId
import com.allulator.core.Launch
import com.allulator.core.SharedDefaults
import com.allulator.shell.home.HomeActions
import com.allulator.shell.home.HomeScreen
import com.allulator.shell.settings.openSettings
import com.allulator.shell.start.AGREEMENT_VERSION
import com.allulator.ui.Accent
import com.allulator.ui.AllulatorTheme
import com.allulator.ui.Cue
import com.allulator.ui.Sounds
import com.allulator.ui.ThemeChoice
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What the person hears, one sound for each thing done, and the app in its six colours. */
@OptIn(ExperimentalTestApi::class)
class LookAndSoundTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor", "Night Ferry", "Orbit")
    private val heard = mutableListOf<Cue>()
    private var pan = 0f
    private val recorder = object : Sounds { override fun play(cue: Cue, pan: Float, rate: Float) { heard += cue; this@LookAndSoundTest.pan = pan } }

    private fun open(view: HomeView = HomeView.GRID, controller: Boolean = false, before: (Model) -> Unit = {}): Model {
        AppPrefs(app).run { agreement = AGREEMENT_VERSION; homeView = view }
        val model = Model(app, listOf(win), About("1", "", listOf(LegalText("Wine", "LGPL 2.1", "wine.txt"))), Workers(now) { now }, sounds = recorder) { true }
        model.activity = compose.activity
        before(model)
        model.prepare()
        lateinit var modes: InputModeManager
        compose.setContent { modes = LocalInputModeManager.current; AllulatorUi(model) { } }
        if (controller) compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        return model
    }

    private fun press(key: Key) { compose.onRoot().performKeyInput { pressKey(key) }; compose.waitForIdle() }
    private fun tap(text: String) { compose.onNodeWithText(text).performScrollTo().performClick(); compose.waitForIdle() }

    /** What [act] sounded like. */
    private fun sound(act: () -> Unit): List<Cue> { heard.clear(); act(); compose.waitForIdle(); return heard.toList() }

    @Test fun homeGreetsOnce() {
        val model = open()
        assertEquals(listOf(Cue.BOOT), heard)
        assertEquals(emptyList<Cue>(), sound { model.prepare() })
    }

    @Test fun aShortcutIsHeardAsTheGameStarting() {
        open { it.playFromOutside(win.games[0].uid) }
        assertEquals(listOf(Cue.LAUNCH), heard)
        assertEquals("start Hollow Harbor", win.log.last())
    }

    @Test fun theWayBackFromAGameIsQuiet() {
        AppPrefs(app).away = true   // Android closed Allulator while the game ran
        open()
        assertEquals(emptyList<Cue>(), heard)
        assertTrue(!AppPrefs(app).away)
    }

    @Test fun aStepOfTheFocusIsHeardAndTheFirstRowIsNot() {
        val model = open(controller = true)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionRight) })
        assertEquals(listOf(Cue.SELECT), sound { compose.runOnIdle { model.openSettings(app) } })   // its first row has the focus, unheard
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionDown) })
        assertEquals(listOf(Cue.SELECT), sound { press(Key.DirectionCenter) })                      // a choice opens, unheard again
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionDown) })
        assertEquals(listOf(Cue.BACK), sound { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } })
        assertEquals(listOf(Cue.BACK), sound { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } })
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun theCarouselMovesAndEnds() {
        open(HomeView.CAROUSEL, controller = true)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionRight) })
        assertEquals(1f, pan)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionLeft) })
        assertEquals(-1f, pan)
        assertEquals(listOf(Cue.EDGE), sound { press(Key.DirectionLeft) })
        // a held key says it once
        assertEquals(emptyList<Cue>(), sound {
            compose.runOnUiThread { compose.activity.dispatchKeyEvent(Press(0, 0, Press.ACTION_DOWN, Press.KEYCODE_DPAD_LEFT, 3)) }
        })
        assertEquals(listOf(Cue.LAUNCH), sound { press(Key.ButtonA) })
    }

    @Test fun aGamesSheetASwitchAndAChoice() {
        val model = open()
        assertEquals(listOf(Cue.SHEET), sound { compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() } })
        assertEquals(listOf(Cue.SELECT), sound { tap("Game settings") })
        assertEquals(listOf(Cue.SELECT), sound { tap("Performance") })
        assertEquals(listOf(Cue.ON), sound { tap("Keep the graphics chip fast") })
        assertEquals(listOf(Cue.OFF), sound { tap("Keep the graphics chip fast") })
        assertNull(model.over)
    }

    @Test fun startsAndFailures() {
        val model = open()
        assertEquals(listOf(Cue.LAUNCH), sound { compose.onNodeWithContentDescription("Orbit").performClick() })
        win.launch = { Launch.Ask("Start it anyway?", "Start") { heard += Cue.DONE } }
        assertEquals(listOf(Cue.SELECT), sound { compose.onNodeWithContentDescription("Orbit").performClick() })
        assertEquals(listOf(Cue.BACK), sound { tap("Cancel") })
        compose.onNodeWithContentDescription("Orbit").performClick()
        assertEquals(listOf(Cue.DONE, Cue.LAUNCH), sound { tap("Start") })   // DONE: this test's own mark that it ran
        win.launch = { Launch.Blocked("Its file is gone.") }
        assertEquals(listOf(Cue.ERROR), sound { compose.onNodeWithContentDescription("Orbit").performClick() })
        assertEquals(listOf(Cue.BACK), sound { tap("OK") })
        model.prefs.away = false
        win.launch = { Launch.Start { error("no such activity") } }
        assertEquals(listOf(Cue.ERROR), sound { compose.onNodeWithContentDescription("Orbit").performClick() })
        assertTrue(!model.prefs.away)
    }

    @Test fun addingWorksOrNot() {
        val folder = File(app.filesDir, "picked").apply { mkdirs() }
        val good = File(folder, "Lamp.exe").apply { writeText("x") }
        val bad = File(folder, "photo.jpg").apply { writeText("x") }
        val model = open()
        assertEquals(listOf(Cue.SELECT), sound { compose.runOnIdle { model.addGame() } })
        val browse = model.screens.last() as Screen.Browse
        assertEquals(listOf(Cue.ERROR), sound { compose.runOnIdle { browse.then(bad) } })
        tap("OK")
        assertEquals(listOf(Cue.SELECT), sound { compose.runOnIdle { browse.then(good) } })
        assertEquals(listOf(Cue.DONE), sound { tap("Add to library") })
    }

    @Test fun theColourIsChosenAndKept() {
        val model = open()
        compose.runOnIdle { model.openSettings(app) }
        compose.onNodeWithText("Bone").assertIsDisplayed()
        compose.onNodeWithText("Icon and colour").performTouchInput { click(androidx.compose.ui.geometry.Offset(40f, 40f)) }   // beside the icons in it
        compose.waitForIdle()
        picture("colours_bone")
        assertEquals(listOf(Cue.SELECT), sound { tap("Ice") })
        assertEquals(Over.Colours, model.over)   // it stays open: the app changes behind it
        picture("colours_ice")
        assertEquals("ICE", SharedDefaults.accent(app))
        assertEquals(Accent.ICE, Accent.of(app))   // the menu over a game asks here
        assertEquals(Accent.ICE, AppPrefs(app).accent)
        assertEquals(listOf(Cue.BACK), sound { compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() } })
        compose.onNodeWithText("Ice").assertIsDisplayed()   // the row says it
    }

    private fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes().single().config.let { c -> c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") ?: c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "" }

    /** As the design has it: the six icons, the theme and the sounds change on their own rows, with left and right. */
    @Test fun leftAndRightChangeTheLook() {
        val model = open(controller = true)
        compose.runOnIdle { model.openSettings(app) }
        compose.waitForIdle()
        assertEquals("Icon and colour Bone", focused())
        assertEquals(listOf(Cue.EDGE), sound { press(Key.DirectionLeft) })
        assertEquals(-1f, pan)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionRight) })
        assertEquals("Icon and colour Orange", focused())
        assertEquals(Accent.ORANGE, model.prefs.accent)
        picture("settings_row_orange")
        press(Key.DirectionDown)
        assertEquals("Theme Dark", focused())
        assertEquals(listOf(Cue.ON), sound { press(Key.DirectionRight) })
        assertEquals("Theme Light", focused())
        picture("settings_row_orange_light")
        assertEquals(listOf(Cue.OFF), sound { press(Key.DirectionLeft) })
        press(Key.DirectionDown)
        assertEquals(emptyList<Cue>(), sound { press(Key.DirectionRight) })   // the player answers in the new set
        assertEquals("GLASS", model.prefs.sounds.name)
        press(Key.DirectionDown)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionLeft) })
        assertEquals(70, model.prefs.loud)
        // the way down has an end, and it is heard
        repeat(30) { press(Key.DirectionDown) }
        assertEquals(listOf(Cue.EDGE), sound { press(Key.DirectionDown) })
    }

    @Test fun aTapOnAnIconInTheRowTakesIt() {
        val model = open()
        compose.runOnIdle { model.openSettings(app) }
        assertEquals(listOf(Cue.SELECT), sound { compose.onNodeWithContentDescription("Lime").performClick() })
        assertEquals(Accent.LIME, model.prefs.accent)
        assertNull(model.over)
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun theButtonsThatOnlyHomeHas() {
        val model = open(HomeView.CAROUSEL, controller = true)
        assertEquals(listOf(Cue.SELECT), sound { press(Key.ButtonR1) }); assertEquals(Accent.ORANGE, model.prefs.accent)
        press(Key.ButtonL1)
        assertEquals(listOf(Cue.SELECT), sound { press(Key.ButtonL1) }); assertEquals(Accent.RED, model.prefs.accent)
        press(Key.ButtonX); assertEquals("GLASS", model.prefs.sounds.name)
        press(Key.ButtonX); press(Key.ButtonX); assertEquals("WOOD", model.prefs.sounds.name)
        assertEquals(listOf(Cue.BOOT), sound { press(Key.ButtonStart) })
        assertTrue(!model.opening)
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionRight) })   // Home has the focus again
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun aGamesSheetWithAController() {
        val model = open(HomeView.CAROUSEL, controller = true)
        assertEquals(listOf(Cue.SHEET), sound { press(Key.ButtonY) })
        assertEquals("Play", focused())
        picture("sheet_play")
        assertEquals(listOf(Cue.EDGE), sound { press(Key.DirectionUp) })
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionDown) })
        picture("sheet_line")
        repeat(8) { press(Key.DirectionDown) }
        assertEquals("Remove from library", focused())
        assertEquals(listOf(Cue.EDGE), sound { press(Key.DirectionDown) })
        assertEquals(listOf(Cue.BACK), sound { press(Key.ButtonY) })   // Y opened it, Y closes it
        assertNull(model.over)
        assertEquals("start", win.log.lastOrNull { it.startsWith("start ") } ?: "start")
    }

    /** The cover comes up while the game's window is on its way, and Home is there when the person comes back. */
    @Test @Config(qualifiers = PHONE_WIDE) fun theCoverComesUpWhenAGameStarts() {
        val model = open(HomeView.CAROUSEL, controller = true)
        compose.mainClock.autoAdvance = false
        compose.onRoot().performKeyInput { pressKey(Key.ButtonA) }
        compose.mainClock.advanceTimeBy(150)
        assertEquals("start Hollow Harbor", win.log.last())   // the game does not wait for it
        assertEquals("Hollow Harbor", model.leavingFor!!.ref.title)
        picture("game_starts_1")
        compose.mainClock.advanceTimeBy(900)
        picture("game_starts_2")
        compose.runOnUiThread { model.prepare() }   // back from the game
        compose.mainClock.advanceTimeBy(500)
        assertNull(model.leavingFor)
        picture("game_starts_3")
        compose.mainClock.autoAdvance = true
        assertEquals(listOf(Cue.MOVE), sound { press(Key.DirectionRight) })
    }

    @Test fun aNewSetOfSoundsAnswersItself() {
        val model = open()
        compose.runOnIdle { model.openSettings(app) }
        tap("Sounds")
        assertEquals(emptyList<Cue>(), sound { tap("Glass") })   // the player plays it in the new set (UiSounds.set)
        assertEquals("GLASS", model.prefs.sounds.name)
    }

    @Test fun aPinnedGameNamesTheWindow() {
        val model = open()
        shadowOf(app.getSystemService(ShortcutManager::class.java)).setIsRequestPinShortcutSupported(true)
        compose.runOnIdle { model.pin(model.games!!.first()) }
        val shortcut = app.getSystemService(ShortcutManager::class.java).pinnedShortcuts.single()
        assertEquals(compose.activity.javaClass.name, shortcut.intent!!.component!!.className)
        assertEquals(Intent.ACTION_VIEW, shortcut.intent!!.action)
        assertEquals("windows:Hollow Harbor".substringAfter(':'), shortcut.intent!!.getStringExtra(Model.EXTRA_GAME)!!.substringAfter(':'))
    }

    /** To look at: Home and the settings in all six, dark and light. */
    @Test @Config(qualifiers = "w914dp-h1600dp-xhdpi") fun allSixColours() {
        val games = Samples.games()
        var dark by mutableStateOf(true)
        var part by mutableStateOf(0)
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.openSettings(app)
        val page = (model.screens.last() as Screen.Page).page
        val nothing = HomeActions({}, {}, {}, {}, {})
        compose.setContent {
            androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                Accent.entries.drop(part * 3).take(3).forEach { accent ->
                    AllulatorTheme(if (dark) ThemeChoice.DARK else ThemeChoice.LIGHT, accent) {
                        Row(Modifier.fillMaxWidth().weight(1f)) {
                            Box(Modifier.weight(1f)) { HomeScreen(games, HomeView.CAROUSEL, "", nothing) }
                            Box(Modifier.weight(1f)) { com.allulator.shell.settings.SettingsScreen(page, NoActions(accent)) }
                        }
                    }
                }
            }
        }
        for (d in listOf(true, false)) for (p in 0..1) {
            dark = d; part = p
            compose.waitForIdle()
            picture("colours_${if (d) "dark" else "light"}_$p")
        }
    }

    private object NoRows : com.allulator.ui.RowActions {
        override fun change(set: () -> Unit) = Unit
        override fun choose(setting: com.allulator.core.Setting.Choice) = Unit
        override fun type(setting: com.allulator.core.Setting.Text) = Unit
        override fun act(action: com.allulator.core.ActivityAction) = Unit
        override fun task(task: com.allulator.core.Setting.Task) = Unit
        override fun open(page: com.allulator.core.Setting.Page) = Unit
    }

    /** Allulator's own rows: the one with the icons in it too. */
    private class OwnRows(private val accent: Accent) : com.allulator.ui.RowActions by NoRows {
        override val colours get() = com.allulator.ui.Colours(accent) { _, _ -> }
        override fun turn(setting: com.allulator.core.Setting.Choice, by: Int) = false
    }

    private class NoActions(private val accent: Accent) : com.allulator.shell.settings.SettingsActions {
        override fun back() = Unit
        override fun of(engine: com.allulator.core.GameEngine?) = OwnRows(accent)
    }
}
