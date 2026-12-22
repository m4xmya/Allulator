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
import androidx.compose.ui.test.assertIsDisplayed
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
    private val recorder = object : Sounds { override fun play(cue: Cue, pan: Float) { heard += cue; this@LookAndSoundTest.pan = pan } }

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
        tap("Icon and colour")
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
                            Box(Modifier.weight(1f)) { com.allulator.shell.settings.SettingsScreen(page, NoActions) }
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

    private object NoActions : com.allulator.shell.settings.SettingsActions {
        override fun back() = Unit
        override fun of(engine: com.allulator.core.GameEngine?) = NoRows
    }
}
