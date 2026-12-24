package dev.nxnative.android

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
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

    // ---- moving and resizing one button (the editor) ----

    private class At(val x: Float, val y: Float, val r: Float)
    /** Every control by its kind, buttons and stick, in pixels */
    private fun TouchControls.at() = ShadowTouch.layout.toList().chunked(6).associate { Triple(it[0].toInt(), it[1].toLong(), it[2].toInt()) to At(it[3] * width, it[4] * height, it[5] * height) }
    private fun assertSame(what: String, a: At, b: At) = assertTrue(what, hypot(a.x - b.x, a.y - b.y) < 2 && kotlin.math.abs(a.r - b.r) < 1)

    private fun TouchControls.touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(0, 0, action, x, y, 0).let { onTouchEvent(it); it.recycle() }
    private fun TouchControls.tap(x: Float, y: Float) { touch(MotionEvent.ACTION_DOWN, x, y); touch(MotionEvent.ACTION_UP, x, y); draw() }
    private fun TouchControls.drag(x: Float, y: Float, dx: Float, dy: Float) {
        touch(MotionEvent.ACTION_DOWN, x, y)
        for (k in listOf(0f, 0.25f, 0.5f, 1f)) touch(MotionEvent.ACTION_MOVE, x + dx * k + 60, y + dy * k)   // the first 60 pixels only start the drag
        touch(MotionEvent.ACTION_UP, x + dx, y + dy)
        draw()
    }
    private fun TouchControls.draw() = draw(Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)))
    private fun TouchControls.tool(k: Int) = tool[k].let { tap(it.centerX(), it.centerY()) }
    private val smaller = 5; private val bigger = 6; private val hide = 7; private val groups = 8; private val reset = 3; private val done = 4
    private val aButton = Triple(0, 1L, 0); private val bButton = Triple(0, 2L, 0); private val zl = Triple(0, 1L shl 8, 0)

    @Test fun everyButtonIsMovedAndSizedByItselfInBothKinds() {
        for ((kind, id) in listOf("pad" to one, "mobile" to one, "auto" to elden)) {
            row().set.set(kind)
            val b = buttons(id)
            val before = b.at()
            b.startEditLayout(); b.draw()
            for (c in before.keys) {
                val was = b.at()
                val p = was.getValue(c)
                val dx = if (p.x < b.width / 2) 120f else -120f
                b.drag(p.x, p.y, dx, 0f)
                val now = b.at()
                assertSame("$kind: $c went where the finger went", At(p.x + dx, p.y, p.r), now.getValue(c))
                b.tool(bigger); b.tool(bigger)
                val big = b.at()
                assertEquals("$kind: $c is 120 %", p.r * 1.2f, big.getValue(c).r, 1.5f)
                b.tool(smaller); b.tool(smaller)
                for ((o, q) in was) if (o != c) assertSame("$kind: $o stays where it is while $c is changed", q, b.at().getValue(o))
                b.tool(bigger)
            }
            val changed = b.at()
            b.shot("editor-$kind")
            b.tool(done)
            assertFalse(b.editing())
            for ((c, q) in changed) assertSame("$kind: $c after Done", q, b.at().getValue(c))
            for ((c, q) in changed) assertSame("$kind: $c the next time", q, buttons(id).at().getValue(c))
            b.startEditLayout(); b.draw(); b.tool(reset); b.tool(done)
            for ((c, q) in before) assertSame("$kind: $c after Reset", q, b.at().getValue(c))
        }
    }

    @Test fun aGroupStillMovesTogetherAndLeavesWhatWasTakenOut() {
        row().set.set("pad")
        val b = buttons(one)
        b.startEditLayout(); b.draw()
        val first = b.at()
        val a = first.getValue(aButton)
        b.drag(a.x, a.y, -700f, 0f)            // A is taken out of the four
        b.tool(groups)
        val out = b.at()
        val x = out.getValue(bButton)
        b.drag(x.x, x.y, -60f, -50f)
        val now = b.at()
        assertSame("B and its group", At(x.x - 60, x.y - 50, x.r), now.getValue(bButton))
        assertSame("A stays", out.getValue(aButton), now.getValue(aButton))
        assertSame("ZL is of another group", out.getValue(zl), now.getValue(zl))
        b.tool(bigger)
        assertEquals("the group is bigger", x.r * 1.1f, b.at().getValue(bButton).r, 1.5f)
        assertSame("A keeps its size", out.getValue(aButton), b.at().getValue(aButton))
        b.shot("editor-groups")
    }

    @Test fun whatWasMovedBeforeThisVersionStaysThere() {
        row().set.set("pad")
        val b = buttons(one)
        val key = Prefs.open(ctx, "touch_controls").run { b.setPicturePosition(0.5f); all.keys.first { it.startsWith("group2@") } }
        val first = b.at()
        Prefs.open(ctx, "touch_controls").edit().putString(key, "-20.0 -10.0 1.2").commit()   // the four face buttons, moved as one
        val c = buttons(one)
        assertEquals(first.getValue(aButton).r * 1.2f, c.at().getValue(aButton).r, 1.5f)
        assertTrue(c.at().getValue(aButton).x < first.getValue(aButton).x)
        val moved = c.at()
        c.startEditLayout(); c.draw()
        val p = moved.getValue(aButton)
        c.drag(p.x, p.y, -150f, 0f)
        assertSame("A starts from where it was", At(p.x - 150, p.y, p.r), c.at().getValue(aButton))
        assertSame("B stays", moved.getValue(bButton), c.at().getValue(bButton))
    }

    @Test fun aTapChoosesAndHideHidesIt() {
        row().set.set("pad")
        val b = buttons(one)
        b.startEditLayout(); b.draw()
        val p = b.at().getValue(aButton)
        val all = b.at().size
        b.tool(hide)                             // nothing is chosen: nothing happens
        b.tap(p.x, p.y)
        b.tool(done)
        assertEquals("a tap alone hides nothing", all, b.at().size)
        b.startEditLayout(); b.draw()
        b.tap(p.x, p.y); b.tool(hide); b.tool(done)
        assertFalse(aButton in b.at())
        assertFalse(aButton in buttons(one).at())
        b.startEditLayout(); b.draw()
        b.tap(p.x, p.y); b.tool(hide); b.tool(done)
        assertTrue(aButton in b.at())
    }

    @Test fun nothingCanBeLostOffTheScreenOrUnderTheEditorsButtons() {
        for (kind in listOf("pad", "mobile")) {
            row().set.set(kind)
            val b = buttons(one)
            b.startEditLayout(); b.draw()
            val p = b.at().getValue(aButton)
            b.drag(p.x, p.y, 4000f, 0f)
            val edge = b.at().getValue(aButton)
            assertTrue(kind, edge.x + edge.r < b.width + 2)
            b.drag(edge.x, edge.y, -200f, 0f)     // comes back at once, however far it was dragged
            assertSame(kind, At(edge.x - 200, edge.y, edge.r), b.at().getValue(aButton))
            val t = b.tool[done].let { it.centerX() to it.centerY() }
            val q = b.at().getValue(aButton)
            b.drag(q.x, q.y, t.first - q.x, t.second - q.y)
            b.drag(t.first, t.second, 0f, 500f)   // dragged away from under Done, which did not answer
            assertTrue(kind, b.editing())
            assertSame(kind, At(t.first, t.second + 500, q.r), b.at().getValue(aButton))
            b.tool(done)
            assertFalse(kind, b.editing())
        }
    }

    @Test fun aBrokenEntryIsNotRead() {
        row().set.set("pad")
        val b = buttons(one)
        val was = b.at()
        b.setPicturePosition(0.5f)
        val key = Prefs.open(ctx, "touch_controls").all.keys.first { it.startsWith("own@") }
        for (bad in listOf("a", "a=", "a=1 2", "a=x y z 1", "nope=1 2 3 1", "a=NaN 0 1 1", ";;=", "a=1 2 3 4 5;b")) {
            Prefs.open(ctx, "touch_controls").edit().putString(key, bad).commit()
            assertEquals(bad, was.size, buttons(one).at().size)
        }
    }
}
