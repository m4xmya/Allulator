package com.K1rAQu.Machlator

import android.content.Context
import android.content.SharedPreferences
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/** One game's long tail: details of the picture work, and everything that only helps to find an error. */
internal class MacAdvancedSettings(private val ctx: Context, private val e: GameEntry, private val p: SharedPreferences, private val s: LiveSettings,
    private val dataDir: File) {
    private val rows = SettingRows(ctx, e.id)
    private val debug = p.getBoolean(LogStorage.KEY_DEBUG_MODE, false)
    private fun env() = p.getString(LogStorage.KEY_ENV_VARS, "") ?: ""

    fun rows(): List<Setting> {
        val ini = File(dataDir, "config_overrides/user.ini")
        return listOfNotNull(
            rows.toggle("unlock_refresh", "Don't wait for the screen", "More added frames with AMD FSR 3.1, but the picture may tear.", s.unlockRefresh) { unlockRefresh = it },
            Setting.Page("fsr_details", "AMD FSR 3.1 details", "", "", page { fsr() }),
            rows.toggle("overlay_pause", "Pause while the menu is open", "The game is told that you left it. Many games then pause.", s.overlay.pauseOnOpen) { overlay.pauseOnOpen = it },
            rows.toggle("overlay_left", "Menu on the left side", "", s.overlay.leftSide) { overlay.leftSide = it },
            if (ini.isFile) Setting.Task("old_ini", "Delete old picture settings", "A file from an older version still changes this game at every start.") { _, _, _ ->
                if (ini.delete()) TaskResult.done("Deleted") else TaskResult.failed("The file could not be deleted.")
            } else null,
            Setting.Page("testing", "Testing and logs", "For finding errors. Leave it off to play.", if (debug) "On" else "Off", page { testing() }),
        )
    }

    private fun page(read: MacAdvancedSettings.() -> List<SettingsSection>) = com.allulator.core.Sections { c ->
        MacBridge.withGame(c, e.id) {
            val app = c.applicationContext
            MacAdvancedSettings(app, it, MacPrefs.game(app, it.id), LiveSettings.load(app), GameLibrary.dataDir(app, it.id)).read()
        } ?: emptyList()
    }

    private fun section(title: String, items: List<Setting>, note: String = "") = SettingsSection(Topic.ADVANCED, title, items, note)

    private fun fsr() = listOf(
        section("Upscaler", listOf(rows.toggle("fsr_device_filter", "Use the GPU's own filter", "Faster. Turn it off if the picture shimmers.", s.fsrDeviceFilter) { fsrDeviceFilter = it })),
        section("Added frames", listOf(
            rows.toggle("fsr_half_flow", "Look for movement in half size", "Faster, a little less exact.", s.fsrHalfFlow) { fsrHalfFlow = it },
            rows.toggle("fsr_hudless", "Leave texts and menus out", "Added frames are made from the picture without them, so they don't wobble.", s.fsrUiHudless) { fsrUiHudless = it },
            rows.toggle("fsr_hud_mask", "Keep texts and menus still", "For games where they can't be left out.", s.fsrHudMask) { fsrHudMask = it },
        )),
    )

    // ---- testing ----

    private fun flag(key: String, title: String, note: String, pref: String) = rows.prefToggle(key, title, note, p.getBoolean(pref, false)) { putBoolean(pref, it) }

    private fun testing(): List<SettingsSection> {
        val on = rows.prefToggle("debug_mode", "Use the settings on this page", "Off: none of them counts, and what you chose is kept.", debug) { putBoolean(LogStorage.KEY_DEBUG_MODE, it) }
        if (!debug) return listOf(section("Testing", listOf(on)))
        val switches = MacSwitches.of(e.bundleId)
        val set = MacSwitches.values(env())
        val changed = switches.sumOf { g -> g.second.count { it.name in set } }
        val flags = MacPrefs.debugFlags(p)
        val turnip = TuDebugFlags.parse(p.getString(LogStorage.KEY_TU_DEBUG, "") ?: "").size
        return listOf(
            section("Testing", listOf(on)),
            section("Logs", listOf(
                flag("debug_log", "Detailed log", "Slower.", LogStorage.KEY_DEBUG_LOG),
                flag("shader_debug", "Keep the shaders", "Writes each shader next to the log.", LogStorage.KEY_SHADER_DEBUG),
                flag("perf_diag", "Measure the GPU", "Times and driver numbers in the log.", LogStorage.KEY_PERF_DIAG),
                flag("breadcrumbs", "Mark every step of the GPU", "Shows in the log where it stopped. Slower.", LogStorage.KEY_GPU_BREADCRUMBS),
                rows.pref("alarm_sec", "Close the game by itself", "", listOf(Option("0", "Never"), Option("15", "After 15 seconds"), Option("30", "After 30 seconds")),
                    "${p.getInt(LogStorage.KEY_ALARM_SEC, 0)}") { putInt(LogStorage.KEY_ALARM_SEC, it.toInt()) },
                rows.toggle("hud_pipelines", "Shaders in the numbers over the game", "When everything is shown there.", s.hudPipelines) { hudPipelines = it },
            )),
            section("Tests", listOf(
                rows.toggle("wait_for_shaders", "Wait for every shader", "The picture stands still until a shader is ready.", s.waitForShaders) { waitForShaders = it },
                rows.pref("split_draws", "Split very large models", "", listOf(Option("0", "Automatic"), Option("1", "Never"), Option("2", "Always")), "${MacLaunch.splitDraws(p)}") {
                    putInt(LogStorage.KEY_SPLIT_DRAWS, it.toInt())
                },
                cpuCount(flags),
                Setting.Page("gpu_checks", "GPU checks", "For errors in the picture.", count(CHECKS.count { flags and it.bit != 0 }), page { listOf(section("GPU checks", CHECKS.map { bit(it) }, "Each one makes the game slower.")) }),
                Setting.Page("experiments", "Experiments", "", count(EXPERIMENTS.count { flags and it.bit != 0 }), page { listOf(section("Experiments", EXPERIMENTS.map { bit(it) })) }),
                Setting.Page("switches", "Switches", "Turn single parts on and off to compare.", count(changed), page { switchPage() }),
                Setting.Page("turnip", "Driver options", "Only for Turnip drivers.", count(turnip), page { turnipPage() }),
                Setting.Text("env_vars", "Environment variables", "One NAME=value per line.", MacSwitches.others(env(), e.bundleId), true) { typed ->
                    MacPrefs.game(ctx, e.id).let { it.edit().putString(LogStorage.KEY_ENV_VARS, MacSwitches.merge(it.getString(LogStorage.KEY_ENV_VARS, "") ?: "", typed, e.bundleId)).apply() }
                },
            )),
        )
    }

    private fun count(n: Int) = if (n == 0) "" else "$n on"

    private fun cpuCount(flags: Int): Setting {
        val n = LiveSettings.CPU_COUNT.coerceAtMost(15)
        val now = (flags and MachlatorJni.EXP_CPU_COUNT_MASK) ushr MachlatorJni.EXP_CPU_COUNT_SHIFT
        return rows.pref("cpu_count", "Processor cores the game is told about", "", listOf(Option("0", "Automatic")) + listOf(n, n - 1, n - 2).filter { it > 0 }.map { Option("$it", "$it") }, "$now") {
            putInt(LogStorage.KEY_AB_FLAGS, MacPrefs.debugFlags(MacPrefs.game(ctx, e.id)) and MachlatorJni.EXP_CPU_COUNT_MASK.inv() or (it.toInt() shl MachlatorJni.EXP_CPU_COUNT_SHIFT))
        }
    }

    private class Bit(val bit: Int, val title: String, val note: String)

    private fun bit(b: Bit): Setting = rows.prefToggle("bit${b.bit}", b.title, b.note, MacPrefs.debugFlags(p) and b.bit != 0) {
        val old = MacPrefs.debugFlags(MacPrefs.game(ctx, e.id))
        putInt(LogStorage.KEY_AB_FLAGS, if (it) old or b.bit else old and b.bit.inv())
    }

    private fun switchPage(): List<SettingsSection> {
        val set = MacSwitches.values(env())
        return MacSwitches.of(e.bundleId).map { (title, list) -> section(title, list.map { w ->
            Setting.Toggle(w.name, w.title, w.note, RuntimeVars.ticked(set[w.name], w.value, w.onByDefault)) { on ->
                val now = MacPrefs.game(ctx, e.id)
                now.edit().putString(LogStorage.KEY_ENV_VARS, RuntimeVars.with(now.getString(LogStorage.KEY_ENV_VARS, "") ?: "", w.name,
                    RuntimeVars.valueFor(on, w.value, w.onByDefault))).apply()
            }
        }) }
    }

    private fun turnipPage(): List<SettingsSection> {
        fun list(key: String, title: String, pref: String, of: List<TuDebugFlags.Flag>) = rows.pref(key, title, "",
            of.map { Option(it.name, it.name.ifEmpty { "Not set" }, if (it.name.isEmpty()) "" else it.hint) }, (p.getString(pref, "") ?: "").takeIf { v -> of.any { it.name == v } } ?: "") { putString(pref, it) }
        val on = TuDebugFlags.parse(p.getString(LogStorage.KEY_TU_DEBUG, "") ?: "")
        return listOf(section("Choices", listOf(
            list("tu_autotune", "Drawing in tiles or whole", LogStorage.KEY_TU_AUTOTUNE, TuDebugFlags.AUTOTUNE_ALGOS),
            list("ir3_debug", "Making shaders", LogStorage.KEY_IR3_DEBUG, TuDebugFlags.IR3_DEBUG_OPTIONS),
            rows.text("tu_debug_extra", "More TU_DEBUG options", "Separated by commas.", LogStorage.KEY_TU_DEBUG_EXTRA, p, false),
        ))) + TuDebugFlags.GROUPS.map { g -> section(g.title, g.flags.map { f ->
            Setting.Toggle("tu_${f.name}", f.name, f.hint, f.name in on) { v ->
                val now = MacPrefs.game(ctx, e.id)
                val had = TuDebugFlags.parse(now.getString(LogStorage.KEY_TU_DEBUG, "") ?: "")
                val next = if (v) had + f.name else had - f.name
                now.edit().putString(LogStorage.KEY_TU_DEBUG, TuDebugFlags.ALL.map { it.name }.filter { it in next }.joinToString(",")).apply()
            }
        }) }
    }

    private companion object {
        val CHECKS = listOf(
            Bit(MachlatorJni.EXP_SYNC_FULL_BLIT, "Wait after every copy", "If an error goes away with it, something was not waited for."),
            Bit(MachlatorJni.EXP_BARRIERS_ALL, "Wait everywhere", "The same for all work of the GPU. Much slower."),
            Bit(MachlatorJni.EXP_ZERO_NEW_TEXTURES, "Clear new textures", "Garbage that turns black was read before it was written."),
            Bit(MachlatorJni.EXP_PARALLEL_INLINE, "Draw parallel work in one list", "Worth a try when parts of the picture are missing."),
            Bit(MachlatorJni.EXP_DRAW_BOUNDS, "Check every draw", "The log names draws that read past their data."),
            Bit(MachlatorJni.EXP_ROBUST_BUFFER, "Safe reading", "Reading past the end gives zeros instead of a crash."),
            Bit(MachlatorJni.EXP_NO_UBO_CBUFFERS, "Read constants by address", "Only for the phone's own Adreno driver, when the picture is right with Turnip."),
        )
        val EXPERIMENTS = listOf(
            Bit(MachlatorJni.EXP_RELAXED_MATH, "Faster, less exact colours", "Shaders count in 16 bits. May cause stripes or flicker. All shaders are made again once."),
            Bit(MachlatorJni.EXP_HEAP_TEXTURES, "Textures in the game's own memory", "Uses less memory in some large games. Turn it off if you see squares of garbage."),
            Bit(MachlatorJni.EXP_UNCACHED_BUFFERS, "Models past the processor's cache", "May help games with very many objects."),
            Bit(MachlatorJni.EXP_RT_GPU_FAMILY, "Offer ray tracing", "The game sees an Apple M3 when the driver can do ray tracing."),
            Bit(MachlatorJni.EXP_CPU_PROFILE, "Measure the processor", "Every 10 seconds the log says what takes its time."),
            Bit(MachlatorJni.EXP_RAM_8GB, "Act like a phone with 8 GB", "For memory tests on a phone with more."),
            Bit(MachlatorJni.EXP_GAME_MOLTENVK, "Vulkan games through Metal", "The long way round. Only to compare."),
            Bit(MachlatorJni.EXP_APPLE_DRAW_ORDER, "Old draw order in Unity games", "Only to compare."),
            Bit(MachlatorJni.EXP_FREE_DISPLAY_LINK, "Old frame timer", "Only to compare."),
            Bit(MachlatorJni.EXP_OLD_THREAD_PLACEMENT, "Old choice of processor cores", "Only to compare."),
            Bit(MachlatorJni.EXP_OLD_WAKES, "Old way to wake threads", "Only to compare."),
        )
    }
}
