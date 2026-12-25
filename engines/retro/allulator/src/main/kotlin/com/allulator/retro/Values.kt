package com.allulator.retro

import android.content.Context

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

    private fun usual(key: String): String = PHONE[key] ?: USUAL[key] ?: Bios.setting(app, console, key) ?: core[key]?.default.orEmpty()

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
            "swanstation_GPU_Renderer" to "Vulkan", "swanstation_GPU_ResolutionScale" to "4",
            "armsx2_renderer" to "Vulkan", "armsx2_upscale" to "2x",
            "ppsspp_backend" to "vulkan", "ppsspp_internal_resolution" to "1440x816",
            "mupen64plus-43screensize" to "1280x960", "mupen64plus-169screensize" to "1920x1080",
            // A phone is held wide: both screens beside each other, then each of them large
            "melonds_screen_layout1" to "left-right", "melonds_screen_layout2" to "largescreen-top", "melonds_screen_layout3" to "largescreen-bottom", "melonds_number_of_screen_layouts" to "3",
            "melonds_show_cursor" to "timeout", "melonds_show_bios_warnings" to "disabled",
            "citra_graphics_api" to "Vulkan", "citra_resolution_factor" to "2", "citra_layout_option" to "side_by_side", "citra_analog_function" to "c_stick",
            "dolphin_efb_scale" to "2", "dolphin_osd_enabled" to "disabled", "dolphin_cheats_import" to "disabled",
        )

        fun forget(ctx: Context, game: String) = Store.of(ctx, "game_$game").clear()
    }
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
