package com.winlator.cmod

import android.content.Context
import com.allulator.core.Option
import com.allulator.core.Setting
import com.winlator.cmod.box64.Box64Preset
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.fexcore.FEXCorePreset

/**
 * How the PC's processor code is translated: fast, or careful for a game that the fast way breaks. Fast is where everything begins since 0.6.1;
 * until then it was Compatibility for one translator and Intermediate for the other. A game that closes by itself is offered Compatibility ([GameWatch]).
 */
internal object WineSpeed {
    const val FRAMES = "rendererPresentMode"
    private const val BOX = "box64Preset"
    private const val FEX = "fexcorePreset"
    private const val DONE = "faster_defaults"

    /** What a new environment starts with. "mailbox": the newest picture is shown, and a game never waits for an older one. */
    val NOW = mapOf(BOX to Box64Preset.PERFORMANCE, FEX to FEXCorePreset.PERFORMANCE, FRAMES to "mailbox")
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
        if (prefs.getBoolean(DONE, false)) return
        if (!move(ctx, { it == BEFORE }, NOW)) return   // a game runs: the next time
        prefs.edit().putBoolean(DONE, true).apply()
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
        return Setting.Choice("win_speed", "Speed or stability", "For all Windows games. Faster can make a game crash, and each game can have its own choice.", listOf(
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
