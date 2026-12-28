package com.winlator.cmod

import android.content.Context
import android.util.Log
import com.allulator.core.GpuDrivers
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.container.ShortcutPresetManager
import com.winlator.cmod.contents.ContentProfile.ContentType
import com.winlator.cmod.core.StringUtils
import com.winlator.cmod.ui.settings.isVkd3dEnabled
import com.winlator.cmod.ui.settings.readConfig
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

/** How fast a game ran on this phone each time, and with which settings, so that the settings of the best time can be taken again. */
internal object WineRuns {
    private const val TAG = "WineRuns"
    private const val KEEP = 12
    /** Starting up and the first shaders say little about a game's speed. */
    private const val WARM_SECONDS = 30f
    /** Less than this says nothing yet. */
    const val LEAST_SECONDS = 120
    private const val SAVE_EVERY_MS = 60_000L

    /** What makes a game faster or slower. Not its controls, sound, language or saves. */
    private val KEYS = listOf(
        "screenSize", "graphicsDriver", "graphicsDriverConfig", "dxwrapper", "dxwrapperConfig", "emulator", "fexcoreVersion", "fexcorePreset", "box64Version", "box64Preset", "forceSsbs",
        "envVars", "cpuList", "renderer", "rendererNative", "useDisplayX", "displayServer", "surfaceFormat", "rendererPresentMode", "rendererFilterMode", "graphicsFilterMode",
        "performanceBoost", "nativeFpsLimit", "nativeFpsLimiterEnabled", "frameGenEngine", "frameGen", "frameGenMultiplier", "frameGenTargetRate", "frameGenFlowScale",
        WineDrivers.OWN, WineCool.CHOICE, WineCool.BEFORE, WineThreads.ALWAYS,
    )

    /** @param low the speed in the slowest tenth of the time */
    class Run(val at: Long, val seconds: Int, val fps: Float, val low: Float, val settings: Map<String, String>)

    fun settingsOf(game: Shortcut): Map<String, String> {
        val all = ShortcutPresetManager.effectiveSettings(game)
        return KEYS.mapNotNull { k -> (all[k] ?: game.getExtra(k)).takeIf { it.isNotEmpty() }?.let { k to it } }.toMap()
    }

    // ---- while the game runs, in its own process ----

    /** Counts what the game draws. Time in which nothing is drawn, a pause or another app in front, is no part of it. */
    class Meter(private val at: Long) {
        private val rates = ArrayList<Float>()
        private var seconds = 0f
        private var warm = 0f
        private var frames = 0L
        private var last: Pair<Long, Long>? = null

        /** @param now in milliseconds, of a clock that never jumps; [all] every frame since the game started */
        fun look(now: Long, all: Long) {
            val (then, before) = last ?: run { last = now to all; return }
            val time = (now - then) / 1000f
            if (time < 0.5f) return
            last = now to all
            val drawn = all - before
            if (drawn <= 0 || time > 10f) return
            if (warm < WARM_SECONDS) { warm += time; return }
            seconds += time; frames += drawn; rates += drawn / time
        }

        fun result(settings: Map<String, String>): Run? {
            if (seconds < LEAST_SECONDS) return null
            val slow = rates.sorted().take((rates.size / 10).coerceAtLeast(1))
            return Run(at, seconds.roundToInt(), frames / seconds, slow.average().toFloat(), settings)
        }
    }

    /** One time of playing. Settings that are changed over the running game begin a new one. */
    class Recorder(private val ctx: Context, private val game: Shortcut) {
        private val key = WineLibrary.key(game)
        private var settings = settingsOf(game)
        private var meter = Meter(System.currentTimeMillis())
        private var saved = 0L

        fun look(now: Long, all: Long) {
            meter.look(now, all)
            if (now - saved < SAVE_EVERY_MS) return
            saved = now
            val current = settingsOf(game)
            if (current != settings) { settings = current; meter = Meter(System.currentTimeMillis()) } else save()
        }

        /** Every minute: a game is often ended together with its process. */
        fun save() { try { meter.result(settings)?.let { write(ctx, key, it) } } catch (e: Exception) { Log.w(TAG, "save", e) } }
    }

    // ---- the files ----

    private fun dir(ctx: Context, key: String) = File(ctx.filesDir, "wine-runs/${Integer.toHexString(key.hashCode())}")

    fun write(ctx: Context, key: String, run: Run) {
        val dir = dir(ctx, key)
        if (!dir.isDirectory && !dir.mkdirs()) return
        val json = JSONObject().put("seconds", run.seconds).put("fps", run.fps.toDouble()).put("low", run.low.toDouble()).put("settings", JSONObject(run.settings))
        val part = File(dir, "part")
        part.writeText(json.toString())
        Files.move(part.toPath(), File(dir, "${run.at}.json").toPath(), StandardCopyOption.REPLACE_EXISTING)
        dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.sortedByDescending { it.name }.drop(KEEP).forEach(File::delete)
    }

    fun read(ctx: Context, key: String): List<Run> = dir(ctx, key).listFiles().orEmpty().filter { it.name.endsWith(".json") }.mapNotNull { f ->
        runCatching {
            val j = JSONObject(f.readText())
            val s = j.getJSONObject("settings")
            Run(f.name.removeSuffix(".json").toLong(), j.getInt("seconds"), j.getDouble("fps").toFloat(), j.getDouble("low").toFloat(), s.keys().asSequence().associateWith(s::getString))
        }.onFailure { Log.w(TAG, f.name, it) }.getOrNull()
    }.sortedByDescending { it.at }

    fun forget(ctx: Context, key: String) { dir(ctx, key).deleteRecursively() }

    // ---- the page ----

    /** null until the game was played for a few minutes */
    fun page(ctx: Context, game: Shortcut): Setting? {
        val key = WineLibrary.key(game)
        val best = read(ctx, key).maxByOrNull { it.fps } ?: return null
        return Setting.Page("runs", "Speed on this phone", "The settings of each time you played can be used again.", "${best.fps.roundToInt()} fps at best") { c -> rows(c, key) }
    }

    private fun rows(ctx: Context, key: String): List<SettingsSection> {
        val game = WineLibrary.open(ctx, key) ?: return emptyList()
        val now = settingsOf(game)
        val day = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        return listOf(SettingsSection(Topic.PERFORMANCE, "Times you played", read(ctx, key).map { run ->
            val title = "${run.fps.roundToInt()} fps, ${run.low.roundToInt()} in the slowest parts"
            val about = "${day.format(Date(run.at))}, ${run.seconds / 60} min\n${words(ctx, run.settings)}"
            if (run.settings == now) Setting.Info("run_${run.at}", title, "$about\nThe settings of now")
            else Setting.Task("run_${run.at}", title, about, confirm = "The game gets the speed and picture settings that it had then. Its controls, sound and saves stay.", run = { c, _, _ -> use(c, key, run) })
        }))
    }

    private fun words(ctx: Context, s: Map<String, String>): String {
        fun of(key: String) = s[key].orEmpty()
        val dx = of("dxwrapperConfig")
        val driver = WineDrivers.toId(WineDrivers.versionOf(ctx, of("graphicsDriverConfig")))
        val vkd3d = readConfig(dx, "vkd3dVersion", ',')
        val limit = if (of("nativeFpsLimiterEnabled") == "0") 0 else of("nativeFpsLimit").toIntOrNull() ?: 0
        val fex = of("emulator").equals("FEXCore", true)
        return listOfNotNull(
            of("screenSize").replace("x", " × ").ifEmpty { null },
            if (driver == GpuDrivers.SYSTEM) "the phone's own driver" else WineDrivers.list(ctx).firstOrNull { it.id.equals(driver, true) }?.name ?: driver,
            if ("dxvk" in StringUtils.parseIdentifier(of("dxwrapper")).lowercase()) "DXVK ${readConfig(dx, "version", ',')}" else "WineD3D",
            if (isVkd3dEnabled(vkd3d)) "VKD3D $vkd3d" else null,
            if (!fex) "Box64" else if (WineCross86.isIt(s["fexcoreVersion"])) "Cross86" else "FEXCore",
            if (limit > 0) "at most $limit fps" else null,
            if (of("frameGen") == "1") "added frames" else null,
        ).joinToString()
    }

    /** What the settings of [run] name and the phone does not have any more, or null. */
    private fun missing(ctx: Context, run: Run): String? {
        val s = run.settings
        val dx = s["dxwrapperConfig"].orEmpty()
        fun gone(type: ContentType, version: String?) = !version.isNullOrEmpty() && WineComponents.versions(ctx, type).none { it.equals(version, true) }
        val driver = WineDrivers.toId(WineDrivers.versionOf(ctx, s["graphicsDriverConfig"]))
        val dxvk = readConfig(dx, "version", ',')
        val vkd3d = readConfig(dx, "vkd3dVersion", ',')
        return when {
            driver != GpuDrivers.SYSTEM && WineDrivers.list(ctx).none { it.id.equals(driver, true) } -> "The GPU driver $driver"
            gone(ContentType.CONTENT_TYPE_DXVK, dxvk) -> "DXVK $dxvk"
            isVkd3dEnabled(vkd3d) && gone(ContentType.CONTENT_TYPE_VKD3D, vkd3d) -> "VKD3D $vkd3d"
            s["emulator"].equals("FEXCore", true) && gone(ContentType.CONTENT_TYPE_FEXCORE, s["fexcoreVersion"]) -> s["fexcoreVersion"].orEmpty()
            else -> null
        }
    }

    fun use(ctx: Context, key: String, run: Run): TaskResult {
        missing(ctx, run)?.let { return TaskResult.failed("$it is not on the phone any more. Install it again first.") }
        if (WineLaunch.isRunning(key)) return TaskResult.failed("Close the game first.")
        WineLibrary.edit(ctx, key) {
            for (k in KEYS) putExtra(k, run.settings[k])
            // it followed the default of then, which may be another one by now
            val driver = WineDrivers.toId(WineDrivers.versionOf(ctx, run.settings["graphicsDriverConfig"]))
            if (!WineDrivers.hasOwn(this) && !driver.equals(WineDrivers.default(ctx), true)) WineDrivers.choose(ctx, this, driver)
        }
        return TaskResult.done("The game has these settings now.")
    }
}
