package com.K1rAQu.Machlator

import android.content.Context
import android.content.SharedPreferences
import com.allulator.core.GpuDrivers
import java.io.File

/** What the bridge keeps itself, and one game's stored settings that are not in [LiveSettings]. */
internal object MacPrefs {
    private const val BRIDGE = "machlator_bridge"
    private const val PLAYED = "played."
    private const val RUNNING = "running_game"
    private const val DEFAULT_DRIVER = "default_driver"
    private const val INBOX = "inbox_seen"

    /** As the launcher's own page keeps it: an absolute path, absent = ask when there are several. */
    const val LAUNCH_TARGET = "launch_target"
    private const val DEBUG_CLEANUP = "debug_cleanup_20261208"

    private fun bridge(ctx: Context): SharedPreferences = ctx.getSharedPreferences(BRIDGE, Context.MODE_PRIVATE)
    fun game(ctx: Context, id: String): SharedPreferences = ctx.getSharedPreferences(GameLibrary.prefsName(id), Context.MODE_PRIVATE)

    fun lastPlayed(ctx: Context, id: String): Long = bridge(ctx).getLong(PLAYED + id, 0L)
    fun noteStart(ctx: Context, id: String) =
        bridge(ctx).edit().putLong(PLAYED + id, System.currentTimeMillis()).putString(RUNNING, id).apply()
    /** The game the last start was for: the running one, while one runs. */
    fun started(ctx: Context): String? = bridge(ctx).getString(RUNNING, null)
    fun forget(ctx: Context, id: String) = bridge(ctx).edit().remove(PLAYED + id).apply()

    /** The files [MacInbox] has dealt with. */
    fun seenFiles(ctx: Context): Set<String> = bridge(ctx).getStringSet(INBOX, null).orEmpty()
    fun addSeenFile(ctx: Context, key: String) = synchronized(this) { bridge(ctx).edit().putStringSet(INBOX, seenFiles(ctx) + key).apply() }

    // ---- the GPU driver ----

    fun defaultDriver(ctx: Context): String =
        bridge(ctx).getString(DEFAULT_DRIVER, null)?.takeIf { DriverStore.find(ctx, it) != null } ?: GpuDrivers.SYSTEM

    fun setDefaultDriver(ctx: Context, id: String) = bridge(ctx).edit().putString(DEFAULT_DRIVER, id).apply()

    /** The game's own choice ("" = the phone's driver), or null when it has none or its driver was deleted. */
    fun ownDriver(ctx: Context, id: String): String? =
        game(ctx, id).getString(LogStorage.KEY_VK_DRIVER, null)?.takeIf { it == DriverStore.SYSTEM_ID || DriverStore.find(ctx, it) != null }

    /** The driver a start uses; null = the phone's. */
    fun driver(ctx: Context, id: String): DriverStore.Driver? =
        DriverStore.find(ctx, ownDriver(ctx, id) ?: defaultDriver(ctx).takeIf { it != GpuDrivers.SYSTEM } ?: DriverStore.SYSTEM_ID)

    // ---- values with a rule of their own ----

    fun renderHeight(p: SharedPreferences): Int =
        GameActivity.resolutionForHeight(p.getInt(LogStorage.KEY_RENDER_HEIGHT, GameActivity.DEFAULT_RENDER_HEIGHT)).third

    /** The person's choice of the longest side of a texture (0 = full); null = the game's profile decides. */
    fun textureSide(p: SharedPreferences): Int? =
        if (p.contains(LogStorage.KEY_TEXTURE_MAX)) p.getInt(LogStorage.KEY_TEXTURE_MAX, 0).takeIf { it in RuntimeVars.TEXTURE_SIDES } else null

    fun sparseHeaps(p: SharedPreferences): Boolean? =
        if (p.contains(LogStorage.KEY_SPARSE_HEAPS)) p.getBoolean(LogStorage.KEY_SPARSE_HEAPS, false) else null

    fun debugFlags(p: SharedPreferences): Int {
        val f = p.getInt(LogStorage.KEY_AB_FLAGS, 0)
        // A count above this phone's cores comes from another phone's settings.
        val count = (f and MachlatorJni.EXP_CPU_COUNT_MASK) ushr MachlatorJni.EXP_CPU_COUNT_SHIFT
        val g = if (count > LiveSettings.CPU_COUNT) f and MachlatorJni.EXP_CPU_COUNT_MASK.inv() else f
        return g and MachlatorJni.DEBUG_FLAGS_KNOWN
    }

    /** The game's own address, else the last valid one typed for any game: it is the same Mac. */
    fun macAddress(ctx: Context, p: SharedPreferences): String =
        (p.getString(LogStorage.KEY_MAC_ADDRESS, "") ?: "").ifEmpty {
            (ctx.getSharedPreferences(LogStorage.PREFS_NAME, Context.MODE_PRIVATE).getString(LogStorage.KEY_LAST_MAC_ADDRESS, "") ?: "")
                .takeIf { isMacAddress(it) } ?: ""
        }

    fun isMacAddress(text: String): Boolean {
        val digits = text.filter { it !in ":-. " }
        return digits.length == 12 && digits.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }
    }

    fun isAppStoreGame(e: GameEntry, p: SharedPreferences): Boolean =
        e.store == "App Store" || p.getBoolean(LogStorage.KEY_APP_STORE_CHECK, false)

    /** One of the sizes the settings offer; anything else is the phone's own memory. */
    fun gameRamMb(live: LiveSettings): Int = live.gameRamMb.takeIf { it in ramOptions() } ?: 0
    fun ramOptions(): List<Int> = listOf(0) + listOf(8192, 6144, 4096).filter { deviceRamMb == 0 || it < deviceRamMb }

    val deviceRamMb: Int by lazy {
        runCatching {
            File("/proc/meminfo").useLines { l -> l.first { it.startsWith("MemTotal:") } }.filter { it.isDigit() }.toLong().div(1024).toInt()
        }.getOrDefault(0)
    }

    // ---- once per game ----

    /** The one-time changes the old game page made when it first opened a game (MainActivity.loadPrefs), before anything reads its settings. */
    fun migrate(ctx: Context, e: GameEntry) {
        val p = game(ctx, e.id)
        val clean = !p.getBoolean(DEBUG_CLEANUP, false)
        val move = !p.getBoolean(LogStorage.KEY_VARS_MOVED, false)
        if (!clean && !move) return
        val edit = p.edit()
        val debug = if (clean) false else p.getBoolean(LogStorage.KEY_DEBUG_MODE, false)
        if (clean) {
            for (key in listOf(LogStorage.KEY_DEBUG_MODE, LogStorage.KEY_PERF_DIAG, LogStorage.KEY_DEBUG_LOG, LogStorage.KEY_SHADER_DEBUG,
                LogStorage.KEY_GPU_BREADCRUMBS)) edit.putBoolean(key, false)
            edit.putInt(LogStorage.KEY_AB_FLAGS, debugFlags(p) and MachlatorJni.EXP_CPU_COUNT_MASK).putBoolean(DEBUG_CLEANUP, true)
        }
        if (move) {
            val profile = GameProfiles.hasMemoryProfile(e.bundleId)
            val moved = RuntimeVars.moveOut(p.getString(LogStorage.KEY_ENV_VARS, "") ?: "", profile)
            if (debug && !profile && moved.textureSide > 0) edit.putInt(LogStorage.KEY_TEXTURE_MAX, moved.textureSide)
            edit.putBoolean(LogStorage.KEY_VARS_MOVED, true).putString(LogStorage.KEY_ENV_VARS, moved.text)
        }
        edit.apply()
    }
}
