package com.allulator.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View
import com.allulator.ui.SideReadings.Heat
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The panel beside a game on the phone it was drawn for (2772 by 1272, the camera at the left), written to build/screens too. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = "w924dp-h424dp-xxhdpi")
class SideArtTest {
    private val view = View(RuntimeEnvironment.getApplication()).apply { layout(0, 0, W, H) }
    private val buttons = listOf(SideButton(Glyph.MENU, "Menu"), SideButton(Glyph.PAUSE, "Pause"), SideButton(Glyph.TOUCH_ON, "Touch"), SideButton(Glyph.SIDE, "Side"))
    private val hole = RectF(42f, 595f, 124f, 677f)   // the OnePlus 15's

    private fun art(platform: PlatformLook, camera: RectF? = hole) = SideArt(view, platform) { camera }.apply {
        title = when (platform) { PlatformLook.WINDOWS -> "Stray"; PlatformLook.SWITCH2 -> "ELDEN RING Tarnished Edition"; else -> "Control" }
        hints = listOf("Menu, up here", "Back on the phone", "Swipe from the right")
        keys = listOf("A" to "Confirm", "B" to "Back", "X" to "Interact", "Y" to "Action", "LB" to "Skill", "RB" to "Attack", "LT" to "Aim", "RT" to "Fire", "LS" to "Move", "RS" to "Look", "View" to "Map", "Menu" to "Pause").map { SideKey(it.first, it.second) }
        readings.apply {
            fresh = true; frameMs = 33.3f; gpuPercent = 61; cpuC = 62f; gpuC = 58f; memoryC = 54f; bodyC = 37f; batteryC = 36f
            battery = 44; charging = true; watts = 6.4f; gameBytes = 2_800_000_000L; ramTotal = 16_000_000_000L; ramFree = 4_000_000_000L; thermal = 0
            coresNow = floatArrayOf(2.7f, 4.6f); coresMax = floatArrayOf(3.6f, 4.6f)
        }
        for (i in 0..47) { readings.fps = if (i == 30) 21f else 30f + i % 3 * 0.4f; advance() }
    }

    private fun SideArt.shot(name: String, side: SideArt.Side, picture: RectF): SideArt = apply {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(b).apply { drawColor(0xFF33424A.toInt()) }
        draw(c, side, picture, buttons)
        val file = File("build/screens/side-$name.png").apply { parentFile!!.mkdirs() }
        val part = if (side == SideArt.Side.PATTERN) Bitmap.createScaledBitmap(b, W / 2, H / 2, true) else Bitmap.createBitmap(b, 0, 0, picture.left.toInt() + 40, H)
        file.outputStream().use { part.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyPlatformHasItsPanel() {
        for (p in listOf(PlatformLook.WINDOWS, PlatformLook.SWITCH2, PlatformLook.MAC)) {
            for (side in listOf(SideArt.Side.STATS, SideArt.Side.GUIDE)) {
                val a = art(p).shot("${p.name.lowercase()}-${side.name.lowercase()}", side, DOCKED)
                val found = (0 until DOCKED.left.toInt() step 6).flatMap { x -> (0 until H step 6).map { y -> a.buttonAt(x.toFloat(), y.toFloat()) } }.toSet()
                assertEquals(setOf(-1, 0, 1, 2, 3), found)
            }
            art(p).shot("${p.name.lowercase()}-pattern", SideArt.Side.PATTERN, MIDDLE)
        }
    }

    @Test fun theButtonsStayClearOfTheCameraAndThePicture() {
        val a = art(PlatformLook.WINDOWS).shot("clear", SideArt.Side.STATS, DOCKED)
        for (x in hole.left.toInt()..hole.right.toInt() step 4) for (y in hole.top.toInt()..hole.bottom.toInt() step 4) assertEquals(-1, a.buttonAt(x.toFloat(), y.toFloat()))
        for (y in 0 until H step 6) assertEquals(-1, a.buttonAt(DOCKED.left + 2f, y.toFloat()))
    }

    @Test fun aCameraAtACornerMovesTheWholePanel() {
        val a = art(PlatformLook.MAC, RectF(20f, 30f, 110f, 120f)).shot("corner", SideArt.Side.STATS, DOCKED)
        for (y in 0 until H step 6) assertEquals(-1, a.buttonAt(100f, y.toFloat()))
        assertTrue((112..500 step 4).any { x -> (0 until H step 6).any { a.buttonAt(x.toFloat(), it.toFloat()) == 0 } })
    }

    @Test fun framesThatWereAddedAndNoReadingsAtAll() {
        art(PlatformLook.WINDOWS, null).apply { readings.shownFps = 118f; readings.fps = 59f; readings.addedBy = "LSFG"; readings.thermal = 2; title = "The Legend of a Very Long Name" }.shot("added", SideArt.Side.STATS, DOCKED)
        SideArt(view, PlatformLook.SWITCH2) { null }.shot("nothing", SideArt.Side.STATS, DOCKED)
    }

    @Test fun aPictureOverTheWholeWidthLeavesNoPanel() {
        val a = art(PlatformLook.WINDOWS).shot("whole", SideArt.Side.STATS, RectF(0f, 60f, W.toFloat(), H - 60f))
        assertEquals(-1, a.buttonAt(60f, 200f))
    }

    @Test fun coresHeldDownAreNotHeat() {
        val r = SideReadings()
        assertEquals(Heat.UNKNOWN, r.heat())
        r.thermal = 0; r.cpuC = 42f; r.coresNow = floatArrayOf(1.1f, 4.6f); r.coresMax = floatArrayOf(3.6f, 4.6f)
        assertEquals(Heat.LIMITED, r.heat())
        r.gpuC = 104f
        assertEquals(Heat.HOT, r.heat())
        r.thermal = 2
        assertEquals(Heat.THROTTLING, r.heat())
        r.thermal = 0; r.gpuC = 50f; r.coresNow = floatArrayOf(3.6f, 4.6f)
        assertEquals(Heat.COOL, r.heat())
    }

    private companion object {
        const val W = 2772
        const val H = 1272
        val DOCKED = RectF(511f, 0f, 2772f, 1272f)
        val MIDDLE = RectF(255f, 0f, 2517f, 1272f)
    }
}
