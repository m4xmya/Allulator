package com.K1rAQu.Machlator

import android.app.Activity
import android.os.Looper
import android.view.KeyEvent
import com.allulator.core.GameRef
import com.allulator.core.Pads
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.ui.GameMenu
import java.io.File
import java.util.concurrent.FutureTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers

/** The running game, as the menu talks to it: writes down what it is told. */
@Implements(MachlatorJni::class)
class ShadowGame {
    companion object {
        val told = ArrayList<String>()
        var takes = true
        var loaded = true
        var controllers = false
        var upscaler = IntArray(9)
        private fun tell(what: String) { told += what }

        /** The object, without its library. */
        @JvmStatic @Implementation fun __staticInitializer__() = ReflectionHelpers.setStaticField(MachlatorJni::class.java, "INSTANCE", ReflectionHelpers.callConstructor(MachlatorJni::class.java))
        @JvmStatic @Implementation fun nativeProfileForBundle(id: String): String = ""
        @JvmStatic @Implementation fun nativeSetScreenFill(fill: Int) = tell("fill $fill")
        @JvmStatic @Implementation fun nativeSetMtlfxUpscaler(v: Int) = tell("upscaler $v")
        @JvmStatic @Implementation fun nativeSetFsr3Options(sharpness: Int, filter: Boolean, half: Boolean, nine: Boolean) = tell("fsr $sharpness $filter $half $nine")
        @JvmStatic @Implementation fun nativeSetFrameGenEngine(v: Int) = tell("frames by $v")
        @JvmStatic @Implementation fun nativeSetFrameGen(n: Int, flow: Int, fast: Boolean) = tell("frames $n $flow $fast")
        @JvmStatic @Implementation fun nativeSetFsrUiFix(hudless: Boolean, mask: Boolean) = tell("texts $hudless $mask")
        @JvmStatic @Implementation fun nativeSetGameFg(v: Int) = tell("own frames $v")
        @JvmStatic @Implementation fun nativeSetHdrOutput(on: Boolean) = tell("hdr $on")
        @JvmStatic @Implementation fun nativeSetFpsLimit(v: Int) = tell("limit $v")
        @JvmStatic @Implementation fun nativeSetLowLatency(on: Boolean) = tell("latency $on")
        @JvmStatic @Implementation fun nativeSetPresentUnlocked(on: Boolean) = tell("unlocked $on")
        @JvmStatic @Implementation fun nativeSetGpuTurbo(v: Int): Boolean { tell("boost $v"); return takes }
        @JvmStatic @Implementation fun nativeSetThermalGuard(on: Boolean) = tell("guard $on")
        @JvmStatic @Implementation fun nativeSetAdpf(v: Int) = tell("adpf $v")
        @JvmStatic @Implementation fun nativeSetCpuAffinity(mask: Long): Int { tell("cores $mask"); return 0 }
        @JvmStatic @Implementation fun nativeSetPipelinesNoWait(on: Boolean) = tell("no wait $on")
        @JvmStatic @Implementation fun nativeSetGameGamepad(on: Boolean): Boolean { tell("own pad $on"); return takes }
        @JvmStatic @Implementation fun nativeGameVarsReady(): Boolean = loaded
        @JvmStatic @Implementation fun nativeGameVarSet(group: String, name: String, type: Int, mode: Int, value: Float): Boolean { tell("var $group/$name"); return true }
        @JvmStatic @Implementation fun nativeGameVarReset(group: String, name: String): Boolean { tell("var $group/$name back"); return true }
        @JvmStatic @Implementation fun nativeGameReadsControllers(): Boolean = controllers
        @JvmStatic @Implementation fun nativeGetMtlfxState(out: IntArray) { upscaler.copyInto(out, endIndex = minOf(9, out.size)) }
        @JvmStatic @Implementation fun nativeGetFsr4Lite(out: IntArray): String = ""
        @JvmStatic @Implementation fun nativeGetPictureState(out: IntArray) { intArrayOf(0, 1280, 720, 2560, 1440, 0, 0).copyInto(out) }
        @JvmStatic @Implementation fun nativeGetFrameGenStatus(): String = ""
        @JvmStatic @Implementation fun nativeGetFsrFgHint(): Int = 0
        @JvmStatic @Implementation fun nativeSetFrameGenRepair(on: Boolean) = tell("repair $on")
        @JvmStatic @Implementation fun nativeGetGameFgStatus(): String = ""
        @JvmStatic @Implementation fun nativeGetRecentLog(n: Int): String = "one\ntwo"
    }
}

@Config(shadows = [ShadowGame::class], instrumentedPackages = ["com.K1rAQu.Machlator.MachlatorJni"])
class MacMenuTest : MacTest() {
    private class Window : MacMenu.Window {
        val told = ArrayList<String>()
        val said = ArrayList<String>()
        lateinit var all: ControlProfiles
        override var paused = false
        override fun shown(open: Boolean) { told += "shown $open" }
        override fun leave() { told += "leave" }
        override fun status() = listOf("58 FPS")
        override val layouts get() = all
        override fun editLayout() { told += "edit" }
        override fun aspect(mode: Int) { told += "aspect $mode" }
        override fun sideBars(mode: Int) { told += "sides $mode" }
        override fun upscaler() { told += "upscaler" }
        override fun controls() { told += "controls" }
        override fun numbers() { told += "numbers" }
        override fun focus() { told += "focus" }
        override var recording = false
        override fun record(on: Boolean) { recording = on }
        override fun askForMicrophone() { told += "microphone" }
        override fun probe() { told += "probe" }
        override fun say(text: String) { said += text }
    }

    private lateinit var moon: GameRef
    private lateinit var activity: Activity
    private lateinit var live: LiveSettings
    private lateinit var window: Window
    private lateinit var menu: MacMenu
    private val shared by lazy { all(listOf(SettingsSection(Topic.CONTROLS, "", Pads.settings(ctx)))).map { it.key }.toSet() }

    @Before fun game() {
        ShadowGame.told.clear()
        ShadowGame.takes = true
        ShadowGame.loaded = true
        ShadowGame.controllers = false
        ShadowGame.upscaler = IntArray(9)
        moon = MacBridge.add(ctx, MacBridge.find(ctx, app(File(tmp.root, "Moon"), "Moon")).single(), Progress.None).game!!
        activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        start(facts())
    }

    /** The game runs, started with [facts] and nothing chosen but what [change] does. */
    private fun start(facts: OverlayFacts, change: (LiveSettings) -> Unit = {}) {
        GameLibrary.select(ctx, moon.key)
        live = LiveSettings().also(change).also { it.save(ctx) }
        window = Window().apply { all = ControlStore.load(ctx) }
        menu = MacMenu(activity, live, facts, window)
    }

    private fun facts(profile: String = "", npu: Boolean = false, nfru: Boolean = false, metalFx: Boolean = false, ownFrames: Boolean = false, lossless: Boolean = true, warmup: Boolean = false, debug: Boolean = false,
        width: Int = 160, height: Int = 90) = OverlayFacts(profileId = profile, frameGenLaunched = lossless, warmupRun = warmup, renderWidth = width, renderHeight = height,
        debugMode = debug, mfxUpscaler = metalFx, mfxFrameGen = ownFrames, gameName = "Moon", logPath = "/log/moon.txt", npu = npu, nfruReady = nfru)

    private fun all(sections: List<SettingsSection>): List<Setting> =
        sections.flatMap { s -> s.items.flatMap { listOf(it) + if (it is Setting.Page) all(it.sections.read(activity)) else emptyList() } }
    private fun rows() = all(menu.sections())
    private fun row(key: String) = rows().firstOrNull { it.key == key }
    private fun choose(key: String, value: String) = (row(key) as Setting.Choice).set.set(value)
    private fun switch(key: String, on: Boolean) = (row(key) as Setting.Toggle).set.set(on)
    private fun saved() = MacBridge.withGame(ctx, moon.key) { LiveSettings.load(ctx) }!!

    /** On a thread of its own, as the menu runs a task. */
    private fun run(key: String, text: String = ""): TaskResult {
        val t = row(key) as Setting.Task
        val work = FutureTask { t.run.run(activity, TaskInput(text, null), Progress.None) }
        Thread(work).start()
        while (!work.isDone) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2) }
        return work.get()
    }

    /** Runs that differ in what can be chosen. */
    private val runs: List<Pair<OverlayFacts, (LiveSettings) -> Unit>> = listOf(
        facts() to { },
        facts(debug = true) to {
            it.spatialUpscaler = LiveSettings.SPATIAL_FSR1; it.frameGen = 2; it.hudOn = true; it.hud.items = HudItem.DETAILED; it.pointerMouse = true; it.gyroMode = 1
            it.padMode = PadMode.MOUSE; it.padMap.set(0, null); it.cpuMask = 1L
        },
        facts(metalFx = true, ownFrames = true, debug = true) to {
            it.fgEngine = LiveSettings.FG_ENGINE_FSR; it.frameGen = 2; it.mtlfxUpscaler = MtlfxUpscaler.FSR3; it.aspectMode = LiveSettings.ASPECT_SCREEN
        },
        facts(GameProfiles.CP2077, metalFx = true) to { },
        facts(GameProfiles.PALWORLD) to { },
        facts(GameProfiles.POE, lossless = false) to { },
        facts(GameProfiles.POE2) to { },
        facts(warmup = true) to { },
    )

    /** What the old menu had in each of its items ([OverlayModel.ITEMS]): the first row is there whenever the item was, the others in one of the [runs]. */
    private val needs = mapOf(
        "hud_mode" to "hud_mode",
        "hud_place" to "hud_mode hud_look hud_line hud_place hud_move hud_scale hud_opacity hud_background hud_batteries",
        "record" to "record record_size record_quality record_hevc record_hud record_mic",
        "panel" to "overlay_pause",
        "upscaler" to "mtlfx_upscaler|spatial spatial_sharpness fsr_quality fsr_sharpness fsr_device_filter fsr_half_flow",
        "frame_gen" to "frame_gen fg_engine fg_flow fg_performance fsr_hudless fsr_hud_mask",
        "game_fg" to "game_fg_engine",
        "fps_limit" to "fps_limit",
        "screen_rate" to "screen_rate",
        "widescreen" to "aspect_mode stretch",
        "side_bars" to "side_bars",
        "hdr" to "hdr_output",
        "gpu_turbo" to "gpu_turbo",
        "adpf" to "adpf",
        "latency" to "low_latency unlock_refresh",
        "thermal" to "thermal_guard",
        "cpu_cores" to "core0 cores_all",
        "layout" to "layout layout_edit layout_rename layout_copy layout_reset layout_delete layout_to_text layout_from_text layout_new",
        "controls_show" to "pad_enabled pad_autohide pad_opacity pad_scale",
        "pad_mode" to "pad_mode pad_scheme pad_mouse_speed pad_keys pad_keys_reset",
        "look" to "look_sens pointer_mouse pointer_speed",
        "haptics" to "pad_haptics",
        "gyro" to "gyro_mode gyro_sens gyro_invert_x gyro_invert_y",
        "own_gamepad" to "own_gamepad",
        "gfx_groups" to "gfx_preset gfx_groups",
        "population" to "gfx_population",
        "hud_pipelines" to "hud_pipelines",
        "wait_for_shaders" to "wait_for_shaders",
        "frame_probe" to "frame_probe",
        "log_tail" to "log_tail log_again log_file",
        "run_info" to "run_info run_again",
    )

    @Test fun everythingTheOldMenuHadIsThere() {
        window.all.select(window.all.add("Mine", ControlProfile.Type.KBM, ControlTemplates.EMPTY).id)   // one that can be deleted
        ControlStore.save(ctx, window.all)
        val seen = HashSet<String>()
        for ((f, change) in runs) {
            start(f, change)
            val here = rows().map { it.key }.toSet()
            seen += here
            for (item in OverlayModel.ITEMS) {
                val first = needs.getValue(item.id).substringBefore(' ').split('|')
                assertEquals("${item.id} in '${f.profileId}', warm-up ${f.warmupRun}", item.shown(f), first.any { it in here })
            }
            assertTrue(here.containsAll(GameGraphics.groupsFor(f.profileId).map { "gfx_${it.id}" }))
        }
        for (item in OverlayModel.ITEMS) for (key in needs.getValue(item.id).split(' ', '|')) assertTrue("${item.id}: $key", key in seen)
        assertTrue(PadButtons.ALL.all { "pad_key${it.first}" in seen })
        assertTrue((0 until LiveSettings.CPU_COUNT).all { "core$it" in seen })
        assertTrue((HudItem.values().toList() - HudItem.NET - HudItem.FSR4).all { "hud_item_${it.key}" in seen })
        assertTrue(seen.containsAll(shared))
    }

    @Test fun everyRowChangesTheRunningGame() {
        val done = HashSet<String>()
        for ((f, change) in runs) {
            start(f, change)
            for (r in rows().filter { it.key !in shared }) {
                val key = r.key
                fun now() = when (val n = row(key)) { is Setting.Toggle -> "${n.value}"; is Setting.Choice -> n.value; is Setting.Range -> "${n.value}"; else -> null }
                fun set(v: String) {
                    ShadowGame.told.clear()
                    window.told.clear()
                    when (r) { is Setting.Toggle -> r.set.set(v == "true"); is Setting.Choice -> r.set.set(v); is Setting.Range -> r.set.set(v.toInt()); else -> Unit }
                    // These are read when they are needed, or at the next start; "Your own" keeps what is chosen.
                    if (key != LiveSettings.K_SCREEN_RATE && key != "gfx_poe2_weather" && !key.startsWith("record") && v != MacPresets.OWN)
                        assertTrue("$key = $v tells nobody", ShadowGame.told.isNotEmpty() || window.told.isNotEmpty())
                }
                val before = now() ?: continue
                if (!done.add(key + (r as? Setting.Choice)?.options?.map { it.value })) continue   // as in a run before
                val values = when (r) {
                    is Setting.Toggle -> listOf("${!r.value}")
                    is Setting.Choice -> r.options.map { it.value }.let { if (key.startsWith("pad_key")) it.take(2) + it.takeLast(2) else it }   // some 80 for each button
                    is Setting.Range -> listOf("${if (r.value == r.min + r.step) r.min else r.min + r.step}")
                    else -> emptyList()
                }
                if (r is Setting.Choice) assertTrue("$key: ${r.value}", r.options.any { it.value == r.value })
                if (r is Setting.Range) assertTrue(key, r.value in r.min..r.max)
                for (v in values) {
                    if (key.startsWith("core") && live.cpuMask == 1L && live.coreEnabled(key.drop(4).toInt())) continue   // the last one stays on
                    if (!f.frameGenLaunched && (key == "frame_gen" || key == "game_fg_engine") && v != "0") continue       // said in whatCanNotBeIsSaid
                    set(v)
                    // a row can go with the choice that made it: then there is nothing to read
                    assertEquals("$key in '${f.profileId}'", v, now() ?: v)
                }
                if (before != MacPresets.OWN) set(before)
            }
        }
        choose("fps_limit", "45")
        assertEquals(45, saved().fpsLimit)
    }

    @Test fun wordsAreOursAndKeysAreUnique() {
        val names = Regex("machlator|winlator|ludashi|elden native|banananative|nxnative", RegexOption.IGNORE_CASE)
        for ((f, change) in runs) {
            start(f, change)
            assertEquals(emptyList<String>(), rows().groupBy { it.key }.filter { it.value.size > 1 }.keys.toList())
            for (r in rows()) {
                val words = listOf(r.title, r.note) + if (r is Setting.Choice) r.options.flatMap { listOf(it.label, it.note) } else emptyList()
                for (w in words) {
                    assertFalse("${r.key}: $w", names.containsMatchIn(w))
                    assertFalse("${r.key}: $w", w.any { it in 'Ѐ'..'ӿ' })
                }
            }
        }
    }

    /** A row has the same name here and in the game's settings, and what every engine has is called the same in each. */
    @Test fun rowsAreNamedAsInTheGamesSettings() {
        MacPrefs.game(ctx, moon.key).edit().putBoolean("debug_cleanup_20261208", true).putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        val there = all(MacBridge.gameSettings(ctx, moon)).associate { it.key to it.title }
        start(facts(debug = true)) { it.frameGen = 2 }
        val here = rows().associate { it.key to it.title }
        for ((key, title) in here) there[key]?.let { assertEquals(key, it, title) }
        assertEquals(setOf("record", "gpu_turbo", "frame_probe", "log_tail", "log_again", "log_file", "run_info", "run_again", "fg_flow", "fg_performance", "fg_repair"),
            (here.keys - there.keys - shared).filterNot { it.startsWith("run ") }.toSet())
        assertEquals(listOf("Picture on the screen", "Side bars", "Numbers over the game", "Frames per second, at most", "Added frames", "Accuracy of the added frames",
            "Enlarge the picture with", "Buttons on the screen", "Vibrate when a button is touched", "How visible the buttons are"),
            listOf("aspect_mode", "side_bars", "hud_mode", "fps_limit", "frame_gen", "fg_flow", "spatial", "pad_enabled", "pad_haptics", "pad_opacity").map { here[it] })
        start(facts(metalFx = true))
        assertEquals("Made by", row("fg_engine")!!.title)
    }

    @Test fun framesByTheAiProcessor() {
        val nfru = "${LiveSettings.FG_ENGINE_NFRU}"
        fun engines() = (row("fg_engine") as Setting.Choice).options.map { it.value }
        start(facts(metalFx = true))
        assertFalse(nfru in engines())
        // Chosen on another phone: AMD FSR 3.1 takes its place here.
        start(facts(metalFx = true)) { it.fgEngine = LiveSettings.FG_ENGINE_NFRU; it.frameGen = 2 }
        assertEquals("${LiveSettings.FG_ENGINE_FSR}", (row("fg_engine") as Setting.Choice).value)
        start(facts(metalFx = true, npu = true))
        assertThrows(IllegalArgumentException::class.java) { choose("fg_engine", nfru) }
        assertEquals(LiveSettings.FG_ENGINE_LSFG, live.fgEngine)
        start(facts(metalFx = true, npu = true, nfru = true))
        choose("fg_engine", nfru)
        assertNull(row("fg_repair"))
        choose("frame_gen", "2")
        assertTrue(ShadowGame.told.containsAll(listOf("frames by $nfru", "frames 2 ${live.fgFlow} ${live.fgPerformance}")))
        assertNull(row("fg_repair"))  // it has no such work
        choose("fg_engine", "${LiveSettings.FG_ENGINE_FSR}")
        switch("fg_repair", false)
        assertEquals("repair false", ShadowGame.told.last())
        assertFalse(saved().fgRepair)
    }

    @Test fun whatTheGameIsTold() {
        start(facts(metalFx = true, ownFrames = true))
        choose("fps_limit", "45")
        assertEquals("limit 45", ShadowGame.told.last())
        choose("fg_engine", "${LiveSettings.FG_ENGINE_FSR}")
        choose("frame_gen", "2")
        assertTrue(ShadowGame.told.containsAll(listOf("frames by ${LiveSettings.FG_ENGINE_FSR}", "frames 2 ${live.fgFlow} ${live.fgPerformance}")))
        choose("aspect_mode", "${LiveSettings.ASPECT_SCREEN}")
        assertEquals("aspect ${LiveSettings.ASPECT_SCREEN}", window.told.last())
        switch("stretch", true)
        assertEquals("fill ${ScreenShape.FILL_STRETCH}", ShadowGame.told.last())
        switch("core1", false)
        assertEquals("cores ${live.effectiveCpuMask()}", ShadowGame.told.last())
        assertTrue(run("cores_all").ok)
        assertEquals(0L, saved().cpuMask)
        choose("pad_mode", PadMode.MOUSE.name)
        choose("pad_key0", "M1")
        assertEquals("M1", MacRows.press(saved().padMap.action(0)))
        assertTrue(run("pad_keys_reset").ok)
        assertFalse(live.padMap.isChanged)
        assertNull(row("frame_probe"))
        start(facts(debug = true))
        (row("frame_probe") as Setting.Action).run.run(activity)
        assertEquals("probe", window.told.last())
    }

    @Test fun theNumbersAreChosenOneByOneForAllGames() {
        fun shown() = HudItem.values().filter { (row("hud_item_${it.key}") as? Setting.Toggle)?.value == true }.toSet()
        assertEquals(setOf(HudItem.FPS, HudItem.GENERATED, HudItem.FRAME_TIME), shown())
        assertNull(row("hud_batteries"))   // only asked for with the watts
        switch("hud_item_power", true)
        assertNotNull(row("hud_batteries"))
        for (i in shown() - HudItem.FPS) switch("hud_item_${i.key}", false)
        assertThrows(IllegalArgumentException::class.java) { switch("hud_item_fps", false) }
        assertEquals(setOf(HudItem.FPS), shown())
        choose("hud_place", "5")
        assertEquals(HudPlace.FULL to HudPlace.FULL, live.hud.x to live.hud.y)
        live.hud.x = 123   // a finger moved them
        assertEquals("Where you moved them", (row("hud_place") as Setting.Choice).label)
        choose("hud_place", "moved")
        assertEquals(123, live.hud.x)
        // Another game has the same ones, but a switch of its own for all of them.
        choose("hud_mode", "0")
        assertNull(row("hud_look"))
        val sun = MacBridge.add(ctx, MacBridge.find(ctx, app(File(tmp.root, "Sun"), "Sun")).single(), Progress.None).game!!
        MacBridge.withGame(ctx, sun.key) { LiveSettings.load(ctx) }!!.let {
            assertTrue(it.hudOn)
            assertEquals(setOf(HudItem.FPS), HudItem.here(it.hud.items, it.hudOffered()))
        }
    }

    @Test fun whatCanNotBeIsSaid() {
        fun refused(work: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { work() }.message!!
        start(facts(lossless = false))
        assertTrue("Lossless.dll" in refused { choose("frame_gen", "2") })
        assertEquals(0, live.frameGen)
        live.cpuMask = 1L
        assertEquals("One core always stays on.", refused { switch("core0", false) })
        choose("gpu_turbo", "${LiveSettings.TURBO_KEEP_AWAKE}")
        ShadowGame.takes = false
        refused { choose("gpu_turbo", "${LiveSettings.TURBO_MAX_CLOCK}") }
        assertEquals(LiveSettings.TURBO_OFF, saved().gpuTurbo)
        start(facts(GameProfiles.POE))
        refused { switch("own_gamepad", true) }
        assertFalse(saved().ownGamepad)
        ShadowGame.loaded = false
        start(facts(GameProfiles.CP2077))
        choose("gfx_preset", "1")
        assertEquals(1, window.said.size)
        // Nothing to choose while the shaders are prepared, or when the picture is large enough.
        start(facts(warmup = true))
        assertTrue(row("frame_gen") is Setting.Info && row("spatial") is Setting.Info)
        start(facts(width = 4000, height = 2000))
        assertTrue(row("spatial") is Setting.Info)
    }

    @Test fun whatWorksInsteadIsSaid() {
        start(facts(metalFx = true)) { it.mtlfxUpscaler = MtlfxUpscaler.SGSR2 }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(5))
        assertTrue(menu.changed())
        assertFalse(menu.changed())
        ShadowGame.upscaler = intArrayOf(1, MtlfxUpscaler.FSR3, 640, 360, 1280, 720, 0, 0, 0)
        assertTrue(menu.changed())
        assertEquals("Snapdragon GSR 2 does not work here: AMD FSR 3.1 does it instead.", (row("mtlfx_upscaler") as Setting.Choice).warning)
        assertNotNull(row("run MetalFX is done by"))
        // Not right after a new choice: the game has drawn nothing with it yet.
        choose("mtlfx_upscaler", "${MtlfxUpscaler.SGSR2}")
        assertTrue(menu.changed())
    }

    @Test fun layoutsAreTheOnesOnTheScreen() {
        val first = window.all.selected.id
        assertNull(row("layout_delete"))
        assertTrue(run("layout_copy", "Mine").ok)
        assertEquals("Mine", window.all.selected.name)
        assertEquals("controls", window.told.last())
        assertTrue(run("layout_rename", "Yours").ok)
        assertEquals("Yours", (row("layout") as Setting.Choice).label)
        assertFalse(run("layout_rename", " ").ok)
        assertTrue(run("layout_to_text").ok)
        assertTrue(run("layout_delete").ok)
        assertTrue(run("layout_from_text").ok)
        assertEquals("Yours", window.all.selected.name)
        choose("layout", first)
        assertEquals(first, MacBridge.withGame(ctx, moon.key) { ControlStore.load(ctx).selected.id })
        val fresh = rows().filter { it.key.startsWith("layout_new ") }
        assertTrue(fresh.size > 2)
        assertTrue(run(fresh.last().key, "Empty one").ok)
        assertEquals("Empty one", window.all.selected.name)
        (row("layout_edit") as Setting.Action).run.run(activity)
        assertEquals("edit", window.told.last())
        // Files are picked in Allulator, not over a game.
        assertTrue(rows().none { it is Setting.Task && it.pick != null })
    }

    @Test fun itIsTheSharedMenu() {
        val shared = GameMenu.attach(activity, menu)
        fun press(code: Int) { for (a in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) shared.key(KeyEvent(a, code)) }
        assertFalse(shared.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A)))
        press(KeyEvent.KEYCODE_BUTTON_MODE)
        assertEquals(listOf("shown true"), window.told)
        assertTrue(shared.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A)))
        press(KeyEvent.KEYCODE_BACK)
        assertEquals(listOf("shown true", "shown false"), window.told)
        assertFalse(shared.isOpen)
    }
}
