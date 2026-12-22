package com.K1rAQu.Machlator

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import com.allulator.core.Pads
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.ui.GameMenu
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

/** The menu in the window of a game ([GameActivity]). */
@Config(shadows = [ShadowGame::class], instrumentedPackages = ["com.K1rAQu.Machlator.MachlatorJni"], qualifiers = "w800dp-h360dp-land")
class MacWindowTest : MacTest() {
    private val game: GameActivity by lazy {
        val moon = MacBridge.add(ctx, MacBridge.find(ctx, app(File(tmp.root, "Moon"), "Moon")).single(), Progress.None).game!!
        GameLibrary.select(ctx, moon.key)
        Robolectric.buildActivity(GameActivity::class.java, Intent()).create().start().resume().visible().get().also { shadowOf(Looper.getMainLooper()).idle() }
    }
    /** One run in a process: it is remembered there. */
    @Before @After fun noGameRuns() { ReflectionHelpers.setStaticField(GameActivity::class.java, "gameRunning", false) }

    private val menu get() = part<GameMenu>("menu")
    private fun <T> part(name: String): T = ReflectionHelpers.getField(game, name)
    private fun shared(change: android.content.SharedPreferences.Editor.() -> Unit) { SharedDefaults.prefs(ctx).edit().apply(change).commit() }

    /** @return whether the window took both the pressing and the letting go */
    private fun press(code: Int): Boolean = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).map { game.dispatchKeyEvent(KeyEvent(it, code)) }.all { it }

    @Test fun backAndTheLogoButtonOpenAndCloseIt() {
        assertFalse(menu.isOpen)
        for (button in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_MODE)) {
            press(button)
            assertTrue(menu.isOpen)
            press(button)
            assertFalse(menu.isOpen)
        }
    }

    @Test fun theEditorOfTheButtonsTakesItsPlace() {
        press(KeyEvent.KEYCODE_BACK)
        val edit = part<MacMenu>("menuRows").sections().flatMap { it.items }.first { it.key == "layout_edit" } as Setting.Action
        edit.run.run(game)
        assertFalse(menu.isOpen)
        assertTrue(part<ControlsEditor>("editor").isShown)
        press(KeyEvent.KEYCODE_BACK)   // out of the editor, and only then into the menu
        assertFalse(part<ControlsEditor>("editor").isShown)
        assertFalse(menu.isOpen)
        press(KeyEvent.KEYCODE_BACK)
        assertTrue(menu.isOpen)
    }

    @Test fun whatIsChosenForAllControllersCounts() {
        shared { putInt(Pads.DEAD_ZONE, 25); putInt(Pads.RUMBLE, 40) }
        val pad = part<PhysicalGamepad>("physicalPad")
        assertEquals(0.25f, pad.deadZone)
        assertEquals(40, Rumble.strength)
        press(KeyEvent.KEYCODE_BACK)
        shared { putInt(Pads.DEAD_ZONE, Pads.STANDARD); putInt(Pads.RUMBLE, 0) }
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(PhysicalGamepad.DEAD_ZONE, pad.deadZone)
        assertEquals(0, Rumble.strength)
        // A button that does nothing is not left to Android, which makes Back of B. One that is the logo button now opens the menu.
        shared { putString(Pads.MAP, "${KeyEvent.KEYCODE_BUTTON_B}=${Pads.NOTHING},${KeyEvent.KEYCODE_BUTTON_THUMBR}=${KeyEvent.KEYCODE_BUTTON_MODE}") }
        assertTrue(press(KeyEvent.KEYCODE_BUTTON_B))
        assertFalse(menu.isOpen)
        press(KeyEvent.KEYCODE_BUTTON_THUMBR)
        assertTrue(menu.isOpen)
    }

    @Config(qualifiers = "w360dp-h800dp-port")
    @Test fun itWaitsForTheTurnOfTheScreen() {
        assertTrue(part("turnWhenReady"))
        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))   // the phone was not switched on just now
        press(KeyEvent.KEYCODE_BUTTON_MODE)
        press(KeyEvent.KEYCODE_BACK)
        assertFalse(menu.isOpen)
        assertFalse(part("quitting"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue(part("quitting"))
    }
}
