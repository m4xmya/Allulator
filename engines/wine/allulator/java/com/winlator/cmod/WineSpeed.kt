package com.winlator.cmod

import android.content.Context
import com.allulator.core.Option
import com.allulator.core.Setting
import com.winlator.cmod.box64.Box64Preset
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.fexcore.FEXCorePreset
import com.winlator.cmod.ui.settings.readConfig
import com.winlator.cmod.ui.settings.writeConfig

/**
 * How the PC's processor code is translated: fast, or careful for a game that the fast way breaks. A game that closes by itself or is stuck is offered Compatibility ([GameWatch]).
 *
 * Everything begins in between. In 0.6.1 and 0.7.0 it was fast, and that leaves out the order in which a PC's cores see each other's changes to the memory: the parts of
 * Another Crab's Treasure then waited for each other for ever, black after its intro (29 December 2026, OnePlus 15). With Compatibility it went on.
 */
internal object WineSpeed {
    const val FRAMES = "rendererPresentMode"
    private const val BOX = "box64Preset"
    private const val FEX = "fexcorePreset"
    private const val DONE = "faster_defaults"
    private const val DONE_STEADY = "steady_defaults"
    private const val DONE_ASYNC = "async_shaders"
    private const val DONE_OVERLAY = "overlay_follows"
    private const val OVERLAY = "hudMode"
    private const val DIRECTX = "dxwrapperConfig"
    /** Each DXVK that waits for its shaders, and the same version that does not. */
    private val ASYNC = mapOf("2.3.1" to "2.3.1-gplasync", "1.10.3" to "1.10.3-async")

    /** What a new environment starts with. "mailbox": the newest picture is shown, and a game never waits for an older one. */
    val NOW = mapOf(BOX to Box64Preset.INTERMEDIATE, FEX to FEXCorePreset.INTERMEDIATE, FRAMES to "mailbox")
    /** What it started with until 0.6.0. */
    val BEFORE = mapOf(BOX to Box64Preset.COMPATIBILITY, FEX to FEXCorePreset.INTERMEDIATE, FRAMES to "fifo")

    private fun of(c: Container) = mapOf(BOX to c.box64Preset, FEX to c.fexCorePreset, FRAMES to c.rendererPresentMode)
    private fun of(s: Shortcut) = of(s.container).mapValues { (key, own) -> s.getExtra(key).ifEmpty { own } }
    private fun put(c: Container, to: Map<String, String>) { c.box64Preset = to.getValue(BOX); c.fexCorePreset = to.getValue(FEX); to[FRAMES]?.let { c.rendererPresentMode = it }; c.saveData() }
    private fun put(s: Shortcut, to: Map<String, String>) { for ((key, value) in to) s.putExtra(key, value); s.saveData() }

    /**
     * Once after the update: what still has all three of the old values gets the new ones, an environment and each game (a game has a copy of its own of all of them).
     * One that is different means that somebody chose, and nothing there is touched.
     */
    fun once(ctx: Context) {
        val prefs = WineLibrary.prefs(ctx)
        if (!prefs.getBoolean(DONE, false)) {
            if (!move(ctx, { it == BEFORE }, NOW)) return   // a game runs: the next time
            prefs.edit().putBoolean(DONE, true).apply()
        }
        // What 0.6.1 made fast. Fast can be chosen again, and stays then.
        if (!prefs.getBoolean(DONE_STEADY, false)) {
            val steady = NOW - FRAMES
            if (move(ctx, { it[BOX] == Box64Preset.PERFORMANCE && it[FEX] == FEXCorePreset.PERFORMANCE }, steady)) prefs.edit().putBoolean(DONE_STEADY, true).apply()
        }
    }

    /**
     * Once after the update: what still has DXVK as it came gets the one that does not wait for shaders. Until then "async" was
     * switched on in the settings that came with the app and off in every choice of a version, so what somebody chose is known by that.
     */
    fun asyncOnce(ctx: Context) {
        val prefs = WineLibrary.prefs(ctx)
        if (prefs.getBoolean(DONE_ASYNC, false)) return
        val done = WineLibrary.containers(ctx).all { c ->
            WineLibrary.editing(c.id) {
                for (game in WineLibrary.shortcuts(ctx, c)) async(game.getExtra(DIRECTX))?.let { game.putExtra(DIRECTX, it); game.saveData() }
                async(c.dxWrapperConfig)?.let { c.dxWrapperConfig = it; c.saveData() }
                true
            } ?: false
        }
        if (done) prefs.edit().putBoolean(DONE_ASYNC, true).apply()
    }

    /**
     * Once after the update: until 0.8.0 a game that was played with Allulator's overlay kept "Modern" as a choice of its own, which nobody had made,
     * and showed it when Allulator's was off. Those follow Allulator again. "Off" and the other looks were chosen, and stay.
     */
    fun overlayOnce(ctx: Context) {
        val prefs = WineLibrary.prefs(ctx)
        if (prefs.getBoolean(DONE_OVERLAY, false)) return
        val done = WineLibrary.containers(ctx).all { c ->
            WineLibrary.editing(c.id) {
                for (game in WineLibrary.shortcuts(ctx, c)) if (game.getExtra(OVERLAY) == "2") { game.putExtra(OVERLAY, null); game.saveData() }
                true
            } ?: false
        }
        if (done) prefs.edit().putBoolean(DONE_OVERLAY, true).apply()
    }

    /** null: it stays as it is */
    fun async(config: String?): String? {
        val to = ASYNC[readConfig(config, "version", ',')] ?: return null
        return if (readConfig(config, "async", ',') == "1" && readConfig(config, "asyncCache", ',') == "1") writeConfig(config, "version", to, ',') else null
    }

    /** @return false when an environment was in use */
    private fun move(ctx: Context, from: (Map<String, String?>) -> Boolean, to: Map<String, String>): Boolean = WineLibrary.containers(ctx).all { c ->
        WineLibrary.editing(c.id) {
            for (game in WineLibrary.shortcuts(ctx, c)) if (from(of(game))) put(game, to)   // before the environment: a game without a copy makes one from it now
            if (from(of(c))) put(c, to)
            true
        } ?: false
    }

    /** For every Windows game: those that were like the others follow. */
    fun row(ctx: Context): Setting {
        val now = WineLibrary.defaultContainer(ctx)?.let(::of) ?: NOW
        return Setting.Choice("win_speed", "Speed or stability", "For all Windows games. Faster can make a game freeze or crash, and each game can have its own choice.", listOf(
            Option(Box64Preset.PERFORMANCE, "Fast"), Option(Box64Preset.INTERMEDIATE, "In between"), Option(Box64Preset.COMPATIBILITY, "Compatibility", "Slower"), Option(Box64Preset.STABILITY, "Stability", "Slowest")),
            now[BOX].orEmpty()) { v ->
            check(!ContainerSessionGate.anyBusy()) { WineLibrary.BUSY }
            val old = now.filterKeys { it != FRAMES }
            check(move(ctx, { all -> all.filterKeys { it != FRAMES } == old }, mapOf(BOX to v, FEX to v))) { WineLibrary.BUSY }
        }
    }

    fun isCareful(game: Shortcut): Boolean = of(game).let { it[BOX] in CAREFUL && it[FEX] in CAREFUL }
    fun careful(game: Shortcut) = put(game, mapOf(BOX to Box64Preset.COMPATIBILITY, FEX to FEXCorePreset.COMPATIBILITY))
    private val CAREFUL = setOf(Box64Preset.COMPATIBILITY, Box64Preset.STABILITY)
}
