package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.util.Locale

/** What decides which rows there are. For a settings page it is read from the game's files, for the menu of a running game its window knows it. */
internal class Found(
    val profileId: String,
    /** The game has used MetalFX. */
    val metalFx: Boolean,
    /** Its files have frame generation of their own. */
    val ownFrames: () -> Boolean,
    /** Lossless.dll is there; for a run: it was there when the game started. */
    val lossless: Boolean,
    /** The GPU takes a request for a higher clock. */
    val boost: Boolean = File("/dev/kgsl-3d0").exists(),
    /** The phone has an AI processor NFRU may run on, and its files are there; for a run: they were there when the game started. */
    val npu: Boolean = false,
    val nfru: Boolean = false,
    val run: Run? = null,
)

/** What only a running game can tell. */
internal class Run(
    /** It only prepares the shaders. */
    val warmup: Boolean,
    /** [ScreenShape]: what it was started with. */
    val aspect: Int,
    /** The screen has more pixels than the game's picture. */
    val enlarges: Boolean,
    /** The game's files name MetalFX. */
    val named: Boolean,
    val knowsControllers: Boolean,
    val mouse: Boolean,
    /** What is wrong with the chosen upscaler, or with the added frames; empty when nothing is. */
    val upscalerTrouble: String = "",
    val framesTrouble: String = "",
)

/**
 * The rows over a game's [LiveSettings]: the same ones on its settings page, where they count from the next start, and in the menu of the
 * running game ([MacMenu]), where they count at once. A setter that can't do it says why with an IllegalArgumentException.
 */
internal class MacRows(private val ctx: Context, private val rows: SettingRows, private val s: LiveSettings, private val has: Found) {
    private val run = has.run
    val layouts get() = MacLayouts(ctx, rows, has.profileId, run != null)
    fun presets() = MacPresets(rows, GameGraphics.groupsFor(has.profileId), s, run != null)
    fun gamePicture(): List<Setting> = presets().rows(GameProfiles.hasPopulation(has.profileId))

    private fun needsLossless() { if (run != null) require(has.lossless) { "$NEEDS_LOSSLESS Then start the game again." } }

    // ---- picture ----

    fun shape(): List<Setting> = listOfNotNull(
        rows.choice("aspect_mode", "Picture on the screen", "Not every game draws well in another shape than 16:9.",
            // While the game runs only between the whole screen and the shape it was started with.
            (run?.let { listOf(ScreenShape.SCREEN, ScreenShape.forFullScreen(false, it.aspect)) } ?: ScreenShape.ORDER)
                .map { Option("$it", if (it == LiveSettings.ASPECT_SCREEN) "The whole screen" else LiveSettings.aspectLabel(it)) }, s.aspectMode) { aspectMode = it },
        if (s.aspectMode == LiveSettings.ASPECT_SCREEN) rows.toggle("stretch", "Stretch to fill the screen",
            "Off: its edges are cut off instead.", s.fullScreenStretch) { fullScreenStretch = it } else null,
        rows.shared(LiveSettings.K_SIDE_BARS, "Side bars", "What fills the empty space beside the picture.", SIDE_BARS, s, s.sideBarMode,
            SharedDefaults.sideBars(ctx)) { sideBarMode = it },
    )

    fun sharper(): List<Setting> {
        if (!has.metalFx) return enlarge()
        // The game has used MetalFX: what does that work here can be chosen.
        val now = MtlfxUpscaler.inUse(s.mtlfxUpscaler)
        val lite = MtlfxUpscaler.isLite(now)
        return listOfNotNull(
            rows.choice("mtlfx_upscaler", "MetalFX is done by",
                "Counts while MetalFX is on in the game's own picture settings.", listOf(
                Option("${MtlfxUpscaler.FSR3}", "AMD FSR 3.1", "Good picture"), Option("${MtlfxUpscaler.SGSR2}", "Snapdragon GSR 2", "Lighter"),
                Option("${MtlfxUpscaler.FSR4_LITE}", "AMD FSR 4 Lite", "Steadiest picture, most work. For recent Snapdragon phones"),
                Option("${MtlfxUpscaler.OFF}", "Nothing", "Only enlarged: soft, and the least work")), if (lite) MtlfxUpscaler.FSR4_LITE else now, run?.upscalerTrouble.orEmpty()) {
                if (it != MtlfxUpscaler.FSR4_LITE || !MtlfxUpscaler.isLite(mtlfxUpscaler)) mtlfxUpscaler = it
            },
            if (lite && Components.npuPack(ctx) != null) rows.toggle("fsr4_npu", "Use the phone's AI processor",
                "More frames per second, but the picture comes one frame later.", now == MtlfxUpscaler.FSR4_LITE_NPU) {
                mtlfxUpscaler = if (it) MtlfxUpscaler.FSR4_LITE_NPU else MtlfxUpscaler.FSR4_LITE
            } else null,
            if (now == MtlfxUpscaler.FSR3) rows.toggle("fsr_quality", "Steadier fine details", "A little more work for the GPU.", s.fsrQuality) { fsrQuality = it } else null,
            if (now == MtlfxUpscaler.FSR3) rows.range("fsr_sharpness", "Sharpness", "", 0, 100, 5, s.fsrSharpness, "%") { fsrSharpness = it } else null,
        )
    }

    private fun enlarge(): List<Setting> {
        val title = "Enlarge the picture with"
        if (run?.warmup == true) return listOf(Setting.Info("spatial", title, PREPARING))
        if (run?.enlarges == false) return listOf(Setting.Info("spatial", title,
            "The picture is already as large as the screen. At a lower resolution there is a choice here."))
        return listOfNotNull(
            rows.choice("spatial", title, "Sharper when the resolution is below the screen's." +
                if (run?.named == true) " There is more to choose once MetalFX is on in the game's own picture settings." else "",
                listOf(Option("${LiveSettings.SPATIAL_OFF}", "Nothing"), Option("${LiveSettings.SPATIAL_FSR1}", "AMD FSR 1"),
                    Option("${LiveSettings.SPATIAL_SGSR1}", "Snapdragon GSR 1", "Lighter")), s.spatialUpscaler) { spatialUpscaler = it },
            if (s.spatialUpscaler == LiveSettings.SPATIAL_OFF) null
            else rows.range("spatial_sharpness", "Sharpness", "", 0, 100, 5, s.spatialSharpness, "%") { spatialSharpness = it },
        )
    }

    /** Who makes the added frames here: a phone without an AI processor cannot take NFRU, and the engine then takes AMD FSR 3.1. */
    private fun framesBy(): Int = LiveSettings.effectiveFgEngine(s.fgEngine, has.metalFx)
        .let { if (it == LiveSettings.FG_ENGINE_NFRU && !has.npu) LiveSettings.FG_ENGINE_FSR else it }

    fun frameGeneration(): List<Setting> {
        val title = "Added frames"
        val engine = framesBy()
        val lsfg = engine == LiveSettings.FG_ENGINE_LSFG
        val warning = when {
            lsfg && !has.lossless -> NEEDS_LOSSLESS
            engine == LiveSettings.FG_ENGINE_NFRU && !has.nfru -> "$NEEDS_NFRU AMD FSR 3.1 does it until then."
            else -> run?.framesTrouble.orEmpty()
        }
        return (if (run?.warmup == true) listOf(Setting.Info("frame_gen", title, PREPARING)) else listOfNotNull(
            rows.choice("frame_gen", title, "Smoother, with a little more delay.",
                if (lsfg) listOf(Option("0", "Off"), Option("2", "×2"), Option("3", "×3")) else listOf(Option("0", "Off"), Option("2", "On")),
                if (!lsfg && s.frameGen != 0) 2 else s.frameGen, warning) {
                if (it != 0 && lsfg) needsLossless()
                frameGen = it
                if (it != 0 && lsfg) lsfgMultiplier = it
            },
            if (has.metalFx) rows.choice("fg_engine", "Made by", "", listOfNotNull(Option("${LiveSettings.FG_ENGINE_LSFG}", "Lossless Scaling", "Needs your own Lossless.dll"),
                Option("${LiveSettings.FG_ENGINE_FSR}", "AMD FSR 3.1", "Built in. Works while the game uses MetalFX"),
                if (has.npu) Option("${LiveSettings.FG_ENGINE_NFRU}", "Arm NFRU", "A test, on the phone's AI processor. Works while the game uses MetalFX") else null), engine) {
                if (it == LiveSettings.FG_ENGINE_LSFG && frameGen != 0) needsLossless()
                if (it == LiveSettings.FG_ENGINE_NFRU && run != null) require(has.nfru) { "$NEEDS_NFRU Then start the game again." }
                fgEngine = it
                if (frameGen != 0) frameGen = if (it == LiveSettings.FG_ENGINE_LSFG) lsfgMultiplier else 2
            } else null,
            if (lsfg && s.frameGen != 0) rows.choice("fg_flow", "Accuracy of the added frames", "Lower is faster.",
                LiveSettings.FG_FLOW_VALUES.map { Option("$it", "$it%") }, s.fgFlow) { fgFlow = it } else null,
            if (lsfg && s.frameGen != 0) rows.toggle("fg_performance", "Fast mode", "Less work, a little less exact.", s.fgPerformance) { fgPerformance = it }
            else null,
        )) + (if (s.frameGen != 0 && engine != LiveSettings.FG_ENGINE_NFRU || has.ownFrames()) listOf(rows.toggle("fg_repair", "Repair the added frames",
            "Fewer torn edges and trails, for a little more work.", s.fgRepair) { fgRepair = it }) else emptyList()) +
            if (!has.ownFrames()) emptyList() else listOf(rows.choice("game_fg_engine", "The game's own frame generation is done by",
            "Counts while frame generation is on in the game's own settings.",
            LiveSettings.GAME_FG_CHOICES.zip(listOf("MetalFX", "Camera movement only", "Lossless Scaling", "AMD FSR 3.1")) { v, l -> Option("$v", l) },
            LiveSettings.GAME_FG_CHOICES[LiveSettings.gameFgIndex(s.gameFgEngine)]) {
            if (it == LiveSettings.GAME_FG_LSFG) needsLossless()
            gameFgEngine = it
        })
    }

    fun hdr(): Setting = rows.toggle("hdr_output", "HDR", "Turn it off if the colours look grey." +
        if (run != null) " After turning it on, choose HDR in the game's own settings again." else "", s.hdrOutput) { hdrOutput = it }

    fun numbers(): List<Setting> = listOfNotNull(
        rows.shared(LiveSettings.K_HUD_MODE, "Numbers over the game", "Frames per second, heat and more.", listOf(Option("0", "Off"), Option("1", "On")),
            s, if (s.hudOn) 1 else 0, if (SharedDefaults.overlay(ctx)) 1 else 0) { hudOn = it != 0 },
        if (s.hudOn) Setting.Page("hud_look", "Which numbers, and how they look", "", "", rows.livePage { hudPage() }) else null,
    )

    /** One look for all Mac games ([HudSettings]). */
    private fun hudPage(): List<SettingsSection> {
        val offered = s.hudOffered()
        val shown = HudItem.here(s.hud.items, offered)
        val place = HUD_PLACES.indices.firstOrNull { HudPlace.ofCorner(it) == s.hud.x to s.hud.y }
        return listOf(
            SettingsSection(Topic.PICTURE, "Numbers", HudGroup.values().flatMap { g -> g.runs.flatMap { it.items.toList() } }.filter { it in offered }.map { item ->
                rows.toggle("hud_item_${item.key}", NUMBERS.getValue(item), "", item in shown) { on ->
                    val next = HudItem.switched(hud.items, item, on, offered)
                    require(on || next != hud.items) { "One number always stays. To hide them all, turn off the numbers over the game." }
                    hud.items = next
                }
            } + if (HudItem.POWER !in shown) emptyList() else listOf(Setting.Choice("hud_batteries", "Batteries in the phone", "If the watts are half of what they should be, choose two.",
                listOf(Option("0", "Automatic"), Option("1", "One"), Option("2", "Two")), "${PhonePower.batteries(ctx)}") { v ->
                PhonePower.setBatteries(ctx, v.toInt())
                rows.live("hud_batteries") { }
            }), "The same in all your Mac games."),
            SettingsSection(Topic.PICTURE, "Look", listOf(
                rows.choice("hud_line", "Arranged", "", listOf(Option("true", "In one line"), Option("false", "In rows")), "${s.hud.line}") { hud.line = it == "true" },
                rows.choice("hud_place", "Place", "", HUD_PLACES.mapIndexed { i, l -> Option("$i", l) } + if (place == null) listOf(Option(MOVED, "Where you moved them")) else emptyList(),
                    place?.toString() ?: MOVED) { v -> v.toIntOrNull()?.let { HudPlace.ofCorner(it) }?.let { (x, y) -> hud.x = x; hud.y = y } },
                rows.toggle("hud_move", "Move them with a finger", "A tap on them opens their settings.", !s.hud.locked) { hud.locked = !it },
                rows.range("hud_scale", "Size of the numbers", "", HudPlace.SCALE_MIN, HudPlace.SCALE_MAX, 5, s.hud.scale, "%") { hud.scale = it },
                rows.range("hud_opacity", "How visible the numbers are", "", HudSettings.OPACITY_MIN, 100, 5, s.hud.opacity, "%") { hud.opacity = it },
                rows.toggle("hud_background", "Dark card behind the numbers", "", s.hud.background) { hud.background = it },
            )),
        )
    }

    fun video(): List<Setting> = listOf(
        rows.choice("record_size", "Size of the video", "Never larger than the picture on the screen.",
            LiveSettings.RECORD_SIZES.map { Option("$it", if (it == 0) "Same as the screen" else "${it}p") }, s.recordSize) { recordSize = it },
        rows.choice("record_quality", "Quality of the video", "", listOf(Option("0", "Small file"), Option("1", "Good"), Option("2", "Best")),
            s.recordQuality) { recordQuality = it },
        rows.toggle("record_hevc", "Smaller files with H.265", "Older programs can't open them.", s.recordHevc) { recordHevc = it },
        rows.toggle("record_hud", "Numbers in the video", "", s.recordHud) { recordHud = it },
        rows.toggle("record_mic", "Your voice in the video", "Use headphones, or the game's sound is heard twice.",
            s.recordMic) { recordMic = it },
    )

    // ---- performance ----

    fun speed(): List<Setting> = listOfNotNull(
        rows.choice("fps_limit", "Frames per second, at most", "A steady lower number feels smoother and keeps the phone cooler.",
            listOf(Option("0", "No limit")) + (LiveSettings.FPS_LIMIT_MIN..LiveSettings.FPS_LIMIT_MAX step LiveSettings.FPS_STEP).map { Option("$it", "$it") },
            s.fpsLimit) { fpsLimit = it },
        rows.shared(LiveSettings.K_SCREEN_RATE, "Screen refresh rate", "What the game is told about the screen. From the next start.",
            listOf(Option("${LiveSettings.SCREEN_RATE_PANEL}", "The phone's highest"), Option("${LiveSettings.SCREEN_RATE_60}", "60 Hz")), s, s.screenRate,
            if (SharedDefaults.maxRefresh(ctx)) LiveSettings.SCREEN_RATE_PANEL else LiveSettings.SCREEN_RATE_60) { screenRate = it },
        rows.toggle("low_latency", "Quicker response", "Costs a few frames per second when the GPU is the limit.", s.lowLatency) { lowLatency = it },
        if (has.boost) rows.choice("gpu_turbo", "GPU boost", "Faster and hotter: a hot phone slows down sooner.", listOf(
            Option("${LiveSettings.TURBO_OFF}", "Off"), Option("${LiveSettings.TURBO_MAX_CLOCK}", "Highest clock", "While the game shows frames"),
            Option("${LiveSettings.TURBO_KEEP_AWAKE}", "Never sleep", "The GPU stays awake all the time")), s.gpuTurbo) { gpuTurbo = it } else null,
    )

    fun heat(): List<Setting> = listOf(
        rows.toggle("thermal_guard", "Slow down before overheating", "30 frames per second while the phone is about to get too hot.", s.thermalGuard) { thermalGuard = it },
        rows.choice("adpf", "Let Android adjust the processor", "Android learns how much the game needs and saves the rest.", listOf(
            Option("${LiveSettings.ADPF_OFF}", "Off"), Option("${LiveSettings.ADPF_ON}", "On"), Option("${LiveSettings.ADPF_EFFICIENT}", "On, and save power")),
            s.adpf) { adpf = it },
    )

    fun cores(): Setting = Setting.Page("cores", "Processor cores", "All is best for almost every game.",
        if (s.cpuMask == 0L) "All" else "${java.lang.Long.bitCount(s.cpuMask)} of ${LiveSettings.CPU_COUNT}", rows.livePage { corePage() })

    private fun corePage(): List<SettingsSection> = listOf(SettingsSection(Topic.PERFORMANCE, "Processor cores", (0 until LiveSettings.CPU_COUNT).map { i ->
        val mhz = LiveSettings.coreMaxMhz(i)
        rows.toggle("core$i", "Core ${i + 1}", if (mhz > 0) String.format(Locale.US, "%.1f GHz", mhz / 1000.0) else "", s.coreEnabled(i)) {
            if (coreEnabled(i) != it) require(toggleCore(i)) { "One core always stays on." }
        }
    } + if (s.cpuMask == 0L) emptyList() else listOf(Setting.Task("cores_all", "Use all cores", "") { _, _, _ ->
        rows.live("cores_all") { cpuMask = 0L }
        TaskResult.done()
    }), "One core always stays on."))

    // ---- controls ----

    fun touch(): List<Setting> = listOf(rows.toggle("pad_enabled", "Buttons on the screen", "", s.padEnabled) { padEnabled = it }) + layouts.rows() + listOf(
        rows.range("pad_scale", "Size of the buttons", "", LiveSettings.PAD_SCALE_MIN, LiveSettings.PAD_SCALE_MAX, 5, s.padScale, "%") { padScale = it },
        rows.range("pad_opacity", "How visible the buttons are", "", 20, 100, 5, s.padOpacity, "%") { padOpacity = it },
        rows.choice("pad_autohide", "Fade out when not used", "", LiveSettings.AUTO_HIDE_SECONDS.map { Option("$it", if (it == 0) "Never" else "After $it seconds") },
            s.padAutoHideSec) { padAutoHideSec = it },
        rows.choice("pad_haptics", "Vibrate when a button is touched", "", listOf(Option("0", "Off"), Option("1", "Light"), Option("2", "Strong")), s.padHaptics) { padHaptics = it },
    )

    fun mouse(): List<Setting> = listOfNotNull(
        rows.range("look_sens", "Camera speed", "For the mouse and keyboard layout",
            LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.lookSens, "%") { lookSens = it },
        rows.choice("pointer_mouse", "The game's pointer", "", listOf(Option("false", "Goes where you touch"), Option("true", "Moved like on a touchpad")),
            "${s.pointerMouse}") { pointerMouse = it == "true" },
        if (!s.pointerMouse) null
        else rows.range("pointer_speed", "Pointer speed", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.pointerSpeed, "%") { pointerSpeed = it },
        if (run?.mouse == false) null else rows.range("mouse_speed", "Speed of a connected mouse",
            if (run == null) "" else "On its keyboard, Ctrl + Alt + M opens and closes this menu.",
            LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.mouseSpeed, "%") { mouseSpeed = it },
    )

    fun gyro(): List<Setting> = listOf(rows.choice("gyro_mode", "Aim by moving the phone or controller", "", listOf(Option("0", "Off"),
        Option("1", "While a button is held", "A touch button marked for it, or the left trigger of a controller"), Option("2", "Always")), s.gyroMode) { gyroMode = it }) +
        if (s.gyroMode == 0) emptyList() else listOf(
            rows.range("gyro_sens", "Speed", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.gyroSens, "%") { gyroSens = it },
            rows.range("gyro_sens_y", "Up and down, of that speed", "Many games turn more slowly up and down than to the sides.",
                LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.gyroSensY, "%") { gyroSensY = it },
            rows.toggle("gyro_invert_x", "Turn left and right around", "", s.gyroInvertX) { gyroInvertX = it },
            rows.toggle("gyro_invert_y", "Turn up and down around", "", s.gyroInvertY) { gyroInvertY = it },
        )

    fun controller(): List<Setting> {
        val asMouse = PadRouter.asMouse(s.padMode, run?.knowsControllers == true)
        return listOfNotNull(
            rows.choice("pad_mode", "A controller works as", "", listOf(Option(PadMode.AUTO.name, "Automatic", "A mouse and keyboard when the game knows no controllers"),
                Option(PadMode.GAMEPAD.name, "A controller"), Option(PadMode.MOUSE.name, "A mouse and keyboard")), s.padMode.name, when {
                run == null || run.knowsControllers || s.padMode == PadMode.MOUSE -> ""
                s.padMode == PadMode.GAMEPAD -> "This game knows no controllers: it will not answer."
                else -> "This game knows no controllers: yours is a mouse and keyboard for it."
            }) { padMode = PadMode.named(it) },
            if (!asMouse) null else rows.choice("pad_scheme", "As a keyboard, the left stick", "", listOf(Option(PadScheme.WASD.name, "Presses W, A, S and D"),
                Option(PadScheme.WALK.name, "Walks where it points"), Option(PadScheme.MAP.name, "Moves the map with the arrow keys")), s.padMap.scheme.name) {
                padMap.scheme = PadScheme.named(it, padMap.scheme)
            },
            if (!asMouse) null else rows.range("pad_mouse_speed", "As a mouse, speed of the right stick", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10,
                s.padMouseSpeed, "%") { padMouseSpeed = it },
            if (!asMouse) null else Setting.Page("pad_keys", "As a keyboard, what the buttons press", "",
                if (s.padMap.isChanged) "Changed" else "", rows.livePage { buttonPage() }),
            if (GameProfiles.hasOwnGamepadSwitch(has.profileId)) rows.toggle("own_gamepad", "The game's own controller support",
                if (run != null && s.ownGamepad && !run.knowsControllers) OWN_PAD_REFUSED
                else "The Mac version has it but does not offer it. This changes the running game, and the game is online: use it at your own risk.",
                s.ownGamepad) { ownGamepad = it } else null,
        )
    }

    private fun buttonPage(): List<SettingsSection> = listOf(SettingsSection(Topic.CONTROLS, "", PadButtons.ALL.map { (button, name) ->
        rows.choice("pad_key$button", BUTTONS[button] ?: name, "", PRESSES, press(s.padMap.action(button))) { v -> padMap.set(button, pressed(v)) }
    } + if (!s.padMap.isChanged) emptyList() else listOf(Setting.Task("pad_keys_reset", "Reset the buttons", "",
        confirm = "Undo every change to the buttons?") { _, _, _ ->
        rows.live("pad_keys_reset") { padMap.reset() }
        TaskResult.done("Reset")
    })))

    // ---- details ----

    fun unlockRefresh(): Setting = rows.toggle("unlock_refresh", "Don't wait for the screen", "More added frames with AMD FSR 3.1, but the picture may tear.",
        s.unlockRefresh) { unlockRefresh = it }

    /** Null when AMD FSR 3.1 does nothing in the game that runs. */
    fun fsr(): Setting? = Setting.Page("fsr_details", "AMD FSR 3.1 details", "", "", rows.livePage { fsrPage() }).takeIf { fsrPage().isNotEmpty() }

    private fun fsrPage(): List<SettingsSection> {
        val upscales = run == null || has.metalFx && MtlfxUpscaler.inUse(s.mtlfxUpscaler) == MtlfxUpscaler.FSR3
        val adds = run == null || !run.warmup && has.metalFx && s.frameGen != 0 && s.fgEngine != LiveSettings.FG_ENGINE_LSFG
        return listOfNotNull(
            if (upscales) SettingsSection(Topic.ADVANCED, "Upscaler", listOf(
                rows.toggle("fsr_device_filter", "Use the GPU's own filter", "Faster. Turn it off if the picture shimmers.",
                    s.fsrDeviceFilter) { fsrDeviceFilter = it })) else null,
            if (adds) SettingsSection(Topic.ADVANCED, "Added frames", listOf(
                rows.toggle("fsr_half_flow", "Look for movement in half size", "Faster, a little less exact.", s.fsrHalfFlow) { fsrHalfFlow = it },
                rows.toggle("fsr_hudless", "Leave texts and menus out", "They don't wobble then.",
                    s.fsrUiHudless) { fsrUiHudless = it },
                rows.toggle("fsr_hud_mask", "Keep texts and menus still", "For games where they can't be left out.", s.fsrHudMask) { fsrHudMask = it },
            )) else null,
        )
    }

    fun pauseWithMenu(): Setting =
        rows.toggle("overlay_pause", "Pause while the menu is open", "Works in many games.", s.overlay.pauseOnOpen) { overlay.pauseOnOpen = it }

    fun hudPipelines(): Setting =
        rows.toggle("hud_pipelines", "Shaders in the numbers over the game", "", s.hud.pipelines) { hud.pipelines = it }

    fun waitForShaders(): Setting =
        rows.toggle("wait_for_shaders", "Wait for every shader", "The picture stands still until a shader is ready.", s.waitForShaders) { waitForShaders = it }

    companion object {
        const val NEEDS_LOSSLESS = "Needs the file Lossless.dll: add it in Allulator's settings, under Performance."
        const val NEEDS_NFRU = "Needs its files: add them in Allulator's settings, under Performance, Files for the AI processor."
        const val OWN_PAD_REFUSED = "This version of the game does not allow it. A controller works as a mouse and keyboard."
        private const val PREPARING = "Not while the shaders are being prepared."
        val SIDE_BARS = listOf(Option("0", "Black"), Option("1", "Pattern"), Option("2", "Button guide"), Option("3", "Live numbers", "Speed, heat and battery"))
        /** As [HudPlace.ofCorner] numbers them. */
        val HUD_PLACES = listOf("Top left", "Top centre", "Top right", "Bottom left", "Bottom centre", "Bottom right")
        private const val MOVED = "moved"

        /** [HudItem.title] in our words, whatever the language of the game's process. */
        val NUMBERS = mapOf(HudItem.FPS to "Frames per second", HudItem.GENERATED to "Frames per second with the added ones", HudItem.FRAME_TIME to "Time for one frame",
            HudItem.CPU_LOAD to "Processor", HudItem.CPU_TEMP to "Processor temperature", HudItem.THREAD to "Busiest thread of the game",
            HudItem.GPU_LOAD to "GPU", HudItem.GPU_TEMP to "GPU temperature", HudItem.RAM to "Memory of the phone", HudItem.RAM_TEMP to "Memory temperature",
            HudItem.GAME_RAM to "Memory of the game", HudItem.BATTERY to "Battery", HudItem.BATTERY_TEMP to "Battery temperature", HudItem.POWER to "Watts",
            HudItem.PHONE_TEMP to "Phone temperature", HudItem.CLOCK to "Clock", HudItem.FSR4 to "AMD FSR 4 Lite", HudItem.NET to "Speed from the PC")

        private val BUTTONS = mapOf(PadButtons.L3 to "Left stick, pressed in", PadButtons.R3 to "Right stick, pressed in", PadButtons.UP to "Up", PadButtons.DOWN to "Down",
            PadButtons.LEFT to "Left", PadButtons.RIGHT to "Right", PadButtons.MENU to "Menu, right of the middle", PadButtons.OPTIONS to "View, left of the middle")
        private val ARROWS = mapOf(MacKeys.UP to "Arrow up", MacKeys.DOWN to "Arrow down", MacKeys.LEFT to "Arrow left", MacKeys.RIGHT to "Arrow right")

        /** What a button can press, named as [PadMouseMap.text] writes it. */
        private val PRESSES = listOf(Option("-", "Nothing"), Option("M0", "Left mouse button"), Option("M1", "Right mouse button"), Option("M2", "Middle mouse button"),
            Option("M3", "Fourth mouse button"), Option("M4", "Fifth mouse button"), Option("U", "Mouse wheel up"), Option("D", "Mouse wheel down")) +
            MacKeys.ALL.map { (code, name) -> Option("K$code", ARROWS[code] ?: if (name.length == 1) "Key $name" else name) }

        fun press(a: ControlAction?): String = when (a?.type) {
            ControlAction.Type.KEY -> "K${a.code}"
            ControlAction.Type.MOUSE -> "M${a.code}"
            ControlAction.Type.WHEEL_UP -> "U"
            ControlAction.Type.WHEEL_DOWN -> "D"
            else -> "-"
        }

        fun pressed(v: String): ControlAction? = when (v.first()) {
            'K' -> ControlAction.key(v.drop(1).toInt())
            'M' -> ControlAction.mouse(v.drop(1).toInt())
            'U' -> ControlAction(ControlAction.Type.WHEEL_UP)
            'D' -> ControlAction(ControlAction.Type.WHEEL_DOWN)
            else -> null
        }
    }
}
