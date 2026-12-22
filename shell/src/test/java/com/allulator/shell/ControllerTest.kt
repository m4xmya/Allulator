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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.allulator.core.EngineId
import com.allulator.core.FilePick
import com.allulator.shell.settings.openSettings
import com.allulator.shell.start.AGREEMENT_VERSION
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** The whole way with a controller only: no touch. */
@OptIn(ExperimentalTestApi::class)
class ControllerTest : ScreenTest() {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor")
    private lateinit var model: Model

    private fun open(agreed: Boolean = true, access: () -> Boolean = { true }) {
        if (agreed) AppPrefs(app).agreement = AGREEMENT_VERSION
        val licence = LegalText("Wine", "LGPL 2.1", "wine.txt")
        model = Model(app, listOf(win), About("1", "", listOf(licence)), Workers(now) { now }, hasAccess = access)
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

    /** The text of what has the focus. */
    private fun at(): String = compose.onAllNodes(isFocused(), useUnmergedTree = false).fetchSemanticsNodes().joinToString("|") { n ->
        n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") ?: n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: "?"
    }

    /** What has the focus, and what can be reached from it by going down. */
    private fun walk(key: Key = Key.DirectionDown, most: Int = 40): List<String> {
        val seen = mutableListOf(at())
        repeat(most) { press(key); at().let { if (it != seen.last()) seen += it } }
        return seen
    }

    @Test fun theAgreementIsReadAndAgreedTo() {
        open(agreed = false)
        val all = walk()
        assertTrue(all.toString(), all.size >= 3)   // the text, the box, a button
        repeat(3) { press(Key.DirectionUp) }
        val box = app.getString(R.string.agreement_check)
        repeat(30) { if (at() != box) press(Key.DirectionDown) }
        press(Key.DirectionCenter)
        repeat(4) { if (at() != app.getString(R.string.agreement_yes)) press(Key.DirectionDown) }
        repeat(4) { if (at() != app.getString(R.string.agreement_yes)) press(Key.DirectionRight) }
        repeat(4) { if (at() != app.getString(R.string.agreement_yes)) press(Key.DirectionLeft) }
        press(Key.DirectionCenter)
        assertTrue(model.agreed)
    }

    @Test fun theFirstSetup() {
        open(access = { false })
        assertEquals("Allow access", at())
    }

    @Test fun homeReachesSettingsAndAdding() {
        open()
        val seen = walk(most = 6) + walk(Key.DirectionRight, 4) + walk(Key.DirectionLeft, 4)
        assertTrue(seen.toString(), seen.any { "Settings" in it } && seen.any { "Add a game" in it })
    }

    @Test fun everyPageOfTheSettings() {
        open()
        compose.runOnIdle { model.openSettings(app) }
        compose.waitForIdle()
        for (page in listOf("Picture", "Performance", "Controls", "Saves", "Storage", "Advanced", "Open-source licences", "What you agreed to")) {
            repeat(30) { if (page !in at()) press(Key.DirectionDown) }
            repeat(30) { if (page !in at()) press(Key.DirectionUp) }
            assertTrue("$page: ${at()}", page in at())
            press(Key.DirectionCenter)
            assertEquals(page, 2, model.screens.size)
            assertTrue("nothing has the focus on $page", at().isNotEmpty())
            compose.runOnIdle { model.back() }
            compose.waitForIdle()
            assertTrue("back from $page: ${at()}", page in at())   // where it was
        }
    }

    @Test fun textIsTypedAndSaved() {
        open()
        var saved = ""
        compose.runOnIdle { model.over = Over.Type("A name", "Harbor", false) { saved = it } }
        compose.waitForIdle()
        press(Key.DirectionDown)
        repeat(3) { if (at() != "Save") press(Key.DirectionRight) }
        assertEquals("Save", at())
        press(Key.DirectionCenter)
        assertEquals("Harbor", saved)
    }

    @Test fun aFolderIsOpenedAndTaken() {
        val root = File(app.cacheDir, "phone").apply { deleteRecursively() }
        File(root, "Games/Mine/deep").mkdirs()
        var taken: File? = null
        AppPrefs(app).lastFolder = root.path
        open()
        compose.runOnIdle { model.screens += Screen.Browse(FilePick("Pick a folder", true)) { taken = it } }
        compose.waitUntil(5000) { "Games" in at() }
        press(Key.DirectionCenter)
        compose.waitUntil(5000) { "Mine" in at() }   // goes on in the folder that was opened
        press(Key.DirectionCenter)
        compose.waitUntil(5000) { "deep" in at() }
        press(Key.ButtonX)
        assertEquals(File(root, "Games/Mine"), taken)
    }

    @Test fun aLongNoteIsReadToItsEnd() {
        open()
        val text = (1..120).joinToString("\n") { "Line $it" }
        compose.runOnIdle { model.over = Over.Note("Long", text) }
        compose.waitForIdle()
        assertEquals("OK", at())
        repeat(20) { press(Key.DirectionUp) }
        compose.onNodeWithText("Long").assertIsDisplayed()   // its title, above the text
        repeat(20) { press(Key.DirectionDown) }
        compose.onNodeWithText("OK").assertIsDisplayed()
    }

    @Test fun aGamesPageAndItsSettings() {
        open()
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
        open()
        press(Key.ButtonY)   // the game has the focus from the start
        moveTo("Remove from library")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithText("Remove from library").assertIsFocused()   // nothing below it, and Home is covered
    }
}
