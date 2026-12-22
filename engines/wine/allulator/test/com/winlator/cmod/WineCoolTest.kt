package com.winlator.cmod

import com.allulator.core.Launch
import com.allulator.core.Setting
import com.winlator.cmod.contentdialog.DXVKConfigDialog
import com.winlator.cmod.core.EnvVars
import com.winlator.cmod.core.KeyValueSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WineCoolTest : WineTest() {
    private fun shortcut(key: String) = WineLibrary.open(ctx, key)!!
    private fun values(key: String) = shortcut(key).let { s ->
        listOf("nativeFpsLimit", "screenSize", "rendererFilterMode").map { s.getExtra(it) } + KeyValueSet(s.getExtra("dxwrapperConfig")).get(WineCool.LOW_DETAIL)
    }
    private fun choose(key: String, value: String) =
        (WineBridge.gameSettings(ctx, game(key))!!.flatMap { it.items }.first { it.key == "cool" } as Setting.Choice).set.set(value)
    private fun all(on: Boolean) = (WineSettings.read(ctx).flatMap { it.items }.first { it.key == "win_cool" } as Setting.Toggle).set.set(on)

    @Test fun oneStepDown() {
        assertEquals("960x540", WineCool.smaller("1280x720"))
        assertEquals("1280x720", WineCool.smaller("1920x1080"))
        assertEquals("1168x540", WineCool.smaller("1558x720"))
        assertNull(WineCool.smaller("960x540"))
        assertNull(WineCool.smaller("no size"))
    }

    @Test fun onAndOffAgain() {
        val key = add(exe(File(storage, "A/a.exe")), "A").key
        val before = values(key)
        choose(key, "1")
        assertEquals(listOf("30", "960x540", "2", "1"), values(key))
        choose(key, "0")
        assertEquals(before.dropLast(1) + "0", values(key))
    }

    @Test fun whatWasChangedByHandStays() {
        val key = add(exe(File(storage, "A/a.exe")), "A").key
        choose(key, "1")
        WineLibrary.edit(ctx, key) { putExtra("screenSize", "800x600") }
        choose(key, "0")
        assertEquals("800x600", values(key)[1])
        WineLibrary.edit(ctx, key) { putExtra("nativeFpsLimit", "25") }
        choose(key, "1")
        assertEquals("25", values(key)[0])   // cooler than 30 already
    }

    @Test fun forEveryGameButThoseWithTheirOwnChoice() {
        val a = add(exe(File(storage, "A/a.exe")), "A").key
        val b = add(exe(File(storage, "B/b.exe")), "B").key
        choose(b, "0")
        all(true)
        assertTrue(WineCool.isOn(shortcut(a)))
        assertFalse(WineCool.isOn(shortcut(b)))
        val c = add(exe(File(storage, "C/c.exe")), "C")
        assertTrue(WineBridge.play(ctx, c) is Launch.Start)
        assertTrue(WineCool.isOn(shortcut(c.key)))   // a game that came later
        all(false)
        assertFalse(WineCool.isOn(shortcut(a)) || WineCool.isOn(shortcut(c.key)))
    }

    @Test fun simplerTexturesReachDirectX() {
        fun config(low: String) = EnvVars().also { DXVKConfigDialog.setEnvVars(ctx, KeyValueSet("version=2.3.1,framerate=0,lowDetail=$low"), it) }.get("DXVK_CONFIG")
        assertTrue("d3d11.samplerLodBias = 0.5" in config("1"))
        assertEquals("", config("0"))
    }
}
