package com.allulator.retro

import android.app.ActivityManager
import android.content.Context
import com.allulator.core.Option
import com.allulator.core.Setting
import java.io.File

/**
 * What is chosen for a game: its own choice, then the one for all games of the console, then what suits a phone, then the core's own.
 * The core's settings are kept under the names it has for them, Allulator's own under the names here.
 *
 * @param game null: the settings of all games of the console
 */
internal class Values(ctx: Context, val console: Console, val game: String?) {
    private val app = ctx.applicationContext
    private val all = Store.of(app, console.key)
    private val own = game?.let { Store.of(app, "game_$it") }
    private val core: Map<String, CoreOption> by lazy { CoreOptions.of(app, console).associateBy { it.key } }

    val options: Collection<CoreOption> get() = core.values

    operator fun get(key: String): String = own?.get(key) ?: all[key] ?: usual(key)
    fun int(key: String): Int = get(key).toIntOrNull() ?: USUAL.getValue(key).toInt()
    fun on(key: String): Boolean = get(key) == "true"

    /** What the setting has when nobody chose it. */
    fun usual(key: String): String = Resolution.of(app)[key] ?: PHONE[key] ?: USUAL[key] ?: Bios.setting(app, console, key) ?: core[key]?.default.orEmpty()

    operator fun set(key: String, value: String) { (own ?: all)[key] = value }

    /** Whether the game has choices of its own. */
    val changed: Boolean get() = (own ?: all).all.isNotEmpty()
    fun reset() = (own ?: all).clear()

    /** "key, value, key, value": every setting of the core. */
    fun forCore(): Array<String> = core.keys.flatMap { listOf(it, if (it == GC_CHEATS && hasCheats) "enabled" else get(it)) }.toTypedArray()

    val hasCheats: Boolean get() = get(CHEATS).isNotBlank() || get(GECKO).isNotBlank()

    /** How many lines the console's own picture has, 0 when the host sees it, below 0 when its picture is never made larger. */
    fun lines(): Int = when (console) {
        Console.DS, Console.GBC, Console.GBA -> -1
        Console.N3DS -> if (get("citra_layout_option") == "default") 480 else 240   // the screens one above the other
        else -> 0
    }

    companion object {
        const val FILTER = "al_filter"
        /** The picture's shape: 0 as the console has it, -1 the whole screen, else width by height. */
        const val SHAPE = "al_shape"
        const val WHOLE = "al_whole"
        const val VOLUME = "al_volume"
        const val LATENCY = "al_latency"
        const val FAST = "al_fast"
        const val TOUCH = "al_touch"
        const val TOUCH_SEEN = "al_touch_seen"
        const val TOUCH_SIZE = "al_touch_size"
        const val TOUCH_TICK = "al_touch_tick"
        const val MENU_PAUSES = "al_menu_pauses"
        const val KEEP_PLACE = "al_keep_place"
        const val CHEATS = "al_cheats"
        /** The second kind of codes that the GameCube has. */
        const val GECKO = "al_gecko"
        /** With this off its core reads no codes at all. */
        const val GC_CHEATS = "dolphin_cheats_enabled"
        const val DRIVER = "al_driver"
        const val SIDES = "al_sides"
        const val NUMBERS = "al_numbers"

        private val USUAL = mapOf(FILTER to "0", SHAPE to "0", WHOLE to "false", VOLUME to "100", LATENCY to "64", FAST to "4", TOUCH to "auto", TOUCH_SEEN to "60",
            TOUCH_SIZE to "100", TOUCH_TICK to "true", MENU_PAUSES to "true", KEEP_PLACE to "true", CHEATS to "", GECKO to "", DRIVER to "*", SIDES to "", NUMBERS to "", VitaConfig.MODULES to "")

        /** Where a phone wants something else than the core does by itself: its screen has many times the consoles' pixels, and Vulkan is what the host has. */
        val PHONE = mapOf(
            "swanstation_GPU_Renderer" to "Vulkan", "armsx2_renderer" to "Vulkan", "ppsspp_backend" to "vulkan",
            // A phone is held wide: both screens beside each other, then each of them large
            "melonds_screen_layout1" to "left-right", "melonds_screen_layout2" to "largescreen-top", "melonds_screen_layout3" to "largescreen-bottom", "melonds_number_of_screen_layouts" to "3",
            "melonds_show_cursor" to "timeout", "melonds_show_bios_warnings" to "disabled",
            "citra_graphics_api" to "Vulkan", "citra_layout_option" to "side_by_side", "citra_analog_function" to "c_stick",
            // A new shader is made beside the game, and a large one draws in its place until it is there: the core's own way stops the game for each one
            "dolphin_shader_compilation_mode" to "2",
            "dolphin_osd_enabled" to "disabled", "dolphin_cheats_import" to "disabled",
        )

        fun forget(ctx: Context, game: String) = Store.of(ctx, "game_$game").clear()
    }
}

/**
 * In which resolution the consoles draw while nobody chose one for a console or a game: one choice for all of them. By itself it is the higher one
 * only on a phone that is strong enough for it.
 */
internal object Resolution {
    const val KEY = "resolution"
    const val AUTO = ""
    const val SHARP = "sharp"
    const val OWN = "own"

    private fun of(ps1: String, ps2: String, psp: String, n64: String, wide: String, n3ds: String, gc: String) = mapOf("swanstation_GPU_ResolutionScale" to ps1, "armsx2_upscale" to ps2,
        "ppsspp_internal_resolution" to psp, "mupen64plus-43screensize" to n64, "mupen64plus-169screensize" to wide, "citra_resolution_factor" to n3ds, "dolphin_efb_scale" to gc)

    val HIGH = of("4", "2x", "1440x816", "1280x960", "1280x720", "2", "2")
    /** For a weaker phone: only the consoles that cost little are drawn larger. */
    val MIDDLE = of("2", "1x", "960x544", "640x480", "960x540", "1", "1")
    /** As on the consoles. */
    val NATIVE = of("1", "1x", "480x272", "320x240", "640x360", "1", "1")

    fun chosen(ctx: Context): String = Store.of(ctx, "all")[KEY].orEmpty()
    fun choose(ctx: Context, what: String) { Store.of(ctx, "all")[KEY] = what.ifEmpty { null } }
    fun of(ctx: Context): Map<String, String> = when (chosen(ctx)) { SHARP -> HIGH; OWN -> NATIVE; else -> if (strong(ctx)) HIGH else MIDDLE }

    /** Two or three times a console's pixels, sixty times a second, beside the work of its processor: phones of the upper class since about 2021. */
    fun strong(ctx: Context): Boolean = strong(told ?: clock, ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem)
    internal fun strong(kHz: Long, memory: Long) = (kHz == 0L || kHz >= 2_800_000) && (memory == 0L || memory >= 7L shl 30)

    /** Instead of this machine's clock: the tests run on computers of any speed. */
    internal var told: Long? = null
    private val clock: Long by lazy {
        (0 until Runtime.getRuntime().availableProcessors()).maxOfOrNull { c -> runCatching { File("/sys/devices/system/cpu/cpu$c/cpufreq/cpuinfo_max_freq").readText().trim().toLong() }.getOrDefault(0) } ?: 0
    }

    fun row(ctx: Context): Setting = Setting.Choice("retro_resolution", "Resolution of the older consoles", "What a game or a console has of its own comes first.",
        listOf(Option(AUTO, if (strong(ctx)) "Automatic, high on this phone" else "Automatic, low on this phone"), Option(SHARP, "High"), Option(OWN, "As the consoles, fastest")), chosen(ctx)) { choose(ctx, it) }
}

/** What Allulator knows about the games' starts. */
internal object Starts {
    private const val LAST = "last"
    private const val SEEN = "seen"
    private fun store(ctx: Context) = Store.of(ctx, "starts")

    fun note(ctx: Context, game: String) = store(ctx).put(mapOf("played $game" to "${System.currentTimeMillis()}", LAST to game))
    fun played(ctx: Context, game: String): Long = store(ctx)["played $game"]?.toLongOrNull() ?: 0
    fun last(ctx: Context): String? = store(ctx)[LAST]
    /** The start whose end was already told. */
    fun seen(ctx: Context): Long = store(ctx)[SEEN]?.toLongOrNull() ?: 0
    fun setSeen(ctx: Context, start: Long) { store(ctx)[SEEN] = "$start" }
    fun forget(ctx: Context, game: String) { store(ctx)["played $game"] = null }
}
