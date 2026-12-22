package com.allulator.shell

import android.app.Application
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.allulator.core.EngineId
import com.allulator.shell.start.AGREEMENT_VERSION
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The whole way with a controller only: no touch. */
@OptIn(ExperimentalTestApi::class)
class ControllerTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor")
    private lateinit var model: Model

    @Before fun open() {
        AppPrefs(app).agreement = AGREEMENT_VERSION
        model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.activity = compose.activity
        model.prepare()
        lateinit var modes: InputModeManager
        compose.setContent { modes = LocalInputModeManager.current; AllulatorUi(model) { } }
        compose.runOnIdle { modes.requestInputMode(InputMode.Keyboard) }   // what a phone does at the first press of a key
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** Presses [key] until the row with [text] has the focus. */
    private fun moveTo(text: String, key: Key = Key.DirectionDown) {
        repeat(12) {
            if (compose.onAllNodes(isFocused()).fetchSemanticsNodes().any { hasText(text).matches(it) }) return
            press(key)
        }
        compose.onNodeWithText(text).assertIsFocused()
    }

    @Test fun aGamesPageAndItsSettings() {
        press(Key.ButtonY)   // the game has the focus from the start
        compose.onNodeWithText("Play").assertIsDisplayed()
        moveTo("Game settings")
        press(Key.DirectionCenter)
        compose.onNodeWithText("Resolution", useUnmergedTree = true)
        press(Key.ButtonR1)
        compose.onNodeWithText("Keep the graphics chip fast", useUnmergedTree = true).assertIsDisplayed()
        press(Key.ButtonR1)
        compose.onNodeWithText("Arguments", useUnmergedTree = true).assertIsDisplayed()
        press(Key.ButtonL1)
        moveTo("Keep the graphics chip fast")
        press(Key.DirectionCenter)
        assertTrue(win.turbo)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        assertEquals(65, win.speed)
    }

    @Test fun aSheetKeepsTheFocus() {
        press(Key.ButtonY)   // the game has the focus from the start
        moveTo("Remove from library")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithText("Remove from library").assertIsFocused()   // nothing below it, and Home is covered
    }
}
