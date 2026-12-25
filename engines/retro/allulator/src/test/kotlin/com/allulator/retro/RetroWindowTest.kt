package com.allulator.retro

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.View
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.retro.Images.with
import com.allulator.ui.GameMenu
import com.allulator.ui.SideView
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w924dp-h424dp-land-xxhdpi")
class RetroWindowTest : ConsoleTest() {
    private lateinit var a: RetroActivity
    private lateinit var shown: Game
    private val told get() = ShadowHost.told
    private fun <T> part(name: String): T = ReflectionHelpers.getField(if (name == "worker") a else a.over, name)
    private fun idle(ms: Long = 0) { shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }

    /** The worker of the window, then what it told the window. */
    private fun settle() { part<java.util.concurrent.ExecutorService>("worker").submit {}.get(20, TimeUnit.SECONDS); idle() }

    private fun open(console: Console, place: Boolean = false, before: (Game) -> Unit = {}) {
        val g = add(console, file("$console/Night Ferry (USA).${ending(console)}").with(image(console)))
        shown = game(g)
        before(shown)
        a = Robolectric.buildActivity(RetroActivity::class.java, Intent(ctx, RetroActivity::class.java).putExtra(RetroActivity.GAME, g.key).putExtra(RetroActivity.PLACE, place)).setup().get()
        a.window.decorView.run { measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY)); layout(0, 0, W, H) }
        surface()
        started = told.last { it.startsWith("start") }
        a.ready()
        idle()
        told.clear()
    }
    private var started = ""

    /** The system's part: the screen is there. */
    private fun surface() {
        val s = Surface(SurfaceTexture(1))
        val holder = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SurfaceHolder::class.java)) { _, m, _ -> if (m.name == "getSurface") s else null } as SurfaceHolder
        if (told.none { it.startsWith("start") }) a.surfaceChanged(holder, 1, W, H)
    }

    private fun menu(): GameMenu = part("menu")
    private fun sections(): List<SettingsSection> = RetroMenu(a, shown).sections()

    @Test fun theCoreGetsEverything() {
        open(Console.PS1) { Values(ctx, Console.PS1, it.id)["swanstation_GPU_ResolutionScale"] = "3" }
        val p = ShadowHost.paths
        assertTrue(p[0], p[0].endsWith("/libps1core.so"))
        assertEquals(shown.path, p[1])
        assertEquals(Dirs.system(ctx, Console.PS1).path, p[2])
        assertEquals("${shown.id}.srm", File(p[4]).name)
        assertEquals("3", ShadowHost.options["swanstation_GPU_ResolutionScale"])
        assertEquals("Vulkan", ShadowHost.options["swanstation_GPU_Renderer"])
        // The number of a DualShock there: with that of a plain pad with sticks its core plugs in none
        assertEquals("start " + List(8) { "261" }.joinToString(","), started)
    }

    /** What Android is told: it holds an app back in which nothing is played. */
    @Test fun androidKnowsWhenTheGameIsPlayed() {
        val g = add(Console.PS1, file("PS1/Night Ferry (USA).${ending(Console.PS1)}").with(image(Console.PS1)))
        shown = game(g)
        val window = Robolectric.buildActivity(RetroActivity::class.java, Intent(ctx, RetroActivity::class.java).putExtra(RetroActivity.GAME, g.key)).setup()
        a = window.get()
        surface()
        assertEquals(Over.LOADING, a.over.phase)
        a.ready(); idle()
        assertEquals(Over.PLAYING, a.over.phase)
        a.over.stop(true)
        assertEquals(Over.RESTING, a.over.phase)
        a.over.stop(false)
        assertEquals(Over.PLAYING, a.over.phase)
        menu().open(); idle(500)
        assertEquals(Over.RESTING, a.over.phase)
        menu().close(); idle(500)
        assertEquals(Over.PLAYING, a.over.phase)
        window.pause()
        assertEquals(Over.RESTING, a.over.phase)
        window.resume()
        assertEquals(Over.PLAYING, a.over.phase)
        a.over.close()
        assertEquals(Over.RESTING, a.over.phase)
    }

    @Test fun severalDiscsAreOnePlaylist() {
        for (i in 1..2) file("Tale (Disc $i).bin").with(Images.ps1())
        val r = bridge(Console.PS1)
        val g = r.add(ctx, r.find(ctx, tmp.root).single(), com.allulator.core.Progress.None).game!!
        shown = game(g)
        a = Robolectric.buildActivity(RetroActivity::class.java, Intent(ctx, RetroActivity::class.java).putExtra(RetroActivity.GAME, g.key)).setup().get()
        surface()
        assertEquals(shown.discs, File(ShadowHost.paths[1]).readLines())
        a.ready(); idle()
        ShadowHost.discs = "0|2"
        val disc = sections().row("disc") as com.allulator.core.Setting.Choice
        assertEquals(listOf("Disc 1", "Disc 2"), disc.options.map { it.label })
        disc.set.set("1")
        assertTrue("disc 1" in told)
    }

    @Test fun theMenuStopsTheGameAndTheButtons() {
        open(Console.PS2) { ps2Bios(File(Dirs.ps2Bios(ctx), "a.bin")) }
        menu().open()
        idle(500)
        assertTrue("$told", "pause true" in told)
        assertTrue("every button is let go of", told.any { it == "pad 0 0 0 0 0 0 0 0" })
        menu().close()
        idle(500)
        assertEquals("pause false", told.last { it.startsWith("pause") })
        a.over.values[Values.MENU_PAUSES] = "false"
        told.clear()
        menu().open(); idle(500)
        assertFalse("$told", "pause true" in told)
    }

    @Test fun whatIsChangedInTheMenuCountsAtOnce() {
        open(Console.PSP)
        (sections().row("ppsspp_texture_filtering") as com.allulator.core.Setting.Choice).run { set.set(options.last().value) }
        assertEquals("options", told.last())
        (sections().row(Values.VOLUME) as com.allulator.core.Setting.Range).set.set(40)
        assertTrue("$told", told.any { it.startsWith("sound 0.4") })
        (sections().row("fast") as com.allulator.core.Setting.Toggle).set.set(true)
        assertEquals("speed 4.0", told.last { it.startsWith("speed") })
        (sections().row(Values.CHEATS) as com.allulator.core.Setting.Text).set.set("_L 0x1 0x2\n\n_L 0x3 0x4\n")
        assertEquals("cheats _L 0x1 0x2|_L 0x3 0x4", told.last())
    }

    @Test fun momentsAreSavedAndLoaded() {
        open(Console.PS1)
        assertTrue(sections().row("state_save").run().ok)
        val kept = States(ctx, shown.id).all().single()
        assertTrue(sections().row("state_load").run().ok)
        assertEquals("load ${kept.name}", told.last { it.startsWith("load") })
        ShadowHost.wrong = "This game can't be saved at this moment."
        assertEquals(ShadowHost.wrong, sections().row("state_save").run().message)
        val pages = sections().row("state_all").open()
        assertTrue(rows(pages).single().open().row("delete ${kept.name}").run().ok)
        assertFalse(kept.exists())
    }

    @Test fun leavingKeepsThePlaceAndTheNextStartGoesOn() {
        open(Console.PS1)
        a.leave()
        settle()
        assertEquals(listOf("save left.state", "quit"), told.filter { it.startsWith("save") || it == "quit" })
        assertTrue(States(ctx, shown.id).place.isFile)
        assertTrue(Dirs.left(ctx).isFile)
        told.clear()
        open(Console.PS1, place = true)
        settle()
        assertTrue("$told", "load left.state" in ShadowHost.told)
    }

    @Test fun withoutTheKeptPlaceTheOldOneGoes() {
        open(Console.PS1) { States(ctx, it.id).place.with("old"); Values(ctx, Console.PS1, it.id)[Values.KEEP_PLACE] = "false" }
        a.leave()
        settle()
        assertEquals(listOf("quit"), told.filter { it.startsWith("save") || it == "quit" })
        assertFalse(States(ctx, shown.id).place.exists())
    }

    // ---- controllers ----

    private fun key(code: Int, action: Int) = a.dispatchKeyEvent(KeyEvent(0, 0, action, code, 0, 0, 5, 0, 0, InputDevice.SOURCE_GAMEPAD))

    @Test fun aControllersButtonsAreTheConsoles() {
        open(Console.PS1)
        for ((code, bit) in listOf(KeyEvent.KEYCODE_BUTTON_A to Bit.CROSS, KeyEvent.KEYCODE_BUTTON_B to Bit.CIRCLE, KeyEvent.KEYCODE_BUTTON_X to Bit.SQUARE, KeyEvent.KEYCODE_BUTTON_Y to Bit.TRIANGLE,
            KeyEvent.KEYCODE_BUTTON_START to Bit.START, KeyEvent.KEYCODE_DPAD_LEFT to Bit.LEFT, KeyEvent.KEYCODE_BUTTON_R1 to Bit.R1)) {
            assertTrue(key(code, KeyEvent.ACTION_DOWN))
            assertEquals("pad 0 ${(1 shl bit).toString(16)} 0 0 0 0 0 0", told.last())
            key(code, KeyEvent.ACTION_UP)
            assertEquals("pad 0 0 0 0 0 0 0 0", told.last())
        }
        key(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.ACTION_DOWN)
        assertEquals("a trigger that is only a button is pressed all the way", "pad 0 ${(1 shl Bit.L2).toString(16)} 0 0 0 0 32767 0", told.last())
    }

    @Test fun theGameCubesLettersAreTheSameLetters() {
        open(Console.GAMECUBE)
        for ((code, bit) in listOf(KeyEvent.KEYCODE_BUTTON_A to Bit.CIRCLE, KeyEvent.KEYCODE_BUTTON_B to Bit.CROSS, KeyEvent.KEYCODE_BUTTON_X to Bit.TRIANGLE, KeyEvent.KEYCODE_BUTTON_Y to Bit.SQUARE)) {
            key(code, KeyEvent.ACTION_DOWN)
            assertEquals("pad 0 ${(1 shl bit).toString(16)} 0 0 0 0 0 0", told.last())
            key(code, KeyEvent.ACTION_UP)
        }
    }

    // ---- the console's own touch screen ----

    @Test fun fingersOnThePictureAreFingersOnTheConsole() {
        open(Console.DS)
        a.picture(372f, 200f, 2000f, 800f); idle()
        val pad: PadView = part("pad")
        touch(pad, MotionEvent.ACTION_DOWN, 1372f to 600f)
        assertEquals("touch 0 0 0 true", told.last())
        touch(pad, MotionEvent.ACTION_MOVE, 4000f to 1000f)
        assertEquals("one that slides off ends at the edge", "touch 0 32767 32767 true", told.last())
        touch(pad, MotionEvent.ACTION_UP, 4000f to 1000f)
        assertEquals("touch 0 32767 32767 false", told.last())
        told.clear()
        touch(pad, MotionEvent.ACTION_DOWN, 1372f to 100f)
        assertEquals("beside the picture", emptyList<String>(), told.filter { it.startsWith("touch") })
        touch(pad, MotionEvent.ACTION_UP, 1372f to 100f)
        // The same without the touch buttons
        a.over.values[Values.TOUCH] = "off"; a.over.applyAll()
        val e = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 372f, 200f, 0)
        a.onTouchEvent(e)
        assertEquals("touch 0 -32767 -32767 true", told.last())
        e.action = MotionEvent.ACTION_UP
        a.onTouchEvent(e)
        assertEquals("touch 0 -32767 -32767 false", told.last())
        // The menu changes how the screens lie
        (sections().row("screens") as com.allulator.core.Setting.Action).run.run(a)
        idle(350)
        assertEquals("pad 0 ${(1 shl Bit.R3).toString(16)} 0 0 0 0 0 0", told.last { it.startsWith("pad") })
        idle(500)
        assertEquals("pad 0 0 0 0 0 0 0 0", told.last { it.startsWith("pad") })
    }

    @Test fun theCButtonsPushTheRightStick() {
        open(Console.N64)
        val pad: PadView = part("pad")
        val c = controls(pad)
        fun at(k: String) = c.getValue(k).let { it.x to it.y }
        for ((k, want) in listOf("cup" to "0 -32767", "cdown" to "0 32767", "cleft" to "-32767 0", "cright" to "32767 0")) {
            touch(pad, MotionEvent.ACTION_DOWN, at(k))
            assertEquals(k, "pad 0 0 0 0 $want 0 0", told.last())
            touch(pad, MotionEvent.ACTION_UP, at(k))
            assertEquals("pad 0 0 0 0 0 0 0 0", told.last())
        }
        touch(pad, MotionEvent.ACTION_DOWN, at("r1"))
        assertEquals("pad 0 ${(1 shl Bit.R1).toString(16)} 0 0 0 0 0 0", told.last())
        touch(pad, MotionEvent.ACTION_UP, at("r1"))
        a.over.values["mupen64plus-alt-map"] = "True"
        touch(pad, MotionEvent.ACTION_DOWN, at("r1"))
        assertEquals("R stays R", "pad 0 ${(1 shl Bit.R2).toString(16)} 0 0 0 0 0 32767", told.last())
        touch(pad, MotionEvent.ACTION_UP, at("r1"))
    }

    @Test fun aPackedGameIsUnpackedBeforeItStarts() {
        val g = add(Console.GBA, file("Night Ferry.zip").with(Images.zip(mapOf("Night Ferry.gba" to Images.gba()))))
        shown = game(g)
        a = Robolectric.buildActivity(RetroActivity::class.java, Intent(ctx, RetroActivity::class.java).putExtra(RetroActivity.GAME, g.key)).setup().get()
        surface()
        assertTrue("$told", told.none { it.startsWith("start") })
        settle()
        assertTrue("$told", told.any { it.startsWith("start") })
        assertEquals("${shown.id}.gba", File(ShadowHost.paths[1]).name)
        bridge(Console.GBA).remove(ctx, g, false)
        assertFalse("what was made of it goes with it", File(ShadowHost.paths[1]).exists())
    }

    @Test fun cheatsForTheStartAreInTheirFile() {
        open(Console.GAMECUBE) { Values(ctx, Console.GAMECUBE, it.id)[Values.GECKO] = "One\n04003E90 38600001" }
        assertTrue("\$One" in Dirs.gcCheats(ctx, "GNFE01").readText())
        assertEquals("enabled", ShadowHost.options["dolphin_cheats_enabled"])
        assertTrue(told.none { it.startsWith("cheats") })
        open(Console.N3DS) { Values(ctx, Console.N3DS, it.id)[Values.CHEATS] = "One\n00000000 00000001" }
        assertEquals("0004000000ABCD00.txt", Dirs.n3dsCheats(ctx, 0x0004000000ABCD00).takeIf { it.isFile }?.name)
        open(Console.DS) { Values(ctx, Console.DS, it.id)[Values.CHEATS] = "One\n02000000 00000001\n02000004 00000001" }
        a.over.applyAll()
        (sections().row(Values.CHEATS) as com.allulator.core.Setting.Text).run { set.set(value) }
        assertEquals("cheats 02000000 00000001+02000004 00000001", told.last { it.startsWith("cheats") })
    }

    // ---- touch ----

    private fun touch(pad: PadView, action: Int, vararg at: Pair<Float, Float>) {
        val p = at.indices.map { i -> MotionEvent.PointerProperties().apply { id = i } }.toTypedArray()
        val c = at.map { (x, y) -> MotionEvent.PointerCoords().apply { this.x = x; this.y = y } }.toTypedArray()
        val e = MotionEvent.obtain(0, 0, action, at.size, p, c, 0, 0, 1f, 1f, 1, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        pad.onTouchEvent(e)
        e.recycle()
    }

    private fun controls(pad: PadView): Map<String, PadView.Control> = ReflectionHelpers.getField<List<PadView.Control>>(pad, "controls").associateBy { it.key }

    @Test fun touchButtonsPressTheConsoles() {
        open(Console.PS2) { ps2Bios(File(Dirs.ps2Bios(ctx), "a.bin")) }
        val pad: PadView = part("pad")
        assertEquals(View.VISIBLE, pad.visibility)
        val c = controls(pad)
        fun at(k: String, dx: Float = 0f, dy: Float = 0f) = c.getValue(k).let { it.x + dx * it.size to it.y + dy * it.size }
        touch(pad, MotionEvent.ACTION_DOWN, at("cross"))
        assertEquals("pad 0 1 0 0 0 0 0 0", told.last())
        // a thumb between two buttons presses both
        val between = c.getValue("cross").let { x -> c.getValue("circle").let { o -> (x.x + o.x) / 2 to (x.y + o.y) / 2 } }
        touch(pad, MotionEvent.ACTION_MOVE, between)
        assertEquals("pad 0 101 0 0 0 0 0 0", told.last())
        touch(pad, MotionEvent.ACTION_UP, between)
        assertEquals("pad 0 0 0 0 0 0 0 0", told.last())
        touch(pad, MotionEvent.ACTION_DOWN, at("left", 0.5f, -2f))
        touch(pad, MotionEvent.ACTION_UP, at("left"))
        touch(pad, MotionEvent.ACTION_DOWN, at("right"))
        touch(pad, MotionEvent.ACTION_MOVE, at("right", 3f, 0f))
        assertEquals("pad 0 0 0 0 32767 0 0 0", told.last())
        touch(pad, MotionEvent.ACTION_UP, at("right"))
        for ((x, y, bits) in listOf(Triple(1f, 0f, 1 shl Bit.RIGHT), Triple(-1f, 0f, 1 shl Bit.LEFT), Triple(0f, 1f, 1 shl Bit.DOWN), Triple(0f, -1f, 1 shl Bit.UP),
            Triple(0.6f, -0.6f, (1 shl Bit.UP) or (1 shl Bit.RIGHT)), Triple(-0.6f, 0.6f, (1 shl Bit.DOWN) or (1 shl Bit.LEFT)))) {
            touch(pad, MotionEvent.ACTION_DOWN, at("dpad", x, y))
            assertEquals("$x $y", "pad 0 ${bits.toString(16)} 0 0 0 0 0 0", told.last())
            touch(pad, MotionEvent.ACTION_UP, at("dpad", x, y))
        }
        touch(pad, MotionEvent.ACTION_DOWN, at("fast"))
        assertEquals("speed 4.0", told.last { it.startsWith("speed") })
    }

    /** Each one is moved, sized and hidden by itself, and is there again the next time. */
    @Test fun buttonsAreMovedOneByOne() {
        open(Console.PSP)
        val pad: PadView = part("pad")
        val before = controls(pad).mapValues { it.value.x to it.value.y }
        a.over.editTouch(); idle()
        assertEquals("pause true", told.last { it.startsWith("pause") })
        val (x, y) = before.getValue("cross")
        touch(pad, MotionEvent.ACTION_DOWN, x to y)
        touch(pad, MotionEvent.ACTION_MOVE, x - 300 to y - 90)
        touch(pad, MotionEvent.ACTION_UP, x - 300 to y - 90)
        val tools: List<android.graphics.RectF> = ReflectionHelpers.getField(pad, "tools")
        shot("edit-psp")
        fun tool(i: Int) { val p = tools[i].centerX() to tools[i].centerY(); touch(pad, MotionEvent.ACTION_DOWN, p); touch(pad, MotionEvent.ACTION_UP, p) }
        tool(1)
        touch(pad, MotionEvent.ACTION_DOWN, before.getValue("select")); touch(pad, MotionEvent.ACTION_UP, before.getValue("select"))
        tool(2)
        tool(4)
        assertFalse(pad.editing)
        assertEquals("pause false", told.last { it.startsWith("pause") })
        val again = PadView(a, Console.PSP, a.over).apply { layout(0, 0, W, H) }
        val now = controls(again)
        assertEquals(x - 300, now.getValue("cross").x, 2f)
        assertEquals(y - 90, now.getValue("cross").y, 2f)
        assertEquals(1.1f, now.getValue("cross").scale, 0.01f)
        assertTrue(now.getValue("select").hidden)
        for (k in before.keys - setOf("cross", "select")) assertEquals(k, before.getValue(k).first, now.getValue(k).x, 0.5f)
        // Another console has its own
        assertFalse(controls(PadView(a, Console.PS1, a.over).apply { layout(0, 0, W, H) }).getValue("select").hidden)
    }

    @Test fun nothingCoversAnotherButton() {
        open(Console.PS1)
        for (c in Console.entries) for ((w, h) in listOf(2772 to 1272, 1920 to 1080, 2560 to 1600, 2208 to 1768, 1600 to 720, 1280 to 960)) {
            val pad = PadView(a, c, a.over).apply { layout(0, 0, w, h) }
            val all = controls(pad).values.toList()
            for (i in all.indices) for (j in i + 1 until all.size) {
                val (p, q) = all[i] to all[j]
                // the shoulder buttons are wide and low
                val apart = if (p.kind == PadView.Kind.SHOULDER && q.kind == p.kind) maxOf(abs(p.y - q.y) / 0.68f, abs(p.x - q.x) / 1.15f) else hypot(p.x - q.x, p.y - q.y) / 0.84f
                assertTrue("$c $w×$h: ${p.key} and ${q.key}", apart >= p.size + q.size)
            }
            for (p in all) assertTrue("$c $w×$h: ${p.key}", p.x - p.size * 0.9f > 0 && p.x + p.size * 0.9f < w && p.y - p.size * 0.6f > 0 && p.y + p.size < h + 2)
        }
    }

    /** Its own buttons would lie under the ones of the console. */
    @Test fun thePanelWaitsForTheTouchButtons() {
        SharedDefaults.prefs(ctx).edit().putInt(SharedDefaults.SIDE_BARS, SideView.STATS).commit()
        open(Console.PS1)
        val side: SideView = a.over.side
        assertEquals(SideView.PATTERN, side.getMode())
        a.over.values[Values.TOUCH] = "off"
        a.over.applyAll()
        assertEquals(SideView.STATS, side.getMode())
        assertTrue("the picture makes room for it", told.last { it.startsWith("look") }.startsWith("look 0 0.0 false"))
    }

    @Test fun picturesOfTheWindow() {
        SharedDefaults.prefs(ctx).edit().putInt(SharedDefaults.SIDE_BARS, 3).commit()
        for (c in Console.entries - Console.VITA) {
            open(c) { ps2Bios(File(Dirs.ps2Bios(ctx), "a.bin")) }
            val shape = when (c) { Console.PSP -> 480f / 272; Console.DS -> 512f / 192; Console.N3DS -> 720f / 240; Console.GBC -> 160f / 144; Console.GBA -> 240f / 160; else -> 4f / 3 }
            val wide = minOf(W.toFloat(), H * shape)
            a.picture(W - wide, (H - wide / shape) / 2, wide, wide / shape); idle()
            idle(1100); idle(1100)
            shot(c.key)
            a.over.values[Values.TOUCH] = "off"
            for (s in 1..3) { a.over.values[Values.SIDES] = "$s"; a.over.applyAll(); shot("${c.key}-side$s") }
        }
    }

    private fun shot(name: String) {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        a.window.decorView.draw(Canvas(b))
        val f = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        f.outputStream().use { Bitmap.createScaledBitmap(b, W / 2, H / 2, true).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object { const val W = 2772; const val H = 1272 }
}
