package com.allulator.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Settings that mean the same in every game, whatever runs it. The person sets them once in Allulator's settings, and each engine
 * reads them here for a game that has no value of its own. Game processes start fresh for each game, so they read the current values.
 */
object SharedDefaults {
    const val FILE = "allulator_shared"

    /** 0 black bars, 1 pattern, 2 key guide, 3 live numbers: the same numbers as each engine's own side bar setting. */
    const val SIDE_BARS = "side_bars"
    /** The numbers over the game (frames per second and more). */
    const val OVERLAY = "overlay"
    /** Ask for the screen's highest refresh rate during a game. */
    const val MAX_REFRESH = "max_refresh"

    @JvmStatic fun sideBars(ctx: Context): Int = prefs(ctx).getInt(SIDE_BARS, 0)
    @JvmStatic fun overlay(ctx: Context): Boolean = prefs(ctx).getBoolean(OVERLAY, true)
    @JvmStatic fun maxRefresh(ctx: Context): Boolean = prefs(ctx).getBoolean(MAX_REFRESH, true)

    @Suppress("DEPRECATION")   // game processes read what the main process wrote
    @JvmStatic fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS)
}
