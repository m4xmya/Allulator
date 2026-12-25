package com.allulator.core

import android.content.Context
import android.content.SharedPreferences
import java.io.File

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

    /** The colour of the icon and the app: the name of an Accent (:ui). The menu over a game has it too. */
    const val ACCENT = "accent"

    /** What opens the menu in a game besides Back: [MENU_BOTH], [MENU_HOME] or [MENU_HELD]. */
    const val MENU_BUTTON = "menu_button"
    const val MENU_BOTH = 0
    /** The button with the logo in the middle of a controller. */
    const val MENU_HOME = 1
    /** The two small buttons in the middle (View and Menu, minus and plus), held together. */
    const val MENU_HELD = 2

    @JvmStatic fun accent(ctx: Context): String? = prefs(ctx).getString(ACCENT, null)
    @JvmStatic fun menuButton(ctx: Context): Int = prefs(ctx).getInt(MENU_BUTTON, MENU_BOTH)
    @JvmStatic fun sideBars(ctx: Context): Int = prefs(ctx).getInt(SIDE_BARS, 1)   // the pattern: black ones look as if there were none
    @JvmStatic fun overlay(ctx: Context): Boolean = prefs(ctx).getBoolean(OVERLAY, true)
    @JvmStatic fun maxRefresh(ctx: Context): Boolean = prefs(ctx).getBoolean(MAX_REFRESH, true)

    @JvmStatic fun prefs(ctx: Context): SharedPreferences = open(ctx.applicationContext, FILE)

    /**
     * Settings that several processes read: a game's process sees what the main one wrote. While the file is not there yet, Android reads it again at every look,
     * each time on a thread of its own, and one that comes late forgets what was set in between: the first setting after an installation. So the file is made first.
     */
    @Suppress("DEPRECATION")
    @JvmStatic fun open(ctx: Context, name: String): SharedPreferences {
        fun look() = ctx.getSharedPreferences(name, Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS)
        if (File(ctx.dataDir, "shared_prefs/$name.xml").exists()) return look()
        return synchronized(this) { look().also { it.edit().commit() } }
    }
}
