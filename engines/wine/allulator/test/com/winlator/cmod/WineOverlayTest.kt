package com.winlator.cmod

import com.allulator.core.SharedDefaults
import com.winlator.cmod.container.Container
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.util.ReflectionHelpers

/** The numbers over a running game: the app's setting, until the environment or the game has its own. */
class WineOverlayTest : WineTest() {
    private fun mode(container: Container): Int {
        val activity = Robolectric.buildActivity(XServerDisplayActivity::class.java).get()
        ReflectionHelpers.setField(activity, "container", container)
        return ReflectionHelpers.callInstanceMethod(activity, "getHudMode")
    }

    @Test fun followsTheAppUntilThereIsAnOwnValue() {
        val container = Container(1).apply { rootDir = tmp.newFolder() }
        fun app(on: Boolean) = SharedDefaults.prefs(ctx).edit().putBoolean(SharedDefaults.OVERLAY, on).commit()
        app(true)
        assertEquals(2, mode(container))
        app(false)
        assertEquals(0, mode(container))
        container.putExtra("hudMode", "1")
        assertEquals(1, mode(container))
        app(true)
        container.putExtra("hudMode", "0")
        assertEquals(0, mode(container))
    }
}
