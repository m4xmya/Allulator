package com.winlator.cmod

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import com.winlator.cmod.widget.AspectFrameView
import com.winlator.cmod.widget.WinlatorHUD
import com.winlator.cmod.xconnector.UnixSocketConfig
import com.winlator.cmod.xenvironment.components.SysVSharedMemoryComponent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.robolectric.util.ReflectionHelpers

/** The bar beside the picture, the numbers over it, and a start that is broken off. */
class WineDockTest : WineTest() {
    @Test fun theNumbersStartBesideTheDock() {
        val hud = WinlatorHUD(ctx)
        hud.keepOff(500f)
        assertEquals(516f, hud.x)
        hud.keepOff(0f)
        assertEquals(16f, hud.x)
    }

    @Test fun aPlaceThePersonChoseStays() {
        val name = ReflectionHelpers.getStaticField<String>(WinlatorHUD::class.java, "PREFS")
        ctx.getSharedPreferences(name, Context.MODE_PRIVATE).edit().putFloat("hud_x", 900f).commit()
        val hud = WinlatorHUD(ctx)
        hud.keepOff(500f)
        assertEquals(900f, hud.x)
        hud.forceReset()
        assertEquals(516f, hud.x)
    }

    @Test fun theFourButtonsOfThePanelDoWhatTheySay() {
        val log = ArrayList<String>()
        val view = AspectFrameView(ctx)
        view.setActions(object : AspectFrameView.Actions {
            override fun openMenu() { log += "menu" }
            override fun togglePause() { log += "pause" }
            override fun toggleControls() { log += "controls" }
            override fun cycleMode() { log += "side" }
            override fun isPaused() = false
            override fun isControlsVisible() = true
            override fun rendererLabel() = "Vulkan"
        })
        view.setGameTitle("Stray")
        view.layout(0, 0, 1600, 720)
        view.setPictureRect(320f, 0f, 1280f, 720f)
        val canvas = Canvas(Bitmap.createBitmap(1600, 720, Bitmap.Config.ARGB_8888))
        for (mode in listOf(AspectFrameView.MODE_RIGHT_GUIDE, AspectFrameView.MODE_RIGHT_STATS)) {
            log.clear()
            view.setMode(mode)
            view.draw(canvas)
            for (x in 0 until 320 step 8) for (y in 0 until 720 step 8) view.handleDockTap(x.toFloat(), y.toFloat())
            assertEquals(setOf("menu", "pause", "controls", "side"), log.toSet())
        }
        view.setMode(AspectFrameView.MODE_PATTERN)
        view.draw(canvas)
        assertFalse(view.handleDockTap(60f, 60f))
    }

    /** "Cancel" before the environment was up ended in a crash. */
    @Test fun whatNeverStartedCanBeStopped() =
        SysVSharedMemoryComponent(null, UnixSocketConfig.createSocket(tmp.newFolder().path, "usr/tmp/.sysvshm/SM0")).stop()
}
