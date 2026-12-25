package com.allulator.ui

import android.app.Application
import android.graphics.Bitmap
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.allulator.core.GameMenuSource
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w914dp-h411dp-xxhdpi")
class GameMenuTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val log = ArrayList<String>()
    private lateinit var menu: GameMenu

    private inner class Game : GameMenuSource() {
        var limit = "0"; var bars = "1"; var size = 100; var touch = true
        override var paused = false
        override val title = "Hollow Harbor"
        override fun status() = listOf("58 FPS", "41 °C")
        override fun pause(on: Boolean) { paused = on; log += "pause $on" }
        override fun shown(open: Boolean) { log += "shown $open" }
        override fun leave() { log += "leave" }
        override fun sections() = listOf(
            SettingsSection(Topic.PICTURE, "", listOf(
                Setting.Choice("bars", "Side bars", "What fills the empty space", listOf(Option("0", "Black"), Option("1", "Pattern")), bars) { bars = it },
                Setting.Range("size", "Size of the picture", "", 50, 100, 5, size, "%") { size = it },
            )),
            SettingsSection(Topic.PERFORMANCE, "", listOf(
                Setting.Choice("limit", "Frame limit", "", listOf(Option("0", "None"), Option("30", "30"), Option("60", "60")), limit) { limit = it },
                Setting.Page("more", "Frame generation", value = "Off") { listOf(SettingsSection(Topic.PERFORMANCE, "", listOf(Setting.Info("i", "Nothing here", "limit $limit")))) },
            )),
            SettingsSection(Topic.CONTROLS, "", listOf(
                Setting.Toggle("touch", "Buttons on the screen", "", touch) { if (!it && limit == "30") throw IllegalArgumentException("Not with 30."); touch = it },
                Setting.Task("save", "Take a picture", confirm = "Now?") { _, _, p -> p.step("Writing", 10); log += "task"; TaskResult.done("Saved.") },
            )),
        )
    }

    private val game = Game()

    @Before fun attach() {
        compose.activity.runOnUiThread { menu = GameMenu.attach(compose.activity, game) }
    }

    private fun ui(work: () -> Unit) { compose.runOnUiThread(work); compose.waitForIdle() }
    private fun key(code: Int): Boolean {
        var took = false
        ui { took = menu.key(KeyEvent(KeyEvent.ACTION_DOWN, code)) }
        ui { took = menu.key(KeyEvent(KeyEvent.ACTION_UP, code)) || took }
        return took
    }

    private fun stick(x: Float, y: Float): Boolean {
        val p = arrayOf(MotionEvent.PointerProperties().apply { id = 0 })
        val c = arrayOf(MotionEvent.PointerCoords().apply { setAxisValue(MotionEvent.AXIS_X, x); setAxisValue(MotionEvent.AXIS_Y, y) })
        val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_MOVE, 1, p, c, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_JOYSTICK, 0)
        var took = false
        ui { took = menu.motion(e) }
        return took
    }

    private fun focused(text: String) = compose.onAllNodes(isFocused()).fetchSemanticsNodes().any { hasText(text, substring = true).matches(it) }

    private fun picture(name: String) {
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        val view = compose.activity.window.decorView
        compose.runOnUiThread {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap).apply { drawColor(0xFF3A6B4F.toInt()) })
            file.outputStream().use { Bitmap.createScaledBitmap(bitmap, view.width * 2 / 5, view.height * 2 / 5, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test fun theGameKeepsItsKeysWhileItIsClosed() {
        assertFalse(key(KeyEvent.KEYCODE_BUTTON_A))
        assertFalse(key(KeyEvent.KEYCODE_BUTTON_START))
        assertFalse(stick(1f, 0f))
        assertEquals(emptyList<String>(), log)
    }

    @Test fun everythingWithAControllerAlone() {
        assertTrue(key(KeyEvent.KEYCODE_BUTTON_MODE))
        assertTrue(menu.isOpen)
        for (text in listOf("58 FPS", "41 °C")) compose.onNodeWithText(text).assertIsDisplayed()
        assertTrue(focused("Side bars"))
        picture("menu")
        key(KeyEvent.KEYCODE_BUTTON_A)
        picture("menu_choice")
        assertTrue(focused("Black"))
        key(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals("0", game.bars)
        stick(0f, 1f); stick(0f, 0f)
        stick(-1f, 0f); stick(0f, 0f)
        assertEquals(95, game.size)
        key(KeyEvent.KEYCODE_BUTTON_R1)
        assertTrue(focused("Frame limit"))
        key(KeyEvent.KEYCODE_DPAD_DOWN)
        key(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithText("limit 0").assertIsDisplayed()
        key(KeyEvent.KEYCODE_BUTTON_B)
        assertTrue(focused("Frame generation"))   // where it was
        assertTrue(menu.isOpen)
        key(KeyEvent.KEYCODE_BUTTON_B)
        assertFalse(menu.isOpen)
        assertEquals(listOf("shown true", "shown false"), log)
    }

    @Test fun theButtonsAboveTheRowsCanBeReached() {
        key(KeyEvent.KEYCODE_BUTTON_MODE)
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_UP) }
        repeat(3) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
        key(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithText("What the game has not saved yet is lost.").assertIsDisplayed()
        assertTrue(focused("Cancel"))   // the safe one
        key(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse("leave" in log)
        assertTrue(menu.isOpen)
    }

    @Test fun twoMiddleButtonsHeld() {
        ui { assertFalse(menu.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_SELECT))) }
        ui { assertFalse(menu.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_START))) }
        assertFalse(menu.isOpen)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(700, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
        assertTrue(menu.isOpen)
        SharedDefaults.prefs(compose.activity).edit().putInt(SharedDefaults.MENU_BUTTON, SharedDefaults.MENU_HELD).commit()
        ui { menu.close() }
        assertFalse(key(KeyEvent.KEYCODE_BUTTON_MODE))
        assertFalse(menu.isOpen)
    }

    @Test fun aButtonHeldWhileAnotherWindowCameIsForgotten() {
        ui { menu.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_SELECT)) }
        ui { compose.activity.window.decorView.dispatchWindowFocusChanged(false) }   // it is let go of in that window
        ui { compose.activity.window.decorView.dispatchWindowFocusChanged(true) }
        ui { menu.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_START)) }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(700, TimeUnit.MILLISECONDS)
        compose.waitForIdle()
        assertFalse(menu.isOpen)
    }

    @Test fun touch() {
        ui { menu.back() }
        assertTrue(menu.isOpen)
        compose.onNodeWithContentDescription("Pause").performClick()
        assertTrue(game.paused)
        compose.onNodeWithText("Performance").performClick()
        compose.onNodeWithText("Frame limit").performClick()
        compose.onNodeWithText("30").performClick()
        assertEquals("30", game.limit)
        compose.onNodeWithText("Controls").performClick()
        picture("menu_controls")
        compose.onNodeWithText("Buttons on the screen").performClick()
        compose.onNodeWithText("Not with 30.").assertIsDisplayed()
        assertTrue(game.touch)
        compose.onNodeWithContentDescription("Close the game").performClick()
        picture("menu_leave")
        compose.onNodeWithText("Close the game").performClick()
        assertEquals("leave", log.last())
        assertFalse(menu.isOpen)
    }

    @Test fun aTask() {
        ui { menu.open() }
        compose.onNodeWithText("Controls").performClick()
        compose.onNodeWithText("Take a picture").performClick()
        compose.onNodeWithText("Now?").assertIsDisplayed()
        compose.onAllNodes(hasText("Take a picture")).let { it[it.fetchSemanticsNodes().lastIndex].performClick() }
        compose.waitUntil(5000) { shadowOf(android.os.Looper.getMainLooper()).idle(); compose.onAllNodes(hasText("Saved.")).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("task" in log)
    }

    @Test @Config(qualifiers = "w411dp-h914dp-xxhdpi") fun held() {
        ui { menu.open() }
        picture("menu_tall")
        compose.onNodeWithText("Side bars").assertIsDisplayed()
    }
}
