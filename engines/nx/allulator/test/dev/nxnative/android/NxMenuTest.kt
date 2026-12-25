package dev.nxnative.android

import android.content.Intent
import android.os.BatteryManager
import android.os.Looper
import android.util.SparseArray
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.allulator.core.Pads
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.core.Topic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.io.File
import java.util.concurrent.TimeUnit

/** The engine of a running game: it keeps what it is told. */
@Implements(className = "dev.nxnative.android.Native")
class ShadowNative {
    @Suppress("unused", "UNUSED_PARAMETER")
    companion object {
        val told = mutableListOf<String>()
        var cap = "0 63 58"
        var measured = 0f
        var cheat = 1
        var figure = 0

        private fun tell(what: String, vararg v: Any) { told += (listOf(what) + v).joinToString(" ") }

        @Implementation @JvmStatic fun load(titleId: String, program: Int) = Unit
        @Implementation @JvmStatic fun hasInput() = true
        @Implementation @JvmStatic fun deviceAdded(device: Int, name: String, labelled: Boolean) = 0
        @Implementation @JvmStatic fun deviceFirst(device: Int, name: String) = 0.also { tell("first", device) }
        @Implementation @JvmStatic fun key(device: Int, keyCode: Int, down: Boolean) = (keyCode != 0).also { tell("key", keyCode, down) }
        @Implementation @JvmStatic fun axes(device: Int, axes: IntArray, values: FloatArray): Boolean {
            tell("axes", axes.indices.filter { values[it] != 0f }.joinToString(",") { "${axes[it]}=${values[it]}" })
            return true
        }
        @Implementation @JvmStatic fun motionSens(factor: Float) = tell("motionSens", factor)
        @Implementation @JvmStatic fun picturePlace(x: Float, y: Float) = tell("picturePlace", x, y)
        @Implementation @JvmStatic fun fpsCapStatus() = cap
        @Implementation @JvmStatic fun fps(out: FloatArray) = (measured > 0).also { out[0] = measured }
        @Implementation @JvmStatic fun fpsCapSet(fps: Int) = tell("fpsCapSet", fps)
        @Implementation @JvmStatic fun fpsLimitSet(fps: Int) = tell("fpsLimitSet", fps)
        @Implementation @JvmStatic fun decoupleSet(on: Boolean) = tell("decoupleSet", on)
        @Implementation @JvmStatic fun hold60Set(on: Boolean) = tell("hold60Set", on)
        @Implementation @JvmStatic fun drsSet(min: Int, max: Int) = tell("drsSet", min, max)
        @Implementation @JvmStatic fun renderSet(outh: Int, pct: Int, quality: Int) = true.also { tell("renderSet", outh, pct, quality) }
        @Implementation @JvmStatic fun graphicsStateSet(scale: Int, opmode: Int, width: Int, height: Int) = true.also { tell("graphicsSet", scale, opmode, width, height) }
        @Implementation @JvmStatic fun erQuality(command: Int) = "".also { tell("erQuality", command) }
        @Implementation @JvmStatic fun frameGenConfigure(zero: Boolean, on: Boolean, multiplier: Int, targetRate: Int, flowPct: Int, quality: Boolean) = tell("frameGen", zero, on, multiplier, targetRate, flowPct, quality)
        @Implementation @JvmStatic fun frameGenStatus() = "1 working"
        @Implementation @JvmStatic fun cheatSet(key: String, on: Boolean) = cheat.also { tell("cheatSet", key, on) }
        @Implementation @JvmStatic fun audioVolume(gain: Float) = tell("audioVolume", gain)
        @Implementation @JvmStatic fun amiiboState() = figure
        @Implementation @JvmStatic fun amiiboRemove() = tell("amiiboRemove")
        @Implementation @JvmStatic fun setRumbleListener(listener: Any?) = true
        @Implementation @JvmStatic fun skipStatus() = ""
        @Implementation @JvmStatic fun lifecycle(event: Int) = tell("lifecycle", event)
    }
}

/** An event finds its controller by the id, as on a phone; the usual test event has none */
@Implements(InputEvent::class)
class ShadowFromPad

/** The menu in a running game, over the real game screen. */
@Config(shadows = [ShadowNative::class, ShadowFromPad::class], instrumentedPackages = ["dev.nxnative.android.Native"])
class NxMenuTest : NxTest() {
    private val ctl by lazy { File(NxDirs.external(ctx, null), "ctl.txt") }
    private var screen: ActivityController<GameActivity>? = null

    private fun static(name: String, v: Any?) = GameActivity::class.java.getDeclaredField(name).run { isAccessible = true; set(null, v) }
    private fun field(a: GameActivity, name: String): Any? = GameActivity::class.java.getDeclaredField(name).run { isAccessible = true; get(a) }

    @Before fun engine() {
        System.setProperty("robolectric.createActivityContexts", "true")   // the game's screen asks which display it is on
        ShadowNative.told.clear()
        ShadowNative.cap = "0 63 58"
        ShadowNative.cheat = 1
        ShadowNative.figure = 0
        ctl.parentFile!!.mkdirs()
        ctl.writeText("")
    }

    @After fun end() {
        System.clearProperty("robolectric.createActivityContexts")
        screen?.close()
        screen = null
        static("hostRunning", false)
        static("runCtl", null)
        static("runIntent", null)
        static("runButtons", 0)
    }

    /** A game that runs, with its screen. [live] false: it takes no changes through its file */
    private fun play(id: String = one, live: Boolean = true): GameActivity {
        screen?.close()
        if (!File(ownPack(id), "pack.tsv").exists()) pack(ownPack(id), dump("game $id", id), id, shaders = true)
        val i = Intent().putExtra("title_id", id).putExtra("name", "A game").putExtra("game", File(folder, "game $id").path).putExtra("pack", ownPack(id).path)
        static("hostInBackground", false)
        static("hostRunning", true)
        static("runIntent", i)
        static("runCtl", if (live) ctl.path else null)
        static("runButtons", Prefs.xboxButtons(ctx, id))
        return Robolectric.buildActivity(GameActivity::class.java, i).also { screen = it }.setup().get().also { shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS) }   // the numbers come after a moment
    }

    private val GameActivity.menu get() = field(this, "menu") as NxMenu
    private val GameActivity.touch get() = field(this, "controls") as TouchControls
    private inline fun <reified T : Setting> NxMenu.row(key: String): T = row(sections(), key)
    private fun NxMenu.keys() = rows(sections()).map { it.key }.filter { it.startsWith("nx.") }.toSet()

    // ---- the old panel ----

    /** What the panel had (SidePanel, at the version before the menu), and when. A row that is missing here or there fails */
    private fun panel(id: String): Set<String> {
        val p = Profile.of(id)
        val presets = ResPresets.presets(p).isNotEmpty()
        val simple = Prefs.simpleRes(ctx, id)
        val out = mutableSetOf(
            "nx.cap", "nx.fg", "nx.stretch", "nx.size", "nx.position", "nx.bars", "nx.overlay", "nx.hud.tag", "nx.hud", "nx.hud.opacity", "nx.hud.size", "nx.hud.move",
            "nx.touch", "nx.touch.kind", "nx.touch.look", "nx.touch.opacity", "nx.touch.size", "nx.touch.vibrate", "nx.touch.log", "nx.touch.button", "nx.touch.layout", "nx.touch.reset",
            "nx.rumble", "nx.motion", "nx.padmap", "nx.clean", "nx.pause",
        )
        if (!BuildConfig.NX_LSFG) out -= "nx.fg"
        if (p.consoleChoice()) out += "nx.console"
        if (p.renderCfg()) out += if (p.windowTable()) listOf("nx.render.out", "nx.render.gfx") else listOf("nx.render.out", "nx.render.pct", "nx.render.gfx")
        else if (p.hasResolution()) {
            if (presets) out += "nx.res"
            if (!presets || Prefs.resolutionChoice(ctx, id) == ResPresets.ADVANCED && !simple) out += "nx.window"
        }
        if (Prefs.fullSpeed(id)) out += "nx.speed"
        if (Prefs.steps(id)) out += "nx.hold60"
        if (!simple && Prefs.dlssGame(id)) out += listOf("nx.dlss", "nx.screen") else if (!simple && GameUpscaler.shown(ctx, id)) out += "nx.upscaler"
        if (Prefs.drsGame(id) && !simple) out += "nx.drs"
        if (id == "0400F5802371E000") out += "nx.er.gfx"
        out += p.options.filter { it.live || !it.settingsOnly }.map { "nx.opt." + it.env }
        out += AdvancedSettings.table(ctx).filter { it.live() && it.forGame(id) && it.options().isNotEmpty() }.map { "nx.adv." + it.name }
        if (ShaderLibs.layerCovers(id, null)) out += listOf("nx.shaders.now", "nx.hud.shaders")
        return out
    }

    /** Rows of a choice that is made now, what the panel said at its top, and what is new */
    private val more = setOf("nx.render.pct", "nx.touch.input", "nx.sharp", "nx.clarity", "nx.dlss.sharp", "nx.cap.held", "nx.er.gfx.own", "nx.padmap.clear", "nx.about", "nx.lang", "nx.xbox", "nx.volume", "nx.volume.clear", "nx.amiibo", "nx.amiibo.remove")

    @Test fun everyRowOfTheOldPanelIsThereAndNoOther() {
        TouchControls.mobile(ctx, true)
        for (p in Profile.all()) {
            val there = play(p.titleId).menu.keys()
            val old = panel(p.titleId)
            assertEquals("${p.name}: forgotten", emptySet<String>(), old - there)
            assertEquals("${p.name}: was not in the panel", emptySet<String>(), there - old - more)
        }
    }

    @Test fun aRowThatOnlyFitsAChoiceComesAndGoes() {
        val menu = play().menu
        menu.row<Setting.Choice>("nx.touch.kind").set.set("pad")
        assertFalse("nx.touch.look" in menu.keys())
        menu.row<Setting.Choice>("nx.overlay").set.set("off")
        menu.row<Setting.Choice>("nx.hud.tag").set.set("off")
        assertEquals(emptySet<String>(), menu.keys() intersect setOf("nx.hud", "nx.hud.size", "nx.hud.opacity", "nx.hud.move"))
        assertFalse("nx.player1" in menu.keys())
        connect()
        val a = play()
        a.press(KeyEvent.KEYCODE_BUTTON_A)
        assertTrue("nx.player1" in a.menu.keys())
    }

    // ---- what a change does ----

    /** Games that differ in their rows: one of each kind */
    private fun kinds() = Profile.all().distinctBy { panel(it.titleId) }.map { it.titleId }

    /** @return the value that was chosen, null when the row has no other */
    private fun change(r: Setting): Any? = when (r) {
        is Setting.Toggle -> (!r.value).also { r.set.set(it) }
        is Setting.Choice -> r.options.lastOrNull { it.value != r.value }?.also { r.set.set(it.value) }
        is Setting.Range -> (if (r.value == r.max) r.min else r.max).also { r.set.set(it) }
        else -> null
    }

    /** What changes in the window, not in the engine. The tests below look at these */
    private val window = Regex("nx\\.(overlay|hud.*|touch.*|bars|clean|pause|rumble|player1)")

    @Test fun everyRowIsKeptAndTheGameHearsOfIt() {
        val seen = HashSet<String>()
        val told = HashSet<String>()
        for (id in kinds()) {
            val menu = play(id).menu
            roundTrips(seen) { menu.sections().filter { it.title != "Controller in every game" } }
            for ((path, row) in all(menu.sections())) {
                val key = path.substringAfterLast('/')
                if (!key.startsWith("nx.") || window.matches(key) || !told.add(kind(path, row))) continue
                val r = all(menu.sections())[path] ?: continue
                ShadowNative.told.clear()
                ctl.writeText("")
                val v = change(r) ?: continue
                val said = r.note + (v as? com.allulator.core.Option)?.note.orEmpty()
                assertTrue("$id $path changes nothing and does not say so", ShadowNative.told.isNotEmpty() || ctl.length() > 0 || "next start" in said)
            }
        }
    }

    @Test fun aGameThatTakesNoChangesSaysWhenTheyCount() {
        val menu = play(live = false).menu
        for (key in listOf("nx.stretch", "nx.size", "nx.xbox", "nx.padmap", "nx.lang")) assertTrue(key, rows(menu.sections()).single { it.key == key }.note.endsWith("next start"))
        menu.row<Setting.Choice>("nx.stretch").set.set("stretch")
        assertTrue(Prefs.stretch(ctx, one))
        assertEquals(0, ctl.length())
    }

    @Test fun theTextNamesNoEngineAndIsPlain() {
        val said = kinds().flatMap { texts(play(it).menu.sections()) } + NxMenu.hint(ctx)
        assertEquals(emptyList<String>(), said.filter { names.containsMatchIn(it) }.distinct())
        assertEquals(emptyList<String>(), said.filter { "$" in it || ".." in it }.distinct())
    }

    @Test fun thePictureAndTheTouchControlsFollowAtOnce() {
        val a = play()
        val menu = a.menu
        menu.row<Setting.Choice>("nx.stretch").set.set("stretch")
        menu.row<Setting.Range>("nx.size").set.set(80)
        assertEquals("env DM_VK_STRETCH=1\nenv DM_VK_PICTURE_SIZE=80", ctl.readLines().takeLast(2).joinToString("\n"))
        menu.row<Setting.Choice>("nx.bars").set.set("1")   // a stretched picture has no bars
        assertFalse(a.runStretch())
        SharedDefaults.prefs(ctx).edit().putInt(SharedDefaults.SIDE_BARS, 2).commit()
        menu.row<Setting.Choice>("nx.bars").set.set("")
        assertFalse("it follows Allulator again", Prefs.of(ctx).contains(Prefs.gameKey("aspect_frame", one)))
        assertEquals("", menu.row<Setting.Choice>("nx.bars").value)

        menu.row<Setting.Range>("nx.touch.opacity").set.set(35)
        menu.row<Setting.Range>("nx.touch.size").set.set(120)
        menu.row<Setting.Toggle>("nx.touch.vibrate").set.set(false)
        assertEquals(listOf(35, 120, false), listOf(a.touch.opacityPercent(), a.touch.sizePercent(), a.touch.haptics()))
        menu.row<Setting.Choice>("nx.touch.kind").set.set("mobile")
        assertTrue(a.touch.mobile())
        menu.row<Setting.Range>("nx.touch.look").set.set(200)
        assertEquals(200, a.touch.lookSpeed())
        menu.row<Setting.Action>("nx.touch.reset").run.run(a)
        assertEquals(listOf(90, 100, true, 100), listOf(a.touch.opacityPercent(), a.touch.sizePercent(), a.touch.haptics(), a.touch.lookSpeed()))
        menu.row<Setting.Choice>("nx.touch.kind").set.set("auto")   // this game is not the one with its own buttons
        assertFalse(a.touch.mobile())
        menu.row<Setting.Action>("nx.touch.layout").run.run(a)
        assertTrue(a.touch.editing())
    }

    @Test fun theFrameRatesAreThoseTheGameCanHold() {
        val id = Profile.all().first { !Prefs.limited(it.titleId) }.titleId
        val menu = play(id).menu
        fun rates() = menu.row<Setting.Choice>("nx.cap").options.map { it.value }.filter { it != "" && it != "0" }
        assertTrue(rates().size > 1)
        ShadowNative.cap = "0 4 58"   // 30 only
        assertEquals(listOf("30"), rates())
        ShadowNative.cap = "0 0 58"
        assertTrue(menu.row<Setting.Info>("nx.cap").note.contains("its own frame rate"))
        assertTrue(Prefs.ownRate(ctx, id))
        ShadowNative.cap = "0 63 58"
        menu.sections()
        assertFalse(Prefs.ownRate(ctx, id))
        ShadowNative.cap = "-1 0 0"
        assertTrue(menu.row<Setting.Info>("nx.cap").note.contains("cannot be limited"))
    }

    @Test fun theLineUnderTheNameHasFramesAndHeat() {
        ctx.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_TEMPERATURE, 412))
        val menu = play().menu
        assertEquals("A game", menu.title)
        assertEquals("while the game loads there is no rate", listOf("41 °C"), menu.status())
        ShadowNative.cap = "0 63 60"
        ShadowNative.measured = 23.6f
        assertEquals("what is seen, and not what the game aims at", listOf("24 FPS", "41 °C"), menu.status())
        menu.pause(true)
        assertTrue(menu.paused)
        assertEquals(listOf("41 °C"), menu.status())
        menu.pause(false)
        assertFalse(menu.paused)
    }

    @Test fun cheatsAreSwitchesWithTheirParts() {
        val a = play()
        fun cheat(name: String, section: String = "") = Cheats.Entry(name, "$section/$name", section, false, false)
        GameActivity::class.java.getDeclaredField("cheatList").run { isAccessible = true; set(a, listOf(cheat("Much money"), cheat("Fly - on"), cheat("Fly - off"), cheat("Strong", "Fights"))) }
        fun parts() = a.menu.sections().filter { it.title.startsWith("Cheats") }
        assertEquals(listOf("Cheats", "Cheats: Fights"), parts().map { it.title })
        assertTrue(parts().all { it.topic == Topic.SYSTEM })
        assertEquals(listOf("Much money", "Fly"), parts()[0].items.map { it.title })
        (parts()[0].items[1] as Setting.Toggle).set.set(true)
        assertEquals("cheatSet /Fly - on true", ShadowNative.told.last())
        assertTrue((parts()[0].items[1] as Setting.Toggle).value)
        ShadowNative.cheat = 0
        assertThrows(IllegalArgumentException::class.java) { (parts()[1].items[0] as Setting.Toggle).set.set(true) }
        assertFalse((parts()[1].items[0] as Setting.Toggle).value)
    }

    @Test fun theVolumeIsHeardAtOnceAndIsThisGamesOwn() {
        val a = play()
        a.menu.row<Setting.Range>("nx.volume").set.set(40)
        assertEquals("audioVolume 0.4", ShadowNative.told.last())
        assertEquals(listOf(40, 100), listOf(Prefs.volume(ctx, one), Prefs.volume(ctx)))
        a.menu.row<Setting.Action>("nx.volume.clear").run.run(a)
        assertEquals("audioVolume 1.0", ShadowNative.told.last())
        assertFalse(Prefs.ownVolume(ctx, one))
    }

    @Test fun anAmiiboIsOfferedWhileTheGameAsksForOne() {
        val a = play()
        assertFalse("nx.amiibo" in a.menu.keys())
        ShadowNative.figure = 1
        assertTrue("nx.amiibo" in a.menu.keys() && "nx.amiibo.remove" !in a.menu.keys())
        a.menu.row<Setting.Action>("nx.amiibo").run.run(a)
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, shadowOf(a).nextStartedActivityForResult.intent.action)
        ShadowNative.figure = 2
        a.menu.row<Setting.Action>("nx.amiibo.remove").run.run(a)
        assertEquals("amiiboRemove", ShadowNative.told.last())
    }

    @Test fun theNumbersInTheMenuAreThisGamesOwn() {
        val menu = play().menu
        menu.row<Setting.Choice>("nx.overlay").set.set("on")
        menu.row<Setting.Choice>("nx.hud").set.set("0")
        assertEquals(listOf(0, 2), listOf(Overlay.style(ctx, one), Overlay.style(ctx, null)))
    }

    // ---- opening it, and a controller ----

    private fun GameActivity.press(code: Int, action: Int? = null) {
        for (what in action?.let(::listOf) ?: listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) dispatchKeyEvent(KeyEvent(1, 1, what, code, 0, 0, PAD, 300, 0, InputDevice.SOURCE_GAMEPAD))
    }

    private fun GameActivity.push(x: Float = 0f, y: Float = 0f, rz: Float = 0f) {
        val at = MotionEvent.PointerCoords()
        for ((axis, v) in listOf(MotionEvent.AXIS_X to x, MotionEvent.AXIS_Y to y, MotionEvent.AXIS_RZ to rz)) at.setAxisValue(axis, v)
        dispatchGenericMotionEvent(MotionEvent.obtain(1, 1, MotionEvent.ACTION_MOVE, 1, arrayOf(MotionEvent.PointerProperties()), arrayOf(at), 0, 0, 1f, 1f, PAD, 0, InputDevice.SOURCE_JOYSTICK, 0))
    }

    /** A controller, there before the game's screen is made */
    private fun connect() {
        val b = Class.forName("android.view.InputDevice\$Builder").getDeclaredConstructor().newInstance()
        fun with(name: String, type: Class<*>, v: Any) { ReflectionHelpers.callInstanceMethod<Any>(b, name, ClassParameter.from(type, v)) }
        with("setId", Int::class.java, PAD)
        with("setName", String::class.java, "Test pad")
        with("setDescriptor", String::class.java, "test-pad")
        with("setSources", Int::class.java, InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)
        val pad = ReflectionHelpers.callInstanceMethod<InputDevice>(b, "build")
        for (axis in listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)) ReflectionHelpers.callInstanceMethod<Any>(pad, "addMotionRange",
            ClassParameter.from(Int::class.java, axis), ClassParameter.from(Int::class.java, InputDevice.SOURCE_JOYSTICK), ClassParameter.from(Float::class.java, -1f),
            ClassParameter.from(Float::class.java, 1f), ClassParameter.from(Float::class.java, 0f), ClassParameter.from(Float::class.java, 0f), ClassParameter.from(Float::class.java, 0f))
        val manager = Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
        ReflectionHelpers.callInstanceMethod<Any>(Shadow.extract<Any>(manager), "setInputDevices", ClassParameter.from(SparseArray::class.java, SparseArray<InputDevice>().apply { put(PAD, pad) }))
    }

    private fun keys() = ShadowNative.told.filter { it.startsWith("key") }

    @Test fun backTheLogoButtonAndTheEdgeOpenIt() {
        connect()
        val a = play()
        a.press(KeyEvent.KEYCODE_BACK)
        assertTrue(a.menu.isOpen)
        a.press(KeyEvent.KEYCODE_BACK)
        assertFalse(a.menu.isOpen)
        a.press(KeyEvent.KEYCODE_BUTTON_MODE)
        assertTrue(a.menu.isOpen)
        a.press(KeyEvent.KEYCODE_BUTTON_MODE)
        assertFalse(a.menu.isOpen)
        (field(a, "handle") as View).performClick()
        assertTrue(a.menu.isOpen)
        assertEquals("the logo button is not the game's", emptyList<String>(), keys())
    }

    @Test fun whatIsHeldIsLetGoOfWhenTheMenuOpensAndTheGameGetsNothingMore() {
        connect()
        val a = play()
        a.press(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN)
        a.push(x = 1f)
        a.menu.open()
        assertEquals(listOf("key 99 true", "key 99 false"), keys())
        assertEquals("axes ", ShadowNative.told.last { it.startsWith("axes") })
        ShadowNative.told.clear()
        a.press(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP)
        a.press(KeyEvent.KEYCODE_BUTTON_Y)
        a.push(y = 1f)
        assertEquals(emptyList<String>(), ShadowNative.told.filter { it.startsWith("key") || it.startsWith("axes") })
    }

    @Test fun agreeAndBackAreTheGamesAAndB() {
        val menu = play().menu
        assertEquals("the right one is A", KeyEvent.KEYCODE_BUTTON_B to KeyEvent.KEYCODE_BUTTON_A, menu.confirmKey to menu.backKey)
        menu.row<Setting.Choice>("nx.xbox").set.set("${PadButtons.LETTERS}")
        assertEquals(KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_BUTTON_B, menu.confirmKey to menu.backKey)
        button(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_Y)
        button(KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(KeyEvent.KEYCODE_BUTTON_Y to KeyEvent.KEYCODE_BUTTON_B, menu.confirmKey to menu.backKey)
        button(KeyEvent.KEYCODE_BUTTON_Y, Pads.NOTHING)
        button(KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B)
        assertEquals("no button is A now", KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_BUTTON_B, menu.confirmKey to menu.backKey)
    }

    private fun shared(key: String, v: String) = (Pads.settings(ctx).first { it.key == key } as Setting.Choice).set.set(v)
    private fun button(from: Int, to: Int) = (Pads.buttons(ctx).items.first { it.key == "pad_$from" } as Setting.Choice).set.set("$to")

    @Test fun aChangedButtonReachesTheGameAsTheNewOne() {
        connect()
        val a = play()
        button(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_L2)
        button(KeyEvent.KEYCODE_BUTTON_B, Pads.NOTHING)
        a.press(KeyEvent.KEYCODE_BUTTON_X)
        assertEquals(listOf("key 104 true", "key 104 false"), keys())
        ShadowNative.told.clear()
        a.press(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN)
        a.menu.open()
        assertEquals("let go of as the new one", "key 104 false", keys().last())
        a.menu.close()
        ShadowNative.told.clear()
        for (what in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            assertTrue("a button that does nothing is taken", a.dispatchKeyEvent(KeyEvent(1, 1, what, KeyEvent.KEYCODE_BUTTON_B, 0, 0, PAD, 300, 0, InputDevice.SOURCE_GAMEPAD)))
        assertEquals("the game hears nothing of it", emptyList<String>(), keys())
        assertFalse(a.menu.isOpen)
        a.press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals("another one is as it was", listOf("key 96 true", "key 96 false"), keys().takeLast(2))
    }

    @Test fun theSticksAreAsTheyAreSetForEveryGame() {
        connect()
        val a = play()
        SharedDefaults.prefs(ctx).edit().putBoolean(Pads.EXCHANGE, true).commit()
        a.push(x = 0.75f, rz = 0.5f)
        assertEquals("axes ${MotionEvent.AXIS_Y}=0.5,${MotionEvent.AXIS_Z}=0.75", ShadowNative.told.last { it.startsWith("axes") })
    }

    @Test fun theDeadZoneIsThereAtTheStartAndChangesWhenTheMenuCloses() {
        val a = play()
        fun start() = mutableListOf<String>().also { env -> GameActivity::class.java.getDeclaredMethod("settingsEnv", String::class.java, File::class.java, List::class.java, List::class.java).run { isAccessible = true; invoke(a, one, ownPack(one), env, emptyList<String>()) } }
        assertTrue("the engine's own", start().none { it.startsWith("DM_PAD_DEADZONE") })
        shared(Pads.DEAD_ZONE, "25")
        assertTrue(start().toString(), "DM_PAD_DEADZONE=0.25" in start())
        ctl.writeText("")
        a.menu.open()
        a.menu.close()
        assertEquals("the game has it already", 0, ctl.length())
        a.menu.open()
        shared(Pads.DEAD_ZONE, "10")
        a.menu.close()
        assertEquals("env DM_PAD_DEADZONE=0.1\n", ctl.readText())
        ctl.writeText("")
        a.menu.row<Setting.Choice>(Pads.DEAD_ZONE).set.set("${Pads.STANDARD}")
        assertEquals("the engine's own again", "env DM_PAD_DEADZONE=\n", ctl.readText())
    }

    private fun strength(r: Rumble) = ReflectionHelpers.getField<Float>(r, "strength")
    private fun silent(r: Rumble): Boolean = ReflectionHelpers.getField(r, "muted")

    @Test fun vibrationIsAsStrongAsForEveryGameAndNoneIsSilent() {
        val a = play()
        fun now() = field(a, "rumble") as Rumble?
        val row = { a.menu.row<Setting.Choice>("nx.rumble") }
        shared(Pads.RUMBLE, "0")
        a.menu.shared()
        assertNull("nothing vibrates", now()?.takeIf { !silent(it) })
        assertFalse(Prefs.rumble(ctx, one))
        a.menu.row<Setting.Choice>(Pads.RUMBLE).set.set("40")
        assertFalse(silent(now()!!))
        assertEquals(0.4f, strength(now()!!), 0f)
        row().set.set("off")
        assertTrue(silent(now()!!))
        row().set.set("")
        assertFalse(silent(now()!!))
        a.menu.row<Setting.Choice>(Pads.RUMBLE).set.set("0")
        assertTrue(silent(now()!!))
        row().set.set("on")
        assertFalse("the game's own switch is above it", silent(now()!!))
        assertEquals(1f, strength(now()!!), 0f)
    }

    @Test fun vibrationThatWasOffForSwitch2GamesStaysOff() {
        val old = Prefs.of(ctx)
        old.edit().putBoolean("rumble", false).commit()
        NxBridge.started(ctx)
        assertEquals(0, Pads.rumble(ctx))
        shared(Pads.RUMBLE, "70")
        NxBridge.started(ctx)
        assertEquals("only once", 70, Pads.rumble(ctx))
        old.edit().putBoolean("rumble", false).commit()
        NxBridge.started(ctx)
        assertEquals("what is chosen for every game stays", 70, Pads.rumble(ctx))
        assertNull(rows(NxBridge.settings(ctx)).firstOrNull { it.key.startsWith("nx.rumble") || it.key.startsWith("nx.panelpad") })
    }

    /** The choice made in a running game: kept for the game, and sent to the engine at once */
    @Test fun controllerButtonsChangeInARunningGame() {
        val a = play()
        val row = { a.menu.row<Setting.Choice>("nx.xbox") }
        row().set.set("${PadButtons.LETTERS}")
        assertEquals("env DM_PAD_LABELLED=1\nenv DM_PAD_MAP=\n", ctl.readText())
        assertEquals(PadButtons.LETTERS, Prefs.xboxButtons(ctx, one))
        assertFalse(Prefs.ownXboxButtons(ctx, two))
        assertFalse(row().note, "next start" in row().note)
        row().set.set("${PadButtons.PLACES_REDRAWN}")
        assertTrue(row().note, PadButtons.PICTURES_LATER.trimEnd('.') in row().note)
        Prefs.padMap(ctx, one, "BUTTON_A=X")
        assertTrue(row().note, PadButtons.MAPPED.trimEnd('.') in row().note)
        ctl.writeText("")
        a.menu.row<Setting.Action>("nx.padmap.clear").run.run(a)
        assertEquals("env DM_PAD_LABELLED=0\nenv DM_PAD_MAP=\n", ctl.readText())
    }

    @Test fun theNumbersMoveWithAController() {
        connect()
        val a = play()
        val menu = a.menu
        menu.open()
        menu.row<Setting.Action>("nx.hud.move").run.run(a)
        assertTrue("the editor", menu.isOpen)
        ShadowNative.told.clear()
        fun at() = Prefs.of(ctx).run { getFloat("hud_stats_x", -1f) to getFloat("hud_stats_y", -1f) }
        val was = at()
        a.press(KeyEvent.KEYCODE_DPAD_DOWN)
        a.push(x = 1f)
        a.push()
        a.press(KeyEvent.KEYCODE_BUTTON_B)   // A in this game
        assertFalse(menu.isOpen)
        assertTrue("$was", at() != was)
        assertEquals(emptyList<String>(), ShadowNative.told.filter { it.startsWith("key") || it.startsWith("axes") })
        val kept = at()
        menu.row<Setting.Action>("nx.hud.move").run.run(a)
        a.press(KeyEvent.KEYCODE_DPAD_UP)
        a.press(KeyEvent.KEYCODE_BACK)
        assertFalse("back leaves it as it was", menu.isOpen)
        assertEquals(kept, at())
    }

    private companion object { const val PAD = 7 }
}
