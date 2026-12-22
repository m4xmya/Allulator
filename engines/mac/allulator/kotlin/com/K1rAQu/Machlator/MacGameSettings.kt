package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import com.allulator.core.FilePick
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

/**
 * One game's settings. Made and read with the game selected ([MacBridge.withGame]); every change selects it again, because another
 * game's page may have been opened in between.
 */
internal class MacGameSettings(private val ctx: Context, private val e: GameEntry) {
    private val p: SharedPreferences = MacPrefs.game(ctx, e.id)
    private val s: LiveSettings = LiveSettings.load(ctx)
    private val dataDir: File = GameLibrary.dataDir(ctx, e.id)
    private val contents = File(e.appDir, "Contents")
    private val rows = SettingRows(ctx, e.id)

    fun sections(): List<SettingsSection> {
        MacPrefs.migrate(ctx, e)
        return listOf(
            SettingsSection(Topic.PICTURE, "Resolution", resolution()),
            SettingsSection(Topic.PICTURE, "Sharper picture", sharper()),
            SettingsSection(Topic.PICTURE, "Frame generation", frameGeneration()),
            SettingsSection(Topic.PICTURE, "Textures and detail", detail()),
            SettingsSection(Topic.PICTURE, "Numbers over the game", overlay()),
            SettingsSection(Topic.PERFORMANCE, "Speed", speed()),
            SettingsSection(Topic.PERFORMANCE, "Heat and battery", heat()),
            SettingsSection(Topic.PERFORMANCE, "GPU driver", listOf(driver())),
            SettingsSection(Topic.PERFORMANCE, "Shaders", shaders()),
            SettingsSection(Topic.PERFORMANCE, "Processor and memory", processor()),
            SettingsSection(Topic.CONTROLS, "Touch controls", touch()),
            SettingsSection(Topic.CONTROLS, "Mouse and camera", mouse()),
            SettingsSection(Topic.CONTROLS, "Gyroscope", gyro()),
            SettingsSection(Topic.CONTROLS, "Controller", controller()),
            SettingsSection(Topic.SAVES, "Saves", MacSaves(ctx, e).rows()),
            SettingsSection(Topic.STORAGE, "Files", files()),
            SettingsSection(Topic.SYSTEM, "Starting the game", starting()),
            SettingsSection(Topic.ADVANCED, "Details", MacAdvancedSettings(ctx, e, p, s, dataDir).rows()),
        ).filter { it.items.isNotEmpty() }
    }

    // ---- picture ----

    private fun resolution(): List<Setting> = listOfNotNull(
        rows.pref("render_height", "Resolution", "The size the game draws at. Lower is faster.",
            GameActivity.RESOLUTIONS.map { (name, w, h) -> Option("$h", name, "$w × $h") }, "${MacPrefs.renderHeight(p)}") {
            putInt(LogStorage.KEY_RENDER_HEIGHT, it.toInt())
        },
        rows.choice("aspect_mode", "Shape of the picture", "Not every game draws well in another shape than 16:9.",
            ScreenShape.ORDER.map { Option("$it", if (it == LiveSettings.ASPECT_SCREEN) "The whole screen" else LiveSettings.aspectLabel(it)) },
            s.aspectMode) { aspectMode = it },
        if (s.aspectMode == LiveSettings.ASPECT_SCREEN) rows.toggle("stretch", "Stretch to fill the screen",
            "For a game that keeps its own shape. Off: its edges are cut off instead.", s.fullScreenStretch) { fullScreenStretch = it } else null,
        rows.shared(LiveSettings.K_SIDE_BARS, "Beside the picture", "What fills the empty sides.", SIDE_BARS, s, s.sideBarMode,
            SharedDefaults.sideBars(ctx)) { sideBarMode = it },
    )

    private fun sharper(): List<Setting> {
        if (!MetalFxProbe.hasRun(dataDir)) return listOfNotNull(
            rows.choice("spatial", "Enlarge the picture with", "Sharper when the resolution is below the screen's.",
                listOf(Option("${LiveSettings.SPATIAL_OFF}", "Nothing"), Option("${LiveSettings.SPATIAL_FSR1}", "AMD FSR 1"),
                    Option("${LiveSettings.SPATIAL_SGSR1}", "Snapdragon GSR 1", "Lighter")), s.spatialUpscaler) { spatialUpscaler = it },
            if (s.spatialUpscaler == LiveSettings.SPATIAL_OFF) null
            else rows.range("spatial_sharpness", "Sharpness", "", 0, 100, 5, s.spatialSharpness, " %") { spatialSharpness = it },
        )
        // The game has used MetalFX: what does that work here can be chosen.
        val now = MtlfxUpscaler.inUse(s.mtlfxUpscaler)
        val lite = MtlfxUpscaler.isLite(now)
        return listOfNotNull(
            rows.choice("mtlfx_upscaler", "MetalFX is done by", "Counts while MetalFX is on in the game's own picture settings.", listOf(
                Option("${MtlfxUpscaler.FSR3}", "AMD FSR 3.1", "Good picture"), Option("${MtlfxUpscaler.SGSR2}", "Snapdragon GSR 2", "Lighter"),
                Option("${MtlfxUpscaler.FSR4_LITE}", "AMD FSR 4 Lite", "Steadiest picture, most work. For recent Snapdragon phones"),
                Option("${MtlfxUpscaler.OFF}", "Nothing", "Only enlarged: soft, and the least work")), if (lite) MtlfxUpscaler.FSR4_LITE else now) {
                if (it != MtlfxUpscaler.FSR4_LITE || !MtlfxUpscaler.isLite(mtlfxUpscaler)) mtlfxUpscaler = it
            },
            if (lite && Components.npuPack(ctx) != null) rows.toggle("fsr4_npu", "Use the phone's AI processor",
                "More frames per second, but the picture comes one frame later.", now == MtlfxUpscaler.FSR4_LITE_NPU) {
                mtlfxUpscaler = if (it) MtlfxUpscaler.FSR4_LITE_NPU else MtlfxUpscaler.FSR4_LITE
            } else null,
            if (now == MtlfxUpscaler.FSR3) rows.range("fsr_sharpness", "Sharpness", "", 0, 100, 5, s.fsrSharpness, " %") { fsrSharpness = it } else null,
        )
    }

    private fun frameGeneration(): List<Setting> {
        val ran = MetalFxProbe.hasRun(dataDir)
        val lsfg = LiveSettings.effectiveFgEngine(s.fgEngine, ran) == LiveSettings.FG_ENGINE_LSFG
        val missing = lsfg && !Components.lsfgDll(ctx).isFile
        return listOfNotNull(
            rows.choice("frame_gen", "Frames added between the game's", if (missing) "Needs the file Lossless.dll: add it in Settings, under Performance."
                else "Smoother, with a little more delay.", if (lsfg) listOf(Option("0", "Off"), Option("2", "×2"), Option("3", "×3"))
                else listOf(Option("0", "Off"), Option("2", "On")), if (!lsfg && s.frameGen != 0) 2 else s.frameGen) {
                frameGen = it
                if (it != 0 && lsfg) lsfgMultiplier = it
            },
            if (ran) rows.choice("fg_engine", "Made by", "", listOf(Option("${LiveSettings.FG_ENGINE_LSFG}", "Lossless Scaling", "Needs your own Lossless.dll"),
                Option("${LiveSettings.FG_ENGINE_FSR}", "AMD FSR 3.1", "Built in. Works while the game uses MetalFX")), s.fgEngine) {
                fgEngine = it
                if (frameGen != 0) frameGen = if (it == LiveSettings.FG_ENGINE_FSR) 2 else lsfgMultiplier
            } else null,
            if (lsfg && s.frameGen != 0) rows.choice("fg_flow", "Accuracy of the added frames", "Lower is faster.",
                LiveSettings.FG_FLOW_VALUES.map { Option("$it", "$it %") }, s.fgFlow) { fgFlow = it } else null,
            if (lsfg && s.frameGen != 0) rows.toggle("fg_performance", "Fast mode", "Less work, a little less exact.", s.fgPerformance) { fgPerformance = it }
            else null,
            if (hasOwnFrameGeneration()) rows.choice("game_fg_engine", "The game's own frame generation is done by",
                "Counts while frame generation is on in the game's own settings.",
                LiveSettings.GAME_FG_CHOICES.zip(listOf("MetalFX", "Camera movement only", "Lossless Scaling", "AMD FSR 3.1")) { v, l -> Option("$v", l) },
                LiveSettings.GAME_FG_CHOICES[LiveSettings.gameFgIndex(s.gameFgEngine)]) { gameFgEngine = it } else null,
        )
    }

    /** What the game's files say about MetalFX. Reading them takes a while the first time: the row then comes with the next visit. */
    private fun hasOwnFrameGeneration(): Boolean {
        if (GameProfiles.hasGameFrameGeneration(e.profileId)) return true
        val cache = File(dataDir, "metalfx.txt")
        MetalFxProbe.cached(cache)?.let { return it.frameInterpolation }
        if (!e.isNet) thread(isDaemon = true, name = "mac-metalfx") { runCatching { MetalFxProbe.forGame(File(e.appDir), cache) } }
        return false
    }

    private fun detail(): List<Setting> {
        val ram = MacPrefs.deviceRamMb
        val profile = GameProfiles.hasMemoryProfile(e.bundleId)
        val byItself = GameProfiles.textureSideByItself(e.bundleId, ram)
        return listOfNotNull(
            rows.pref("texture_max_side", "Texture quality", "Lower it if the game closes by itself or runs out of memory. From the next start.",
                listOf(Option("", "Automatic", if (byItself > 0) "Up to $byItself pixels for this game" else "Full"), Option("0", "Full"),
                    Option("1024", "High", "Up to 1024 pixels"), Option("512", "Medium", "Up to 512 pixels"), Option("256", "Low", "Up to 256 pixels")),
                MacPrefs.textureSide(p)?.toString() ?: "") {
                if (it.isEmpty()) remove(LogStorage.KEY_TEXTURE_MAX) else putInt(LogStorage.KEY_TEXTURE_MAX, it.toInt())
            },
            if (profile) rows.prefToggle("sparse_heaps", "Take memory only where it is used", "This game reserves more than it needs. Turn it off if the picture " +
                "has errors or the game hangs. Needs a Turnip driver.", MacPrefs.sparseHeaps(p) ?: GameProfiles.sparseHeapsByItself(e.bundleId, ram)) {
                putBoolean(LogStorage.KEY_SPARSE_HEAPS, it)
            } else null,
            if (unreal5()) rows.toggle("nanite_off", "Simpler models", "Draws without Nanite: faster, with coarser edges. Also worth a try when the picture stays " +
                "black. From the next start.", s.naniteOff) { naniteOff = it } else null,
            rows.toggle("hdr_output", "HDR", "When the game and the phone's screen can do it. Turn it off if the colours look grey.", s.hdrOutput) { hdrOutput = it },
        )
    }

    private fun unreal5() = e.engine == "UE5" || e.engine.startsWith("UE 5")

    private fun overlay(): List<Setting> {
        val shared = if (SharedDefaults.overlay(ctx)) LiveSettings.HUD_FPS else LiveSettings.HUD_OFF
        return listOf(rows.shared(LiveSettings.K_HUD_MODE, "Show", "Frames per second, heat and more.",
            listOf(Option("0", "Nothing"), Option("1", "One line"), Option("2", "Everything")), s, s.hudMode, shared) { hudMode = it }) +
            if (s.hudMode == LiveSettings.HUD_OFF) emptyList() else listOf(
                rows.choice("hud_pos", "Place", "", GameHud.POSITION_LABELS.mapIndexed { i, l -> Option("$i", l) }, s.hudPos) { hudPos = it },
                rows.choice("hud_scale", "Size", "", LiveSettings.HUD_SCALES.zip(LiveSettings.HUD_SCALE_LABELS) { v, l -> Option("$v", l) }, s.hudScale) { hudScale = it },
                rows.range("hud_opacity", "Background", "How dark it is behind the numbers.", 20, 100, 5, s.hudOpacity, " %") { hudOpacity = it },
            )
    }

    // ---- performance ----

    private fun speed(): List<Setting> = listOfNotNull(
        rows.choice("fps_limit", "Highest frame rate", "A steady lower number feels smoother and keeps the phone cooler.",
            listOf(Option("0", "No limit")) + listOf(20, 25, 30, 35, 40, 45, 50, 55, 60, 70, 80, 90, 100, 120).map { Option("$it", "$it per second") },
            s.fpsLimit) { fpsLimit = it },
        rows.shared(LiveSettings.K_SCREEN_RATE, "Screen refresh rate", "What the game is told about the screen.",
            listOf(Option("${LiveSettings.SCREEN_RATE_PANEL}", "The phone's highest"), Option("${LiveSettings.SCREEN_RATE_60}", "60 Hz")), s, s.screenRate,
            if (SharedDefaults.maxRefresh(ctx)) LiveSettings.SCREEN_RATE_PANEL else LiveSettings.SCREEN_RATE_60) { screenRate = it },
        rows.toggle("low_latency", "Quicker response", "Costs a few frames per second when the GPU is the limit.", s.lowLatency) { lowLatency = it },
        if (File("/dev/kgsl-3d0").exists()) rows.choice("gpu_turbo", "GPU boost", "Faster and hotter: a hot phone slows down sooner.", listOf(
            Option("${LiveSettings.TURBO_OFF}", "Off"), Option("${LiveSettings.TURBO_MAX_CLOCK}", "Highest clock", "While the game shows frames"),
            Option("${LiveSettings.TURBO_KEEP_AWAKE}", "Never sleep", "The GPU stays awake all the time")), s.gpuTurbo) { gpuTurbo = it } else null,
    )

    private fun heat(): List<Setting> = listOf(
        rows.toggle("thermal_guard", "Slow down before overheating", "30 frames per second while the phone is about to get too hot.", s.thermalGuard) { thermalGuard = it },
        rows.choice("adpf", "Let Android adjust the processor", "Android learns how much the game needs and saves the rest.", listOf(
            Option("${LiveSettings.ADPF_OFF}", "Off"), Option("${LiveSettings.ADPF_ON}", "On"), Option("${LiveSettings.ADPF_EFFICIENT}", "On, and save power")),
            s.adpf) { adpf = it },
    )

    private fun driver(): Setting {
        val drivers = DriverStore.list(ctx)
        val default = MacPrefs.defaultDriver(ctx).let { id -> drivers.firstOrNull { it.id == id }?.name ?: PHONE }
        return rows.pref("vk_driver", "GPU driver", "Try another one if the picture is wrong or the game closes. From the next start.",
            listOf(Option("*", "Same as Allulator's setting", default), Option(GpuDrivers.SYSTEM, PHONE)) + drivers.map { Option(it.id, it.name, it.driverVersion) },
            when (val own = MacPrefs.ownDriver(ctx, e.id)) { null -> "*"; "" -> GpuDrivers.SYSTEM; else -> own }) {
            when (it) {
                "*" -> remove(LogStorage.KEY_VK_DRIVER)
                GpuDrivers.SYSTEM -> putString(LogStorage.KEY_VK_DRIVER, DriverStore.SYSTEM_ID)
                else -> putString(LogStorage.KEY_VK_DRIVER, it)
            }
        }
    }

    private fun shaders(): List<Setting> {
        val cache = File(dataDir, "shader_cache")
        val states = File(cache, "pso_library")
        val all = MacFiles.size(cache)
        val compiled = all - MacFiles.size(states)
        val faults = faultFiles(cache)
        fun clear(whole: Boolean) = work {
            val ok = if (whole) cache.deleteRecursively()
                else cache.listFiles().orEmpty().filter { it.name != "pso_library" && it.name != "hot_pipelines.txt" }.map { it.deleteRecursively() }.all { it }
            if (ok) TaskResult.done("Cleared") else TaskResult.failed("Some files could not be deleted.")
        }
        return listOfNotNull(
            rows.choice("startup_build", "Prepare before the game starts", "What was drawn before is made ready, so it does not stutter.", listOf(
                Option("${LiveSettings.START_LEAST}", "As little as possible", "Fastest start"),
                Option("${LiveSettings.START_EFFECTS}", "Also fire, smoke and sparks"),
                Option("${LiveSettings.START_REST_IN_GAME}", "The rest while you play", "Recommended"),
                Option("${LiveSettings.START_ALL}", "Everything", "Longest start after an update")), s.startupBuild) { startupBuild = it },
            rows.choice("compile_mode", "How hard it works on that", "Slower keeps the phone cooler.", listOf(Option("${LiveSettings.COMPILE_FAST}", "Fast"),
                Option("${LiveSettings.COMPILE_BALANCED}", "Balanced"), Option("${LiveSettings.COMPILE_QUIET}", "Cool")), s.compileMode) { compileMode = it },
            if (unreal5()) rows.toggle("pso_precache_off", "Skip the game's own preparation", "Much shorter loading and less memory, but new things may appear a moment late. " +
                "From the next start.", s.psoPrecacheOff) { psoPrecacheOff = it } else null,
            if (states.isDirectory) Setting.Action("compile_now", "Prepare now", "Does that work without starting the game.") { a -> compile(a) } else null,
            if (compiled > 0) Setting.Task("clear_shaders", "Clear prepared shaders", "Worth a try when the picture is wrong. They are made again at the next start.",
                sizeText(compiled), confirm = "Clear ${sizeText(compiled)} of prepared shaders? The next start takes longer.", run = clear(false)) else null,
            if (all > 0) Setting.Task("clear_shaders_all", "Clear everything about shaders", "Also forgets what the game has drawn: it may stutter again for a while.",
                sizeText(all), danger = true, confirm = "Clear all ${sizeText(all)}? The game may stutter again until it has drawn everything once more.", run = clear(true)) else null,
            if (faults.isNotEmpty()) Setting.Task("gpu_faults", "Bring back switched-off effects", "Some effects were turned off because the GPU failed on them, so the " +
                "picture may be incomplete.", run = work {
                    if (faults.map { it.delete() || !it.exists() }.all { it }) TaskResult.done("They are back from the next start") else TaskResult.failed("The list could not be deleted.")
                }) else null,
        )
    }

    private fun faultFiles(cache: File): List<File> =
        cache.listFiles { f -> f.isDirectory && f.name.matches(Regex("v\\d+")) }.orEmpty().map { File(it, "gpu_faults.txt") }.filter { it.isFile && it.length() > 0 }

    /** A run that only prepares the shaders. */
    private fun compile(a: Activity) {
        val app = a.applicationContext
        thread(name = "mac-compile") {
            val launch = MacBridge.withGame(app, e.id) { MacLaunch.play(app, it, warmup = true) }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                when (launch) {
                    is Launch.Start -> launch.run.run(a)
                    is Launch.Blocked -> Toast.makeText(a, launch.reason, Toast.LENGTH_LONG).show()
                    else -> Unit
                }
            }
        }
    }

    private fun processor(): List<Setting> = listOf(
        Setting.Page("cores", "Processor cores", "Which cores the game may use. All is best for almost every game.",
            if (s.cpuMask == 0L) "All" else "${java.lang.Long.bitCount(s.cpuMask)} of ${LiveSettings.CPU_COUNT}",
            rows.page { cores() }),
        rows.choice("game_ram", "Memory the game sees", "Less makes some games choose smaller textures. From the next start.",
            MacPrefs.ramOptions().map { if (it == 0) Option("0", "What the phone has") else Option("$it", "${it / 1024} GB") }, MacPrefs.gameRamMb(s)) { gameRamMb = it },
    )

    private fun cores(): List<SettingsSection> = listOf(SettingsSection(Topic.PERFORMANCE, "Processor cores", (0 until LiveSettings.CPU_COUNT).map { i ->
        val mhz = LiveSettings.coreMaxMhz(i)
        rows.toggle("core$i", "Core ${i + 1}", if (mhz > 0) String.format(Locale.US, "%.1f GHz", mhz / 1000.0) else "", s.coreEnabled(i)) {
            if (coreEnabled(i) != it) toggleCore(i)
        }
    }, "One core always stays on."))

    // ---- controls ----

    private fun touch(): List<Setting> {
        val layouts = ControlStore.load(ctx)
        val now = layouts.selected
        return listOfNotNull(
            rows.toggle("pad_enabled", "Show touch controls", "", s.padEnabled) { padEnabled = it },
            Setting.Choice("layout", "Layout", "Buttons are moved and changed inside the game: tap the gear there.",
                layouts.profiles.map { Option(it.id, it.name, if (it.type == ControlProfile.Type.KBM) "Mouse and keyboard" else "Controller") }, now.id) { id ->
                changeLayouts { select(id) }
            },
            Setting.Page("layouts", "Copy, share or reset a layout", "", "", rows.page { layoutPage() }),
            rows.range("pad_scale", "Size of the buttons", "", LiveSettings.PAD_SCALE_MIN, LiveSettings.PAD_SCALE_MAX, 5, s.padScale, " %") { padScale = it },
            rows.range("pad_opacity", "How visible they are", "", 20, 100, 5, s.padOpacity, " %") { padOpacity = it },
            rows.choice("pad_autohide", "Fade out when not used", "", LiveSettings.AUTO_HIDE_SECONDS.map { Option("$it", if (it == 0) "Never" else "After $it seconds") },
                s.padAutoHideSec) { padAutoHideSec = it },
            rows.choice("pad_haptics", "Vibrate on touch", "", listOf(Option("0", "Off"), Option("1", "Light"), Option("2", "Strong")), s.padHaptics) { padHaptics = it },
        )
    }

    private fun <T> changeLayouts(change: ControlProfiles.() -> T): T? = MacBridge.withGame(ctx, e.id) {
        val all = ControlStore.load(ctx)
        all.change().also { ControlStore.save(ctx, all) }
    }

    private fun layoutPage(): List<SettingsSection> {
        val layouts = ControlStore.load(ctx)
        val now = layouts.selected
        fun name(typed: String) = typed.trim().take(40)
        return listOf(SettingsSection(Topic.CONTROLS, now.name, listOfNotNull(
            Setting.Task("layout_copy", "Make a copy", "A new layout to change as you like.", input = "Name of the copy", inputValue = "${now.name} 2") { _, input, _ ->
                val typed = name(input.text)
                if (typed.isEmpty()) TaskResult.failed("Type a name.")
                else { changeLayouts { select(duplicate(selected, typed).id) }; TaskResult.done("Copied") }
            },
            Setting.Task("layout_reset", "Reset", "Back to how it was at first.", danger = true, confirm = "Undo every change to ${now.name}?", run = { _, _, _ ->
                changeLayouts { reset(selected) }
                TaskResult.done("Reset")
            }),
            if (layouts.isBuiltIn(now)) null else Setting.Task("layout_delete", "Delete", "", danger = true, confirm = "Delete ${now.name}?", run = { _, _, _ ->
                changeLayouts { remove(now.id) }
                TaskResult.done("Deleted")
            }),
            Setting.Task("layout_export", "Save to a file", "To use it in another game or give it to someone.", pick = FilePick("Pick a folder for the file", true)) { _, input, _ ->
                val dir = input.path?.let { File(it) }
                if (dir == null) TaskResult.failed("Pick a folder.")
                else {
                    val f = MacFiles.free(dir, now.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "Layout" }, ".json")
                    if (runCatching { f.writeText(layouts.exportText(now)) }.isSuccess) TaskResult.done("Saved as ${f.name}") else TaskResult.failed("The file could not be written there.")
                }
            },
            Setting.Task("layout_import", "Add from a file", "", pick = FilePick("Pick a layout file", false, listOf(".json", ".txt"))) { _, input, _ ->
                val f = input.path?.let { File(it) }
                val text = if (f != null && f.length() < 4L shl 20) runCatching { f.readText() }.getOrNull() else null
                val added = text?.let { t -> changeLayouts { importText(t).also { l -> l.firstOrNull()?.let { select(it.id) } } } }.orEmpty()
                if (added.isEmpty()) TaskResult.failed("There is no layout for Mac games in this file.") else TaskResult.done("Added ${added.first().name}")
            },
        ), "This is the layout the game uses now."))
    }

    private fun mouse(): List<Setting> = listOfNotNull(
        rows.range("look_sens", "Camera speed", "Swiping with the mouse and keyboard layout.", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.lookSens, " %") { lookSens = it },
        rows.choice("pointer_mouse", "The game's pointer", "", listOf(Option("false", "Goes where you touch"), Option("true", "Moved like on a touchpad")),
            "${s.pointerMouse}") { pointerMouse = it == "true" },
        if (s.pointerMouse) rows.range("pointer_speed", "Pointer speed", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.pointerSpeed, " %") { pointerSpeed = it } else null,
        rows.range("mouse_speed", "Speed of a connected mouse", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.mouseSpeed, " %") { mouseSpeed = it },
    )

    private fun gyro(): List<Setting> = listOf(rows.choice("gyro_mode", "Aim by moving the phone", "", listOf(Option("0", "Off"),
        Option("1", "While a button marked for it is held"), Option("2", "Always")), s.gyroMode) { gyroMode = it }) +
        if (s.gyroMode == 0) emptyList() else listOf(
            rows.range("gyro_sens", "Speed", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10, s.gyroSens, " %") { gyroSens = it },
            rows.toggle("gyro_invert_x", "Turn left and right around", "", s.gyroInvertX) { gyroInvertX = it },
            rows.toggle("gyro_invert_y", "Turn up and down around", "", s.gyroInvertY) { gyroInvertY = it },
        )

    private fun controller(): List<Setting> = listOfNotNull(
        rows.choice("pad_mode", "A controller works as", "", listOf(Option(PadMode.AUTO.name, "Automatic", "A mouse and keyboard when the game knows no controllers"),
            Option(PadMode.GAMEPAD.name, "A controller"), Option(PadMode.MOUSE.name, "A mouse and keyboard")), s.padMode.name) { padMode = PadMode.named(it) },
        if (s.padMode == PadMode.GAMEPAD) null else rows.choice("pad_scheme", "As a keyboard, the left stick", "", listOf(Option(PadScheme.WASD.name, "Presses W, A, S and D"),
            Option(PadScheme.WALK.name, "Walks where it points"), Option(PadScheme.MAP.name, "Moves the map with the arrow keys")), s.padMap.scheme.name) {
            padMap.scheme = PadScheme.named(it, padMap.scheme)
        },
        if (s.padMode == PadMode.GAMEPAD) null else rows.range("pad_mouse_speed", "As a mouse, speed of the right stick", "", LiveSettings.LOOK_SENS_MIN, LiveSettings.LOOK_SENS_MAX, 10,
            s.padMouseSpeed, " %") { padMouseSpeed = it },
        if (GameProfiles.hasOwnGamepadSwitch(e.profileId)) rows.toggle("own_gamepad", "The game's own controller support", "The Mac version has it but does not offer it. This " +
            "changes the running game, and the game is online: use it at your own risk.", s.ownGamepad) { ownGamepad = it } else null,
    )

    // ---- files and start ----

    private fun files(): List<Setting> {
        val scan = LogCleanup.scan(ctx, e, GameRemoval.gameRunning(ctx))
        val all = GameLibrary.load(ctx)
        val parts = GameLibrary.partsOf(all).values.count { it == e.id }
        return listOfNotNull(
            Setting.Info("folder", "Folder of the game", e.dataRoot),
            if (scan.items.isEmpty()) null else MacFiles.logsTask("Delete this game's logs", "What the game wrote down for finding errors.", scan) {
                LogCleanup.scan(it, e, GameRemoval.gameRunning(it))
            },
            if (parts == 0) null else Setting.Toggle("show_parts", "Show its other programs", "This game brings $parts more. They get tiles of their own.",
                GameLibrary.showsParts(ctx, e.id)) { GameLibrary.setShowsParts(ctx, e.id, it) },
        )
    }

    private fun starting(): List<Setting> {
        val targets = runCatching { MacBundles.launchTargets(File(e.appDir), File(e.exePath)) }.getOrDefault(emptyList())
        val java = File(contents, "Java").isDirectory || File(contents, "PlugIns").listFiles().orEmpty().any { File(it, "Contents/Home").isDirectory }
        val preset = GameProfiles.javaOptionsByItself(e.bundleId, MacPrefs.deviceRamMb)
        return listOfNotNull(
            if (targets.size < 2) null else rows.pref("launch_target", "What to start", "",
                listOf(Option("", "Ask every time")) + targets.map { Option(it.file.absolutePath, MacLaunch.label(it)) },
                (p.getString(MacPrefs.LAUNCH_TARGET, "") ?: "").takeIf { t -> targets.any { it.file.absolutePath == t } } ?: "") {
                if (it.isEmpty()) remove(MacPrefs.LAUNCH_TARGET) else putString(MacPrefs.LAUNCH_TARGET, it)
            },
            rows.text("launch_options", "Launch options", "For example -windowed. Put a value with spaces in quotes.", LogStorage.KEY_LAUNCH_OPTIONS, p, true),
            if (java) rows.text("java_options", "Java options", if (preset.isEmpty()) "For example -Xmx2g. Clear this if the game stops starting."
                else "The game already gets $preset. What you type here wins.", LogStorage.KEY_JAVA_OPTIONS, p, true) else null,
            if (MacPrefs.isAppStoreGame(e, p)) Setting.Task("mac_address", "Address of your Mac", "A game from the App Store only runs with the network address of the Mac it was " +
                "downloaded on. On the Mac: System Settings, Wi-Fi or Ethernet, Details, Hardware.", MacPrefs.macAddress(ctx, p), input = "Address, like a4:83:e7:12:34:56",
                inputValue = MacPrefs.macAddress(ctx, p)) { c, input, _ -> setMacAddress(c, input.text.trim()) } else null,
            if (hasDiscord()) rows.prefToggle("discord_stub", "Turn off the game's Discord link", "It does not work on a phone and can make the game close.",
                p.getBoolean(LogStorage.KEY_DISCORD_STUB, true)) { putBoolean(LogStorage.KEY_DISCORD_STUB, it) } else null,
        )
    }

    private fun setMacAddress(c: Context, typed: String): TaskResult {
        if (typed.isNotEmpty() && !MacPrefs.isMacAddress(typed)) return TaskResult.failed("That is not an address. It has 12 digits and letters from A to F, like a4:83:e7:12:34:56.")
        p.edit().putString(LogStorage.KEY_MAC_ADDRESS, typed).apply()
        // The same Mac for the next game from there; cleared here means none anywhere, or the old one would come back.
        c.getSharedPreferences(LogStorage.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(LogStorage.KEY_LAST_MAC_ADDRESS, typed).apply()
        return TaskResult.done()
    }

    private fun hasDiscord() = listOf("MacOS", "Frameworks").any { d ->
        File(contents, d).list().orEmpty().any { it.contains("discord", true) && it.endsWith(".dylib", true) }
    }

    companion object {
        const val PHONE = "The phone's own driver"
        val SIDE_BARS = listOf(Option("0", "Black"), Option("1", "Pattern"), Option("2", "Button guide"), Option("3", "Live numbers", "Speed, heat and battery"))

        /** Work on files the running game may have open. */
        fun work(run: (Context) -> TaskResult) = com.allulator.core.TaskRun { c, _, _ ->
            if (GameRemoval.gameRunning(c)) TaskResult.failed("Quit the running game first.") else run(c)
        }
    }
}
