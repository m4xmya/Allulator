package dev.nxnative.android

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import com.allulator.core.Setting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.File
import kotlin.math.hypot

/** An engine that takes the buttons and keeps where they are: kind, buttons, stick, x, y (of the view), radius (of its height) */
@Implements(className = "dev.nxnative.android.Native")
class ShadowTouch {
    @Suppress("unused", "UNUSED_PARAMETER")
    companion object {
        var layout = FloatArray(0)

        @Implementation @JvmStatic fun touchControlsSet(controls: FloatArray) = (controls.size / 6).also { layout = controls }
    }
}

/** The buttons over a Switch 2 game, on the phone they were drawn for (2772 by 1272). Written to build/screens too. */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [ShadowTouch::class], instrumentedPackages = ["dev.nxnative.android.Native"], qualifiers = "w924dp-h424dp-xxhdpi")
class NxTouchTest : NxTest() {
    private val elden = "0400F5802371E000"

    private fun buttons(id: String, w: Int = 2772, h: Int = 1272): TouchControls {
        val a = Robolectric.buildActivity(Activity::class.java, Intent().putExtra("title_id", id)).get()
        return TouchControls(a, true).apply {
            measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            layout(0, 0, w, h)
        }
    }

    private fun TouchControls.shot(name: String) = apply {
        val b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        draw(Canvas(b).apply { drawColor(0xFF4A6A58.toInt()) })
        File("build/screens/touch-$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { Bitmap.createScaledBitmap(b, width / 2, height / 2, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** What the game can be played with: the kinds, the buttons and the sticks */
    private fun there() = ShadowTouch.layout.toList().chunked(6).map { Triple(it[0].toInt(), it[1].toLong(), it[2].toInt()) }.toSet()
    private fun sticks() = there().count { it.first == 1 }
    private fun row() = row<Setting.Choice>(NxBridge.settings(ctx), "nx.touch.kind")

    @Test fun onlyEldenRingHasEldenRingsButtons() {
        assertEquals("auto", row().value)
        assertTrue(buttons(elden).shot("elden").art())
        val its = ShadowTouch.layout.toList()
        for (p in Profile.all().filter { it.titleId != elden }) {
            val b = buttons(p.titleId)
            assertFalse(p.name, b.art() || b.mobile())
            assertEquals("${p.name}: two sticks", 2, sticks())
        }
        buttons(one).shot("general")
        row().set.set("mobile")   // chosen for every game: still not Elden Ring's
        assertTrue(buttons(elden).art())
        assertEquals("Elden Ring's stay where they were", its, ShadowTouch.layout.toList())
        val b = buttons(one).shot("general-phone")
        assertTrue(b.mobile())
        assertFalse(b.art())
        assertFalse(its == ShadowTouch.layout.toList())
    }

    @Test fun theKindIsKeptForEveryGame() {
        for ((v, game, other) in listOf(Triple("pad", false, false), Triple("mobile", true, true), Triple("auto", true, false))) {
            row().set.set(v)
            assertEquals(v, row().value)
            assertEquals(v, game, buttons(elden).mobile())
            assertEquals(v, other, buttons(one).mobile())
        }
        assertFalse(Prefs.open(ctx, "touch_controls").contains("mobile"))
    }

    @Test fun thePhoneKindHasEveryButtonAndNoneLiesOverAnother() {
        row().set.set("mobile")
        buttons(elden)
        val all = there()
        for ((w, h) in listOf(2772 to 1272, 2400 to 1080, 1920 to 1200, 2208 to 1840, 1272 to 2772)) for (size in listOf(60, 100, 125, 150)) {
            val b = buttons(one, w, h)
            b.setStyle(90, size)
            assertEquals(all, there())
            if (w == 2772 && size == 150) b.shot("general-phone-150")
            val at = ShadowTouch.layout.toList().chunked(6).map { Triple(it[3] * w, it[4] * h, it[5] * h) }
            for ((i, p) in at.withIndex()) {
                assertTrue("$w x $h, $size%: button $i is off the screen", p.first - p.third > -1 && p.first + p.third < w + 1 && p.second - p.third > -1 && p.second + p.third < h + 1)
                for ((j, q) in at.withIndex()) if (j > i) assertTrue("$w x $h, $size%: buttons $i and $j", hypot(p.first - q.first, p.second - q.second) >= p.third + q.third - 1)
            }
        }
    }

    @Test fun movedButtonsBelongToTheirOwnKind() {
        row().set.set("mobile")
        val keys = listOf(elden, one).map { id ->
            Prefs.open(ctx, "touch_controls").edit().clear().putBoolean("mobile", true).commit()
            buttons(id).setPicturePosition(0f)
            Prefs.open(ctx, "touch_controls").all.keys.filter { it.startsWith("group") }.toSet()
        }
        assertEquals(14, keys[0].size)
        assertEquals(14, keys[1].size)
        assertEquals(emptySet<String>(), keys[0] intersect keys[1])
        assertTrue("what was moved in Elden Ring before is found", keys[0].all { "@mobile_" in it })
    }
}
