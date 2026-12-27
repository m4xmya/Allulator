package com.K1rAQu.Machlator

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import com.allulator.core.GameMenuSource
import com.allulator.core.Pads
import com.allulator.core.Sections
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * The menu of a running Mac game: everything [OverlayModel] lists, as the rows of the game's settings page ([MacRows]) over the settings
 * that are in use. What a change sets off is in [told]; what only the game's window can do is behind [Window].
 */
internal class MacMenu(private val activity: Activity, private val live: LiveSettings, private val facts: OverlayFacts, private val window: Window) : GameMenuSource() {
    /** The game's window ([GameActivity]). */
    interface Window {
        var paused: Boolean
        fun shown(open: Boolean)
        fun leave()
        fun status(): List<String>
        val layouts: ControlProfiles
        /** Closes the menu and opens the editor of the touch buttons. */
        fun editLayout()
        fun aspect(mode: Int)
        fun sideBars(mode: Int)
        fun upscaler()
        /** The touch buttons, a controller, the mouse or the gyroscope work in another way now. */
        fun controls()
        fun numbers()
        /** Whether the game has to be told that it is left. */
        fun focus()
        val recording: Boolean
        fun record(on: Boolean)
        fun askForMicrophone()
        /** Closes the menu and has the next picture written to the log. */
        fun probe()
        fun say(text: String)
    }

    private val rows: SettingRows = object : SettingRows(activity, GameLibrary.current?.id ?: "") {
        override fun live(key: String, change: LiveSettings.() -> Unit) = onMain {
            live.change()
            changedMs = SystemClock.uptimeMillis()
            try { told(key) } finally { live.save(ctx) }
        }
        override fun layouts() = window.layouts
        override fun <T> changeLayouts(change: ControlProfiles.() -> T): T? = onMain {
            window.layouts.change().also { ControlStore.save(ctx, window.layouts); window.controls() }
        }
        override fun editLayout(a: Activity) = window.editLayout()
        override fun livePage(read: MacRows.() -> List<SettingsSection>) = Sections { now().read() }
    }

    /** A task works on another thread, and all of this belongs to the window. */
    private fun <T> onMain(work: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return work()
        val task = FutureTask(work)
        activity.runOnUiThread(task)
        return try { task.get() } catch (e: ExecutionException) { throw e.cause ?: e }
    }

    /** The rows as things stand. */
    private fun now(): MacRows {
        val run = Run(facts.warmupRun, facts.launchedAspect, enlarges(), facts.mfxNamed, MachlatorJni.nativeGameReadsControllers(), KeyboardMouse.mousePresent(),
            upscalerTrouble(), framesTrouble())
        return MacRows(activity, rows, live, Found(facts.profileId, facts.mfxUpscaler, { facts.mfxFrameGen }, facts.frameGenLaunched, boost = true,
            npu = facts.npu, nfru = facts.nfruReady, run = run))
    }

    // ---- the menu ----

    override val title: String get() = facts.gameName.ifEmpty { "Mac game" }
    override fun status(): List<String> = window.status()
    override val paused: Boolean get() = window.paused
    override fun pause(on: Boolean) { window.paused = on }
    override fun shown(open: Boolean) = window.shown(open)
    override fun leave() = window.leave()
    override val leaveNote: String get() = if (facts.warmupRun) "The shaders that are ready by now are kept."
        else "The game gets a few seconds to save. What it does not save by itself is lost."

    override fun sections(): List<SettingsSection> {
        val r = now()
        val here = if (facts.warmupRun) emptyList() else listOf(SettingsSection(Topic.PICTURE, "Recording a video", listOf(record()) + r.video(),
            if (live.hdrOutput) "While the game shows HDR, nothing can be recorded: turn HDR off first." else ""))
        return listOf(
            SettingsSection(Topic.PICTURE, "Numbers over the game", r.numbers()),
            SettingsSection(Topic.PICTURE, "Graphics", r.gamePicture()),
            SettingsSection(Topic.PICTURE, "Sharper picture", r.sharper()),
            SettingsSection(Topic.PICTURE, "Frame generation", r.frameGeneration()),
            SettingsSection(Topic.PICTURE, "Screen", r.shape() + r.hdr()),
        ) + here + listOf(
            SettingsSection(Topic.PERFORMANCE, "Speed", r.speed()),
            SettingsSection(Topic.PERFORMANCE, "Heat and battery", r.heat()),
            SettingsSection(Topic.PERFORMANCE, "Processor", listOf(r.cores())),
            SettingsSection(Topic.CONTROLS, "Touch controls", r.touch()),
            SettingsSection(Topic.CONTROLS, "Controller in every game", Pads.settings(activity)),
            SettingsSection(Topic.CONTROLS, "Controller in this game", r.controller()),
            SettingsSection(Topic.CONTROLS, "Mouse and camera", r.mouse()),
            SettingsSection(Topic.CONTROLS, "Gyroscope", r.gyro()),
            SettingsSection(Topic.SYSTEM, "", listOf(r.pauseWithMenu())),
            SettingsSection(Topic.ADVANCED, "Details", listOfNotNull(r.unlockRefresh(), r.fsr(), r.hudPipelines())),
            SettingsSection(Topic.ADVANCED, "For finding errors", listOfNotNull(
                if (facts.debugMode) r.waitForShaders() else null,
                if (!facts.debugMode) null else Setting.Action("frame_probe", "Write one picture to the log",
                    "For a black or broken picture. The menu closes, and the game stutters for a few seconds.") { window.probe() },
                Setting.Page("log_tail", "Log: the last lines", "", "", Sections { log() }),
                Setting.Page("run_info", "This run", "", "", Sections { thisRun() }),
            )),
        )
    }

    private fun record(): Setting = Setting.Toggle("record", "Record video", if (window.recording) "It is being recorded."
        else "Without the touch buttons and this menu.", window.recording) { window.record(it) }

    // ---- what a change sets off ----

    /** The boost the GPU has taken. */
    private var boost = live.gpuTurbo

    /** The setting of the row [key] has changed. */
    private fun told(key: String) {
        val s = live
        when (key) {
            "aspect_mode" -> window.aspect(s.aspectMode)
            "stretch" -> MachlatorJni.nativeSetScreenFill(ScreenShape.fill(s.aspectMode, s.fullScreenStretch))
            LiveSettings.K_SIDE_BARS -> window.sideBars(s.sideBarMode)
            "mtlfx_upscaler", "fsr4_npu" -> MachlatorJni.nativeSetMtlfxUpscaler(s.mtlfxUpscaler)
            "fsr_quality", "fsr_sharpness", "fsr_device_filter", "fsr_half_flow" -> MachlatorJni.nativeSetFsr3Options(s.fsrSharpness, s.fsrDeviceFilter, s.fsrHalfFlow, s.fsrQuality)
            "spatial", "spatial_sharpness" -> window.upscaler()
            "frame_gen", "fg_engine", "fg_flow", "fg_performance", "fsr_hudless", "fsr_hud_mask" -> {
                MachlatorJni.nativeSetFrameGenEngine(LiveSettings.effectiveFgEngine(s.fgEngine, facts.mfxUpscaler))
                MachlatorJni.nativeSetFrameGen(s.frameGen, s.fgFlow, s.fgPerformance)
                MachlatorJni.nativeSetFsrUiFix(s.fsrUiHudless, s.fsrHudMask)
            }
            "fg_repair" -> MachlatorJni.nativeSetFrameGenRepair(s.fgRepair)
            "game_fg_engine" -> MachlatorJni.nativeSetGameFg(s.gameFgEngine)
            "hdr_output" -> MachlatorJni.nativeSetHdrOutput(s.hdrOutput && !facts.warmupRun)
            "record_mic" -> if (s.recordMic) window.askForMicrophone()
            "fps_limit" -> MachlatorJni.nativeSetFpsLimit(s.fpsLimit)
            "low_latency" -> MachlatorJni.nativeSetLowLatency(s.lowLatency)
            "unlock_refresh" -> MachlatorJni.nativeSetPresentUnlocked(s.unlockRefresh)
            "gpu_turbo" -> {
                val taken = MachlatorJni.nativeSetGpuTurbo(s.gpuTurbo)
                // A refused "never sleep" leaves what was there, a refused "highest clock" leaves nothing (gpu_turbo.cpp).
                if (!taken) s.gpuTurbo = if (s.gpuTurbo == LiveSettings.TURBO_MAX_CLOCK) LiveSettings.TURBO_OFF else boost
                boost = s.gpuTurbo
                require(taken) { "This phone does not allow it." }
            }
            // The run that prepares the shaders never has the guard.
            "thermal_guard" -> MachlatorJni.nativeSetThermalGuard(s.thermalGuard && !facts.warmupRun)
            "adpf" -> MachlatorJni.nativeSetAdpf(s.adpf)
            "overlay_pause" -> window.focus()
            "wait_for_shaders" -> MachlatorJni.nativeSetPipelinesNoWait(!s.waitForShaders)
            "own_gamepad" -> {
                val taken = MachlatorJni.nativeSetGameGamepad(s.ownGamepad)
                val wanted = s.ownGamepad
                s.ownGamepad = wanted && taken
                window.controls()
                require(taken || !wanted) { MacRows.OWN_PAD_REFUSED }
                if (wanted) window.say("Press any button of the controller in the game.")
            }
            "gfx_population" -> if (!GameGraphics.applyPopulation(s.population)) window.say(LATER)
            else -> when {
                key.startsWith("core") -> if (MachlatorJni.nativeSetCpuAffinity(s.effectiveCpuMask()) > 0) window.say("The phone did not allow this for a part of the game.")
                key.startsWith("gfx_") -> graphics(GameGraphics.groupsFor(facts.profileId).filter { key == "gfx_preset" || key == "gfx_${it.id}" })
                key.startsWith("hud_") -> window.numbers()
                key.startsWith("record_") || key == LiveSettings.K_SCREEN_RATE -> Unit   // read when they are needed
                else -> window.controls()
            }
        }
    }

    private fun graphics(groups: List<GameGraphics.Group>) {
        val missing = groups.map { GameGraphics.apply(it, live.gfxLevel(it)) }
        if (missing.any { it < 0 }) window.say(LATER) else if (missing.any { it > 0 }) window.say("The game did not take all of it.")
    }

    // ---- what works now ----

    /** The picture is enlarged to the screen with its own shape kept: is there room? */
    private fun enlarges(): Boolean {
        val b = activity.windowManager.currentWindowMetrics.bounds
        return facts.renderWidth < maxOf(b.width(), b.height()) - 1 && facts.renderHeight < minOf(b.width(), b.height()) - 1
    }

    private var changedMs = -SETTLES_MS
    /** What the game says about its last pictures is not about the new choice yet. */
    private val settling get() = SystemClock.uptimeMillis() - changedMs < SETTLES_MS

    private val upscaling = IntArray(9)
    private val lite = IntArray(3)

    private fun name(upscaler: Int) = when (upscaler) {
        MtlfxUpscaler.SGSR2 -> "Snapdragon GSR 2"
        MtlfxUpscaler.FSR3 -> "AMD FSR 3.1"
        MtlfxUpscaler.FSR4_LITE, MtlfxUpscaler.FSR4_LITE_NPU -> "AMD FSR 4 Lite"
        else -> "a simple one"
    }

    private fun upscalerTrouble(): String {
        val wanted = live.upscalerInUse()
        MachlatorJni.nativeGetMtlfxState(upscaling)
        if (!facts.mfxUpscaler || settling || upscaling[0] == 0 || wanted == MtlfxUpscaler.OFF) return ""
        if (MtlfxUpscaler.isLite(wanted)) {
            MachlatorJni.nativeGetFsr4Lite(lite)
            return when (lite[0]) {
                MtlfxUpscaler.LITE_FAILED -> "AMD FSR 4 Lite does not work here: AMD FSR 3.1 does it instead."
                MtlfxUpscaler.LITE_BUILDING -> "AMD FSR 4 Lite is being prepared: AMD FSR 3.1 does it meanwhile."
                else -> ""
            }
        }
        return if (upscaling[1] == wanted) "" else "${name(wanted)} does not work here: ${name(upscaling[1])} does it instead."
    }

    private fun framesTrouble(): String = when {
        settling -> ""
        !OverlayModel.frameGenChoice(live.frameGen, live.fgEngine, facts).fromVectors ->
            if (live.frameGen != 0 && MachlatorJni.nativeGetFrameGenStatus().startsWith("!")) "No frames are added at the moment. The reason is in Advanced, This run." else ""
        else -> when (MachlatorJni.nativeGetFsrFgHint()) {
            FsrFgHint.NONE -> ""
            FsrFgHint.NO_VECTORS_LSFG -> "${vectorEngine()} needs MetalFX, in the game's own picture settings. Lossless Scaling does it meanwhile."
            FsrFgHint.NO_VECTORS -> "${vectorEngine()} needs MetalFX, in the game's own picture settings. Until then no frames are added."
            else -> "No frames are added at the moment: something is wrong in Allulator."
        }
    }

    private fun vectorEngine() = if (live.fgEngine == LiveSettings.FG_ENGINE_NFRU && facts.npu) "Arm NFRU" else "AMD FSR 3.1"

    private var seen: List<Any> = emptyList()

    /** Something is different now without a change in the menu: its rows have to be read again. */
    fun changed(): Boolean {
        val now = listOf(facts.mfxUpscaler, upscalerTrouble(), framesTrouble(), window.recording, MachlatorJni.nativeGameReadsControllers())
        return (now != seen).also { seen = now }
    }

    /** The menu reads its rows again after every action. */
    private fun again(key: String) = Setting.Action(key, "Read it again", "") { }

    private fun log() = listOf(SettingsSection(Topic.ADVANCED, "", listOfNotNull(
        again("log_again"),
        if (facts.logPath.isEmpty()) null else Setting.Info("log_file", "The whole log", facts.logPath),
    ), MachlatorJni.nativeGetRecentLog(LOG_LINES).ifEmpty { "There is nothing yet." }))

    private fun thisRun(): List<SettingsSection> {
        fun info(title: String, text: String) = Setting.Info("run $title", title, text)
        val picture = IntArray(7).also { MachlatorJni.nativeGetPictureState(it) }
        MachlatorJni.nativeGetMtlfxState(upscaling)
        val metalFx = listOfNotNull(if (facts.mfxUpscaler) "Upscaler" else if (facts.mfxNamed) "Upscaler, never used so far" else null,
            if (facts.mfxFrameGen) "Frame generation" else null)
        return listOf(
            SettingsSection(Topic.ADVANCED, "Now", listOfNotNull(
                again("run_again"),
                OverlayModel.pictureLine(picture)?.let { info("Picture", it) },
                if (upscaling[0] == 0) null else info("MetalFX is done by", "${name(upscaling[1])}, ${upscaling[2]} × ${upscaling[3]} to ${upscaling[4]} × ${upscaling[5]}" +
                    if (MtlfxUpscaler.isLite(live.upscalerInUse())) MachlatorJni.nativeGetFsr4Lite(lite).let { "\n" + MtlfxUpscaler.liteLine(lite[0], lite[1], lite[2], it,
                        live.upscalerInUse() == MtlfxUpscaler.FSR4_LITE_NPU) } else ""),
                if (live.frameGen == 0) null else MachlatorJni.nativeGetFrameGenStatus().removePrefix("! ").ifEmpty { null }?.let { info("Added frames", it) },
                if (!facts.mfxFrameGen) null else info("The game's own frame generation", MachlatorJni.nativeGetGameFgStatus().ifEmpty { "Off, in the game's own settings" }),
            )),
            SettingsSection(Topic.ADVANCED, "Started with", listOfNotNull(
                info("Allulator", facts.version.ifEmpty { "Unknown" }),
                if (facts.gameName.isEmpty()) null else info("Game", facts.gameName),
                info("Settings made for this game", facts.profileId.ifEmpty { "None" }),
                info("Size the game draws at", "${facts.renderWidth} × ${facts.renderHeight}"),
                info("GPU driver", facts.driver.ifEmpty { MacGameSettings.PHONE }),
                if (facts.gameRamMb > 0) info("Memory the game sees", "${facts.gameRamMb / 1024} GB") else null,
                info("MetalFX in the game", metalFx.joinToString().ifEmpty { if (facts.mfxKnown) "None" else "Not looked for yet" }),
                info("Lossless.dll", if (facts.frameGenLaunched) "The game has it" else "Not there"),
                if (facts.warmupRun) info("Kind of start", "Only prepares the shaders") else null,
            )),
        )
    }

    private companion object {
        const val LOG_LINES = 40
        const val LATER = "It counts as soon as the game has loaded."
        const val SETTLES_MS = 2500L
    }
}
