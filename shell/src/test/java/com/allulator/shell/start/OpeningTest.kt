package com.allulator.shell.start

import android.app.Application
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.pressKey
import com.allulator.core.EngineId
import com.allulator.shell.About
import com.allulator.shell.AllulatorUi
import com.allulator.shell.AppPrefs
import com.allulator.shell.FakeEngine
import com.allulator.shell.HomeView
import com.allulator.shell.Model
import com.allulator.shell.PHONE_WIDE
import com.allulator.shell.R
import com.allulator.shell.ScreenTest
import com.allulator.shell.Workers
import com.allulator.ui.Accent
import com.allulator.ui.Cue
import com.allulator.ui.Sounds
import com.allulator.ui.ThemeChoice
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The opening: when it is there, how long, and what is there afterwards. */
@OptIn(ExperimentalTestApi::class)
class OpeningTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor", "Night Ferry")
    private val heard = mutableListOf<Cue>()
    private val recorder = object : Sounds { override fun play(cue: Cue, pan: Float, rate: Float) { heard += cue } }
    private var here by mutableStateOf(true)
    private lateinit var modes: InputModeManager

    /** The app starts, and time stands still. */
    private fun start(agreed: Boolean = true, before: (Model) -> Unit = {}, look: AppPrefs.() -> Unit = {}): Model {
        AppPrefs(app).run { agreement = if (agreed) AGREEMENT_VERSION else 0; look() }
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }, sounds = recorder) { true }
        model.activity = compose.activity
        before(model)
        model.prepare()
        compose.mainClock.autoAdvance = false
        compose.setContent { modes = LocalInputModeManager.current; if (here) AllulatorUi(model) { } }
        compose.runOnUiThread { modes.requestInputMode(InputMode.Keyboard) }
        compose.mainClock.advanceTimeByFrame()
        return model
    }

    private fun pass(ms: Long) = compose.mainClock.advanceTimeBy(ms)
    private fun logo() = compose.onAllNodesWithContentDescription("Allulator").fetchSemanticsNodes().size
    private fun home() = compose.onAllNodesWithContentDescription("Hollow Harbor").fetchSemanticsNodes().size

    @Test @Config(qualifiers = PHONE_WIDE) fun onceAtTheStart() {
        val model = start { homeView = HomeView.CAROUSEL }
        assertEquals(listOf(Cue.BOOT), heard)
        assertEquals(1, logo())
        assertTrue(win.log.toString(), "started" in win.log && model.games!!.size == 2)   // the library was read meanwhile
        val moments = listOf(0L to "0", 300L to "1", 400L to "2", 900L to "3", 700L to "4")
        for ((ms, name) in moments) { pass(ms); assertEquals(1, logo()); assertEquals(0, home()); picture("opening_$name") }
        pass(200)   // it goes, and Home is under it already
        assertFalse(model.opening)
        assertEquals(1, home())
        picture("opening_5")
        pass(600)
        assertEquals(0, logo())
        picture("opening_6")
        assertEquals(1, compose.onAllNodes(isFocused()).fetchSemanticsNodes().size)   // the row can be moved at once
        assertEquals(listOf(Cue.BOOT), heard)
        // the window is made anew (another font size, another language), and the app comes back from the background
        here = false; compose.mainClock.autoAdvance = true; compose.waitForIdle()
        here = true; compose.runOnIdle { model.prepare() }; compose.waitForIdle()
        assertEquals(0, logo())
        assertEquals(listOf(Cue.BOOT), heard)
    }

    @Test fun inLightAndInColour() {
        start { theme = ThemeChoice.LIGHT; accent = Accent.SUNSET }
        pass(1500)
        picture("opening_sunset_tall")
        pass(1150)
        picture("opening_sunset_tall_goes_light")
    }

    @Test fun aWindowThatGoesInTheMiddleOfItEndsIt() {
        val model = start()
        pass(500)
        here = false; compose.mainClock.autoAdvance = true; compose.waitForIdle()
        assertFalse(model.opening)
        here = true; compose.waitForIdle()
        assertEquals(listOf(Cue.BOOT), heard)
        assertEquals(1, home())
    }

    @Test fun anyButtonEndsIt() {
        val model = start { homeView = HomeView.CAROUSEL }
        for (key in listOf(Key.ButtonA, Key.DirectionCenter, Key.ButtonB, Key.ButtonStart, Key.DirectionRight, Key.ButtonR1)) {
            pass(400)
            assertTrue("$key", model.opening)
            compose.onRoot().performKeyInput { pressKey(key) }
            pass(50)
            assertFalse("$key", model.opening)
            pass(600)
            assertEquals(0, logo()); assertEquals(1, home())
            compose.runOnIdle { model.openAgain() }
            compose.waitForIdle()   // time stands still, so the new state is only seen now
            pass(50)
        }
        assertEquals(setOf(Cue.BOOT), heard.toSet())   // nothing else was heard, chosen or started
        assertEquals(emptyList<String>(), win.log.filter { it.startsWith("start ") })
        assertEquals(Accent.BONE, model.prefs.accent)
    }

    @Test fun aTapEndsIt() {
        val model = start()
        pass(500)
        compose.onNodeWithContentDescription("Allulator").performTouchInput { click() }
        pass(50)
        assertFalse(model.opening)
        pass(500)
        assertEquals(0, logo()); assertEquals(1, home())
        assertEquals(emptyList<String>(), win.log.filter { it.startsWith("start ") })   // the tap was the opening's, not the game's under it
    }

    @Test fun notOnTheWayBackFromAGame() {
        val model = start { away = true }   // Allulator was closed while the game ran
        assertFalse(model.opening)
        assertEquals(0, logo()); assertEquals(1, home())
        pass(3000)
        assertEquals(emptyList<Cue>(), heard)
    }

    @Test fun notWhenAShortcutStartsAGame() {
        start(before = { it.playFromOutside(win.games[0].uid) })
        assertEquals(0, logo())
        assertEquals(listOf(Cue.LAUNCH), heard)
    }

    @Test fun theAgreementComesAfterIt() {
        val model = start(agreed = false)
        assertEquals(1, logo())
        assertEquals(emptyList<String>(), win.log)   // and nothing runs before it
        pass(3200)
        assertEquals(0, logo())
        compose.onNodeWithText(app.getString(R.string.agreement_title)).assertIsDisplayed()
        assertFalse(model.agreed)
    }

    @Test fun withoutAnimationsItOnlyStandsThere() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val model = start()
        pass(300)
        picture("opening_calm")
        assertTrue(model.opening)
        pass(800)
        assertFalse(model.opening)
    }
}
