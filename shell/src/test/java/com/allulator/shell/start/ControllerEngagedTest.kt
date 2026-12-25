package com.allulator.shell.start

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.allulator.core.EngineId
import com.allulator.shell.About
import com.allulator.shell.AllulatorUi
import com.allulator.shell.AppPrefs
import com.allulator.shell.FakeEngine
import com.allulator.shell.HomeView
import com.allulator.shell.Model
import com.allulator.shell.Over
import com.allulator.shell.PHONE_WIDE
import com.allulator.shell.Screen
import com.allulator.shell.ScreenTest
import com.allulator.shell.Workers
import com.allulator.shell.settings.PadTest
import com.allulator.shell.settings.openSettings
import com.allulator.ui.Accent
import com.allulator.ui.Cue
import com.allulator.ui.Sounds
import com.allulator.ui.ThemeChoice
import java.util.concurrent.Executor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** "Controller engaged": when it plays, how it ends, and what has the controller afterwards. */
@OptIn(ExperimentalTestApi::class)
class ControllerEngagedTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor", "Night Ferry", "Orbit")
    private val heard = mutableListOf<Cue>()
    private val ended = mutableListOf<Cue>()
    private val recorder = object : Sounds {
        override fun play(cue: Cue, pan: Float, rate: Float) { heard += cue }
        override fun stop(cue: Cue) { ended += cue }
    }
    private var here by mutableStateOf(true)
    private lateinit var modes: InputModeManager

    /** Home is there, and time stands still. */
    private fun home(controller: Boolean = true, look: AppPrefs.() -> Unit = {}): Model {
        AppPrefs(app).run { agreement = AGREEMENT_VERSION; look() }
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }, sounds = recorder) { true }
        model.activity = compose.activity
        model.prepare()
        model.opened()
        compose.setContent { modes = LocalInputModeManager.current; if (here) AllulatorUi(model) { } }
        if (controller) compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        heard.clear()
        return model
    }

    private fun Model.connect(name: String = "Xbox Wireless Controller") {
        compose.runOnUiThread { engage(7, name) }
        compose.waitForIdle()
        pass(32)   // composed, and the clock's first picture
    }

    private fun pass(ms: Long) = compose.mainClock.advanceTimeBy(ms)
    /** What a moment of the design is on the clock. */
    private fun design(ms: Long) = (ms / EngageTime.SPEED).toLong()
    private fun shown(name: String = ", Xbox Wireless Controller") = compose.onAllNodesWithContentDescription("Controller engaged$name").fetchSemanticsNodes().size
    private fun focused() = compose.onAllNodes(isFocused()).fetchSemanticsNodes()
    private fun onIt() = focused().single().config.let { it.getOrNull(SemanticsProperties.Text)?.joinToString() to it.getOrNull(SemanticsProperties.ContentDescription) }
    private fun started() = win.log.filter { it.startsWith("start ") }

    private fun moments(name: String) {
        var at = 0L
        for (ms in listOf(120L, 245L, 480L, 755L, 960L, 1130L, 1700L, 2100L, 2240L)) { val real = design(ms); pass(real - at); at = real; picture("engaged_${name}_%04d".format(ms)) }
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun onceAndThenHomeHasTheController() {
        val model = home(controller = false) { homeView = HomeView.CAROUSEL }
        model.connect()
        assertEquals(1, shown())
        assertEquals(0, compose.onAllNodesWithContentDescription("Hollow Harbor").fetchSemanticsNodes().size)   // nothing under it can be reached
        moments("wide")
        assertNotNull(model.engaged)
        pass(300)
        assertNull(model.engaged)
        assertEquals(0, shown())
        picture("engaged_wide_over")
        assertEquals(1, focused().size)   // also when the screen had been touched before
        assertEquals(listOf(Cue.ENGAGE), heard)
        assertEquals(emptyList<Cue>(), ended)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        pass(400)
        assertEquals(listOf(Cue.ENGAGE, Cue.MOVE), heard)
        assertEquals(win.games[1].uid, model.prefs.lastFocused)
    }

    @Test fun upright() {
        home().connect()
        moments("tall")
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun inEveryColour() {
        val model = home { homeView = HomeView.CAROUSEL }
        for (accent in Accent.entries) {
            compose.runOnUiThread { model.prefs.accent = accent; model.prefs.theme = if (accent == Accent.RED) ThemeChoice.LIGHT else ThemeChoice.DARK }
            model.connect(if (accent == Accent.ICE) "A controller with a name that is so long that it can not stand in one line under the A, whoever made it and why ever they did" else "DualSense Wireless Controller")
            pass(design(480)); picture("engaged_${accent.name}_0480")
            pass(design(1220)); picture("engaged_${accent.name}_1700")
            pass(1200)
            assertNull(model.engaged)
        }
    }

    @Test fun anyButtonEndsItAndDoesNothingElse() {
        val model = home { homeView = HomeView.CAROUSEL }
        for ((i, key) in listOf(Key.ButtonA, Key.DirectionCenter, Key.ButtonB, Key.ButtonStart, Key.DirectionRight, Key.ButtonR1).withIndex()) {
            model.connect()
            pass(if (i % 2 == 0) 300 else 1500)
            assertNotNull("$key", model.engaged)
            compose.onRoot().performKeyInput { pressKey(key) }
            pass(50)
            assertNull("$key", model.engaged)
            pass(400)
            assertEquals(0, shown())
            assertEquals("$key", 1, focused().size)
            assertEquals(i + 1, ended.size)   // its sound went with it
        }
        assertEquals(setOf(Cue.ENGAGE), heard.toSet())
        assertEquals(emptyList<String>(), started())
        assertEquals(Accent.BONE, model.prefs.accent)
    }

    @Test fun aTapEndsItAlsoWhereTheAppLiesOverIt() {
        val model = home(controller = false)
        for (ms in listOf(200L, 1700L, 2200L).map(::design)) {
            model.connect()
            pass(ms)
            compose.onRoot().performTouchInput { click(Offset(width * 0.25f, height * 0.2f)) }   // a game is there
            pass(50)
            assertNull(model.engaged)
            pass(400)
            assertEquals(0, shown())
        }
        assertEquals(3, ended.size)
        assertEquals(emptyList<String>(), started())
        assertNull(model.over)
    }

    @Test fun aSheetHasTheFocusAgain() {
        val model = home()
        compose.runOnUiThread { model.show(Over.OfGame(win.games[0].uid)) }
        compose.waitForIdle()
        pass(600)
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        pass(100)
        val before = onIt()
        model.connect()
        pass(design(1000))
        picture("engaged_sheet_1000")
        assertEquals(1, shown())
        pass(2000)
        assertNull(model.engaged)
        assertNotNull(model.over)
        assertEquals(before, onIt())
        picture("engaged_sheet_over")
    }

    @Test fun aPageOfTheSettingsHasTheFocusAgain() {
        val model = home()
        compose.runOnUiThread { model.openSettings(app) }
        compose.waitForIdle()
        pass(600)
        model.connect()
        pass(design(1700))
        picture("engaged_settings_1700")
        pass(1200)
        assertNull(model.engaged)
        assertEquals(1, focused().size)
        assertEquals(1, model.screens.size)
    }

    @Test fun notWhereItIsInTheWay() {
        val model = home()
        compose.runOnUiThread { model.openAgain(); model.engage(1, "a") }
        assertNull(model.engaged)                       // the opening
        compose.runOnUiThread { model.opened(); model.go(Screen.Pad(PadTest(app) { })); model.engage(1, "a") }
        assertNull(model.engaged)                       // "Try your controller"
        compose.runOnUiThread { while (model.screens.isNotEmpty()) model.back(); model.play(model.games!![0]); model.engage(1, "a") }
        assertNull(model.engaged)                       // a game starts
        compose.runOnUiThread { model.left(); model.engage(1, "a"); model.engage(2, "b") }
        assertEquals(1, model.engaged!!.id)             // one at a time
        compose.runOnUiThread { model.play(model.games!![0]) }
        assertNull(model.engaged)                       // a shortcut starts a game meanwhile
    }

    @Test fun notBeforeTheAgreement() {
        AppPrefs(app).agreement = 0
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }, sounds = recorder) { true }
        model.opened()
        model.engage(1, "a")
        assertNull(model.engaged)
    }

    @Test fun aWindowThatGoesInTheMiddleOfItEndsIt() {
        val model = home()
        model.connect("")
        pass(500)
        assertEquals(1, shown(""))   // a controller without a name
        here = false; compose.mainClock.autoAdvance = true; compose.waitForIdle()
        assertNull(model.engaged)
        assertEquals(listOf(Cue.ENGAGE), ended)
        here = true; compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithContentDescription("Hollow Harbor").fetchSemanticsNodes().size)
        assertEquals(listOf(Cue.ENGAGE), heard)
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun withoutAnimationsItOnlyStandsThere() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val model = home { homeView = HomeView.CAROUSEL }
        model.connect()
        pass(500)
        picture("engaged_calm")
        assertNotNull(model.engaged)
        pass(500)
        assertNull(model.engaged)
        assertEquals(listOf(Cue.DONE), heard)
        assertEquals(1, focused().size)
    }

    @Test fun theVibrationHasTheSameBeats() {
        val (ms, power) = EngageFeel.line(100)
        // at the design's own speed: 240, 90, 0, 20, 110, 30, 90, 25, 55, 25, 55, 25, 335, 160, 980, 20
        assertArrayEquals(longArrayOf(300, 113, 0, 25, 137, 38, 112, 31, 69, 31, 69, 31, 419, 200, 1225, 25), ms)
        assertEquals(2825L, ms.sum())
        assertEquals(listOf(100, 40, 50, 35, 40, 45, 70, 25).map { it * 255 / 100 }, power.filter { it > 0 })
        assertEquals(listOf(EngageTime.HIT, EngageTime.LATCH, EngageTime.PAD, *EngageTime.BUTTONS.toTypedArray(), EngageTime.LAND, EngageTime.HOME), EngageFeel.BEATS.map { it.at / 1000f })
        assertEquals(ms.size, power.size)
        assertEquals(50 * 255 / 100, EngageFeel.line(50).second.max())
    }
}
