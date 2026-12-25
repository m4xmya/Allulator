package com.allulator.shell.home

import android.app.Application
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.allulator.core.EngineId
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.shell.About
import com.allulator.shell.AllulatorUi
import com.allulator.shell.AppPrefs
import com.allulator.shell.FakeEngine
import com.allulator.shell.HomeView
import com.allulator.shell.Model
import com.allulator.shell.PHONE_WIDE
import com.allulator.shell.Screen
import com.allulator.shell.ScreenTest
import com.allulator.shell.Workers
import com.allulator.shell.start.AGREEMENT_VERSION
import com.allulator.shell.ui.line
import com.allulator.ui.Cue
import com.allulator.ui.Sounds
import com.allulator.ui.ThemeChoice
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The gear and the plus with a controller, from every Home. The events go in where Android puts them in, at the window's root: the D-pad
 * as keys, and the stick as movement, of which Android itself makes keys.
 */
class HomeReachTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val heard = mutableListOf<Cue>()
    private val recorder = object : Sounds { override fun play(cue: Cue, pan: Float, rate: Float) { heard += cue } }
    private lateinit var win: FakeEngine
    private lateinit var model: Model
    private val gear = "Settings"
    private val plus = "Add a game"

    private fun open(view: HomeView, count: Int, theme: ThemeChoice = ThemeChoice.DARK) {
        AppPrefs(app).run { agreement = AGREEMENT_VERSION; homeView = view; this.theme = theme }
        win = FakeEngine(EngineId.WINDOWS, ".exe", *Array(count) { "Game %02d".format(it + 1) })
        model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }, sounds = recorder) { true }
        model.activity = compose.activity
        model.prepare()
        lateinit var modes: InputModeManager
        compose.setContent { modes = LocalInputModeManager.current; AllulatorUi(model) { } }
        compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }   // what a phone does at the first press of a key
        compose.waitForIdle()
        heard.clear()
    }

    private fun send(e: InputEvent) = compose.runOnUiThread {
        val root = compose.activity.window.decorView.let { it.javaClass.getMethod("getViewRootImpl").invoke(it)!! }
        root.javaClass.getMethod("dispatchInputEvent", InputEvent::class.java).invoke(root, e)
    }

    private fun key(action: Int, code: Int, repeat: Int = 0) =
        send(KeyEvent(0, android.os.SystemClock.uptimeMillis(), action, code, repeat, 0, 7, 0, 0, InputDevice.SOURCE_DPAD or InputDevice.SOURCE_GAMEPAD))

    /** One press of the D-pad, and what it sounded like. */
    private fun press(code: Int): List<Cue> {
        heard.clear()
        key(KeyEvent.ACTION_DOWN, code)
        key(KeyEvent.ACTION_UP, code)
        compose.waitForIdle()
        return heard.toList()
    }

    /** The left stick is pushed that way and let go. */
    private fun push(x: Float, y: Float) {
        for ((dx, dy) in listOf(x to y, 0f to 0f)) {
            val at = MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_X, dx); setAxisValue(MotionEvent.AXIS_Y, dy) }
            val t = android.os.SystemClock.uptimeMillis()
            send(MotionEvent.obtain(t, t, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(at), 0, 0, 1f, 1f, 7, 0, InputDevice.SOURCE_JOYSTICK, 0))
            compose.waitForIdle()
        }
    }

    private fun back() { heard.clear(); compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }; compose.waitForIdle() }

    /** What has the focus. The row of covers has no name of its own: "". */
    private fun at(): String = compose.onAllNodes(isFocused()).fetchSemanticsNodes().single().config.let { c ->
        c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: c.getOrNull(SemanticsProperties.Text)?.joinToString() ?: ""
    }

    /** The game in the middle of the row. */
    private fun middle() = model.game(model.prefs.lastFocused)!!.ref.title

    private val up = KeyEvent.KEYCODE_DPAD_UP
    private val down = KeyEvent.KEYCODE_DPAD_DOWN
    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val a = KeyEvent.KEYCODE_DPAD_CENTER   // what Android makes of an A that nobody takes

    @Test @Config(qualifiers = PHONE_WIDE) fun fromTheRow() {
        open(HomeView.CAROUSEL, 5)
        assertEquals("", at())
        assertEquals(listOf(Cue.EDGE), press(up))
        assertEquals(listOf(Cue.MOVE), press(down)); assertEquals(gear, at())
        picture("reach_row_gear")
        assertEquals(listOf(Cue.EDGE), press(left)); assertEquals(gear, at())
        assertEquals(listOf(Cue.EDGE), press(down)); assertEquals(gear, at())
        assertEquals(listOf(Cue.MOVE), press(right)); assertEquals(plus, at())
        picture("reach_row_plus")
        assertEquals(listOf(Cue.EDGE), press(right)); assertEquals(plus, at())
        assertEquals(listOf(Cue.MOVE), press(left)); assertEquals(gear, at())
        assertEquals(listOf(Cue.MOVE), press(up)); assertEquals("", at())
        assertEquals(listOf(Cue.MOVE), press(right))
        assertEquals("Game 02", middle())   // the row goes on where it was
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun bothButtonsAct() {
        open(HomeView.CAROUSEL, 3)
        press(down)
        assertEquals(listOf(Cue.SELECT), press(a))
        assertEquals("Settings", (model.screens.single() as Screen.Page).page.title)
        back()
        assertEquals(gear, at())   // where it was
        press(right)
        assertEquals(listOf(Cue.SELECT), press(a))
        assertTrue(model.screens.single() is Screen.Browse)
        back()
        assertEquals(plus, at())
        assertEquals(emptyList<String>(), win.log.filter { it.startsWith("start ") })
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun rightAfterTheLastGame() {
        open(HomeView.CAROUSEL, 3)
        press(right); press(right)
        assertEquals("Game 03", middle())
        // held: it stops at the last game
        heard.clear()
        for (i in 1..4) key(KeyEvent.ACTION_DOWN, right, i)
        compose.waitForIdle()
        assertEquals("", at())
        assertEquals(listOf(Cue.MOVE), press(right)); assertEquals(gear, at())
        press(right); assertEquals(plus, at())
        press(up); assertEquals("", at())
        assertEquals("Game 03", middle())
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun backLeadsToTheGames() {
        open(HomeView.CAROUSEL, 3)
        press(down); press(right)
        back()
        assertEquals(listOf(Cue.BACK), heard)
        assertEquals("", at())
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun withTheStick() {
        open(HomeView.CAROUSEL, 3)
        push(0f, 1f); assertEquals(gear, at())
        push(1f, 0f); assertEquals(plus, at())
        push(-1f, 0f); assertEquals(gear, at())
        push(0f, -1f); assertEquals("", at())
        push(1f, 0f)
        assertEquals("Game 02", middle())
    }

    @Test fun fromTheGrid() {
        open(HomeView.GRID, 23)
        // down goes through every row first, although the buttons lie over the last column of it
        press(right); press(right)
        val seen = mutableListOf(at())
        repeat(8) { press(down); seen += at() }
        assertEquals(listOf("Game 03", "Game 06", "Game 09", "Game 12", "Game 15", "Game 18", "Game 21", "Game 23", gear), seen)
        picture("reach_grid_gear")
        // the last row came up with its captions, clear of the buttons over it
        val cover = compose.onNodeWithContentDescription("Game 23").getUnclippedBoundsInRoot()
        val button = compose.onNodeWithContentDescription(gear).getUnclippedBoundsInRoot()
        assertTrue("$cover $button", cover.bottom + 28.dp <= button.top)
        press(right); assertEquals(plus, at())
        assertEquals(listOf(Cue.EDGE), press(right))
        assertEquals(listOf(Cue.MOVE), press(up)); assertEquals("Game 23", at())
        assertEquals(listOf(Cue.MOVE), press(right)); assertEquals(gear, at())   // after the last game
        press(up); picture("reach_grid_last"); press(left); assertEquals("Game 22", at())
        press(down); assertEquals(gear, at())
        back(); assertEquals("Game 22", at())
        press(down); press(a)
        assertEquals("Settings", (model.screens.single() as Screen.Page).page.title)
    }

    @Test fun fromTheGridWithTheStick() {
        open(HomeView.GRID, 2)
        push(0f, 1f); assertEquals(gear, at())
        push(1f, 0f); assertEquals(plus, at())
        push(0f, -1f); assertEquals("Game 01", at())
    }

    @Test fun withNoGames() {
        open(HomeView.CAROUSEL, 0, ThemeChoice.LIGHT)
        assertEquals(plus, at())   // the button in the middle
        picture("reach_empty_light")
        assertEquals(listOf(Cue.MOVE), press(down)); assertEquals(gear, at())
        picture("reach_empty_gear_light")
        assertEquals(listOf(Cue.EDGE), press(right))
        press(up); assertEquals(plus, at())
        press(right); assertEquals(gear, at())
        assertEquals(listOf(Cue.SELECT), press(a))
        back(); back()
        assertEquals(plus, at())
        press(a)
        assertTrue(model.screens.single() is Screen.Browse)
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun thePlatformIsUnderTheGame() {
        open(HomeView.CAROUSEL, 2, ThemeChoice.LIGHT)
        compose.onNodeWithText("Windows").assertIsDisplayed()
        press(down)
        picture("reach_row_gear_light")
        win.games[0] = win.games[0].copy(status = GameStatus.BUSY, detail = "Copying, 40 %")
        compose.runOnIdle { model.refresh() }
        compose.onNodeWithText("Windows · Copying, 40 %").assertIsDisplayed()   // nothing of what was said there is lost
    }

    /** The words for all of them. */
    @Test fun everyPlatformHasItsName() {
        fun line(engine: EngineId, status: GameStatus = GameStatus.READY) = GameRef(engine, "k", "t", "", 0, status).line
        assertEquals(listOf("Windows", "Switch 2", "Mac", "Android", "PlayStation", "PlayStation 2", "PSP", "PS Vita", "Nintendo 64", "Nintendo DS", "Nintendo 3DS", "GameCube", "Game Boy Color", "Game Boy Advance"), EngineId.entries.map { line(it) })
        assertEquals("Switch 2 · Set up", line(EngineId.SWITCH2, GameStatus.NEEDS_SETUP))
    }
}
