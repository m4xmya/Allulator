package com.allulator.retro

import android.content.Context
import com.allulator.core.GpuDrivers
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.Topic

/**
 * The rows of a console game's settings: the same on its page, on the page for all games of the console, and in the menu of the running game.
 *
 * @param running the game runs: what counts from the next start says so
 * @param told a setting has changed
 */
internal class Rows(private val ctx: Context, private val v: Values, private val running: Boolean = false, private val told: (String) -> Unit = {}) {
    private val console = v.console
    private val core = v.options.associateBy { it.key }
    /** Rows that are not there: the core has no such setting, or there is nothing to choose. */
    internal val missing = ArrayList<String>()

    private fun put(key: String, value: String) { v[key] = value; told(key) }

    // ---- the core's settings ----

    /** One setting of the core, by its name without the core's own beginning. Null when the core has none of that name. */
    private fun own(name: String, title: String? = null, note: String? = null, start: Boolean = false, label: (Option) -> String = { it.label }): Setting? {
        val o = core[console.option + name] ?: return null.also { missing += name }
        val restart = start || Regex("(?i)\\(restart\\)|restart required|requires? (?:a |core )?restart").containsMatchIn("${o.title} ${o.info}")
        val text = listOf(note ?: o.info.replace(Regex("\\s*\\n\\s*"), " ").trim(), if (restart && (running || note != null)) "Counts from the next start." else "").filter { it.isNotEmpty() }.joinToString(" ")
        val name1 = title ?: o.title.replace(Regex("(?i)\\s*\\(restart\\)"), "")
        if (o.isSwitch) return Setting.Toggle(o.key, name1, text, v[o.key] == o.on) { put(o.key, if (it) o.on else o.off) }
        val values = values(o)
        return if (values.size < 2) null.also { missing += name } else Setting.Choice(o.key, name1, text, values.map { Option(it.value, label(it), it.note) }, v[o.key]) { put(o.key, it) }
    }

    /** What can be chosen: without what the host does not have. The PlayStation 2's core lists the BIOS files it finds. */
    private fun values(o: CoreOption): List<Option> = when (o.key) {
        "armsx2_bios" -> listOf(Option("auto", "The first one that fits")) + Bios.ps2(ctx).map { Option(it.name, it.name) }
        else -> o.values.filter { it.value !in LEFT_OUT[o.key].orEmpty() }
    }

    fun graphics(): List<Setting> = when (console) {
        Console.PS1 -> listOfNotNull(
            own("GPU_ResolutionScale", "Resolution", "How many times the console's own. Higher is sharper and needs more of the phone.") { "${it.value}×" },
            own("GPU_PGXPEnable", "Steady shapes", "Takes away the wobble that 3D games of this console have."),
            own("GPU_TextureFilter", "Texture filter", "Softens the large pixels of textures."),
            own("GPU_TrueColor", "True colors", "More colors than the console had, without its dot pattern."),
            own("GPU_WidescreenHack", "Widescreen", "Shows more of a 3D game at both sides. Choose the 16:9 shape with it. Some games draw errors there."),
            own("GPU_MSAA", "Smooth edges", "") { it.label.replace("-ssaa", "×, whole picture").let { l -> if (l == "1") "Off" else if (l.all(Char::isDigit)) "$l×" else l } },
            own("GPU_DisableInterlacing", "No flicker of thin lines", "Draws every line in every picture."),
            own("Display_CropMode", "Edges of the picture", "What a television hid.") { mapOf("None" to "Show everything", "Overscan" to "Cut what a television hid", "Borders" to "Cut only empty edges")[it.value] ?: it.label },
            own("GPU_Renderer", "Drawn by", "The processor is exact and slow, and has no higher resolution.") { drawnBy(it) },
        )
        Console.PS2 -> listOfNotNull(
            own("upscale", "Resolution", "How many times the console's own. Lower it first when a game is slow.") { it.value.replace('x', '×') },
            own("widescreen_patches", "Widescreen", "For games that have a patch for it. Choose the 16:9 shape with it."),
            own("no_interlacing_patches", "Whole pictures", "For games that have a patch against interlacing: a steadier, sharper picture."),
            own("deinterlacing", "Interlaced pictures", "How the two halves of a picture are put together."),
            own("texture_filtering", "Texture filter"),
            own("anisotropic_filtering", "Sharper ground", "Textures that are seen from the side stay sharp."),
            own("blending_accuracy", "Exact blending", "Higher repairs lights and shadows in some games and costs speed."),
            own("fxaa", "Smooth edges", "Softens the edges in the finished picture."),
            own("renderer", "Drawn by", "The processor is exact and very slow.", start = true) { drawnBy(it) },
        )
        Console.PSP -> listOfNotNull(
            own("internal_resolution", "Resolution", "Higher is sharper and needs more of the phone.") { o -> "${(o.value.substringBefore('x').toIntOrNull() ?: 480) / 480}×, ${o.value.replace("x", " × ")}" },
            own("mulitsample_level", "Smooth edges", "") { if (it.value == "Disabled") "Off" else it.value.drop(1) + "×" },
            own("texture_scaling_level", "Larger textures", "Draws textures larger, with smooth edges. It needs time whenever a new one comes.") { it.label.replace('x', '×') },
            own("texture_filtering", "Texture filter"),
            own("texture_anisotropic_filtering", "Sharper ground", "Textures that are seen from the side stay sharp.") { it.label.replace('x', '×') },
            own("texture_replacement", "Your own textures", "From the folder PSP/TEXTURES of the game's saves."),
            own("software_rendering", "Drawn by the processor", "Exact and very slow.", start = true),
        )
        Console.VITA -> listOfNotNull(
            own("resolutionMultiplier", "Resolution", "How many times the console's own. Higher is sharper, and some games draw errors there.", start = true) { "${it.value.removeSuffix(".0")}×, ${it.label.substringBefore(" (")}" },
            own("screenFilter", "Pixels", "How the picture is made as large as the screen. FXAA and SMAA smooth its edges, FSR sharpens it.") { mapOf("Nearest" to "Plain pixels", "Bilinear" to "Smooth", "Bicubic" to "Smoother")[it.value] ?: it.label },
            own("anisotropicFiltering", "Sharper ground", "Textures that are seen from the side stay sharp.") { if (it.value == "1") "Off" else "${it.value}×" },
            own("highAccuracy", "Exact drawing", "Repairs the picture of some games and costs speed.", start = true) { if (it.value == "true") "On" else "Off" },
            own("importTextures", "Your own textures", "They are brought in on the game's page, under Textures."),
        )
        Console.N64 -> listOfNotNull(
            own("rdp-plugin", "Drawn", "Exact is as the console drew it, and needs a newer phone.", start = true) { if (it.value == "gliden64") "Sharp and fast" else "Exact" },
            own("43screensize", "Resolution, 4:3", "For the sharp way. Higher needs more of the phone.", start = true) { it.value.replace("x", " × ") },
            own("169screensize", "Resolution, wide", "For the sharp way, when the shape is wide.", start = true) { it.value.replace("x", " × ") },
            own("aspect", "Widescreen", "For the sharp way. Choose the 16:9 shape with it.", start = true) { mapOf("4:3" to "Off", "16:9" to "Stretched", "16:9 adjusted" to "Shows more at both sides")[it.value] ?: it.label },
            own("parallel-rdp-upscaling", "Resolution, exact way", "How many times the console's own.", start = true) { it.value.replace('x', '×') },
            own("MultiSampling", "Smooth edges", "For the sharp way.", start = true) { if (it.value == "0") "Off" else "${it.value}×" },
            own("txFilterMode", "Texture filter", "For the sharp way."),
            own("txEnhancementMode", "Larger textures", "For the sharp way. Draws textures larger, with smooth edges."),
            own("txHiresEnable", "Your own textures", "For the sharp way. From the folder hires_texture in the console's system files.", start = true),
        )
        Console.DS -> listOfNotNull(
            own("screen_layout1", "Screens", "How the two lie when the game starts. The SCR button goes to the next way.") { layout(it) },
            own("screen_layout2", "Screens, second way", "") { layout(it) },
            own("screen_layout3", "Screens, third way", "") { layout(it) },
            own("number_of_screen_layouts", "Ways to change between", "") { it.label },
            own("hybrid_ratio", "Size of the large screen", "Where one is larger than the other.") { "${it.value}×" },
            own("screen_gap", "Room between the screens", "A real one has about 90. Only where they lie one above the other.") { if (it.value == "0") "None" else it.value },
            own("show_cursor", "Show where it is touched", "") { mapOf("disabled" to "Never", "touching" to "While touching", "timeout" to "For a moment", "always" to "Always")[it.value] ?: it.label },
        )
        Console.N3DS -> listOfNotNull(
            own("resolution_factor", "Resolution", "How many times the console's own. Lower it first when a game is slow.") { "${it.value}×" },
            own("layout_option", "Screens", "How the two lie. The SCR button changes which one is the large one.") { mapOf("default" to "One above the other", "single_screen" to "Only one", "large_screen" to "One large, one small", "side_by_side" to "Side by side")[it.value] ?: it.label },
            own("large_screen_proportion", "Size of the large screen", "Where one is larger than the other.") { "${it.value.trimEnd('0').trimEnd('.')}×" },
            own("texture_filter", "Larger textures", "Draws textures with smooth edges."),
            own("texture_sampling", "Texture filter", "") { mapOf("GameControlled" to "As the game wants", "NearestNeighbor" to "Plain pixels", "Linear" to "Smooth")[it.value] ?: it.label },
            own("render_3d", "3D", "For glasses, or for a phone in front of both eyes.") { mapOf("off" to "Off", "side-by-side" to "Side by side", "side-by-side-full" to "Side by side, whole", "anaglyph" to "Red and cyan glasses", "interlaced" to "Every other line",
                "reverse-interlaced" to "Every other line, turned", "cardboard" to "Phone in glasses")[it.value] ?: it.label },
            own("factor_3d", "How deep the 3D is", "") { "${it.value} %" },
            own("custom_textures", "Your own textures", "From the folder load/textures of the console's saves."),
        )
        Console.GAMECUBE -> listOfNotNull(
            own("efb_scale", "Resolution", "How many times the console's own. Lower it first when a game is slow.") { "${it.value}×" },
            own("widescreen_hack", "Widescreen", "Shows more of a 3D game at both sides. Choose the 16:9 shape with it. Some games draw errors there."),
            own("anti_aliasing", "Smooth edges", "") { it.label.replace("x ", "× ").replace("MSAA", "edges only").replace("SSAA", "whole picture").let { l -> if (l == "None") "Off" else l } },
            own("max_anisotropy", "Sharper ground", "Textures that are seen from the side stay sharp.") { it.label.replace("1x (Off)", "Off").replace('x', '×') },
            own("force_texture_filtering_mode", "Texture filter", "") { mapOf("0" to "As the game wants", "1" to "Plain pixels", "2" to "Smooth")[it.value] ?: it.label },
            own("force_true_color", "True colors", "More colors than the console had, without its dot pattern."),
            own("disable_copy_filter", "Sharp picture", "Leaves out the console's own softening against flicker."),
            own("pixel_lighting", "Finer light", "Light for each point. Some games draw errors there."),
            own("load_custom_textures", "Your own textures", "From the folder User/Load/Textures of the console's saves."),
        )
        Console.GBC -> listOfNotNull(
            own("gb_model", "Console", "Which Game Boy it is.", start = true) { mapOf("Autodetect" to "The one the game is for")[it.value] ?: it.label },
            own("gb_colors", "Colors of the oldest games", "They have none of their own."),
            own("gb_colors_preset", "Their colors by the game", "Known games get the colors a later console gave them.", start = true) { mapOf("0" to "The ones chosen above", "1" to "Of the Game Boy Color", "2" to "Of the Super Game Boy", "3" to "Any that are known")[it.value] ?: it.label },
            own("sgb_borders", "Super Game Boy frames", "Some games bring a picture to go around theirs. Only when the console is a Super Game Boy.", start = true),
        )
        Console.GBA -> emptyList()
    }

    /** One of the ways the two screens of a DS lie. */
    private fun layout(o: Option): String = mapOf("top-bottom" to "One above the other", "bottom-top" to "One above the other, turned", "left-right" to "Side by side", "right-left" to "Side by side, turned", "top" to "Only the upper",
        "bottom" to "Only the lower", "largescreen-top" to "Upper one large", "largescreen-bottom" to "Lower one large")[o.value] ?: o.label

    private fun drawnBy(o: Option) = when (o.value) { "Vulkan" -> "The GPU"; "Software" -> "The processor"; "Auto" -> "Automatic"; else -> o.label }

    fun speed(): List<Setting> = when (console) {
        Console.PS1 -> listOfNotNull(
            own("CPU_Overclock", "Speed of the console's processor", "Over 100 % games that slow down by themselves run smoother. Some break.") { "${it.value} %" },
            own("CDROM_ReadSpeedup", "Faster disc", "Shorter loading. Some games break.") { "${it.value}×" },
            own("CDROM_SeekSpeedup", "Faster search on the disc", "") { if (it.value == "0") "At once" else "${it.value}×" },
            own("CDROM_LoadImageToRAM", "Read the whole disc at the start", "For a slow memory card.", start = true),
        )
        Console.PS2 -> listOfNotNull(
            own("ee_cycle_rate", "Speed of the console's processor", "Lower helps a slow phone, higher makes games smoother that slow down by themselves."),
            own("ee_cycle_skip", "Skip work of the processor", "Faster, but pictures may be missing.") { mapOf("disabled" to "Off", "mild" to "A little", "moderate" to "More", "maximum" to "Most")[it.value] ?: it.label },
            own("hw_download_mode", "Pictures the game reads back", "Not doing it is faster and breaks some effects.") { mapOf("Accurate" to "Exact", "Disable Readbacks" to "Leave most out",
                "Unsynchronized" to "Do not wait", "Disabled" to "None")[it.value] ?: it.label },
            own("vu1_thread", "Vector unit on a core of its own", "Faster in nearly every game."),
            own("instant_vu1", "Vector unit at once", "Faster. A few games need it off."),
        )
        Console.PSP -> listOfNotNull(
            own("frameskip", "Leave out pictures", "Faster, less smooth.") { if (it.value == "disabled") "None" else it.label },
            own("auto_frameskip", "Only when it is too slow", "Leaves out pictures only when they are needed."),
            own("locked_cpu_speed", "Speed of the console's processor", "Games that slow down by themselves run smoother with more. Some break.") { if (it.value == "disabled") "As the game wants" else it.value.replace("MHz", " MHz") },
            own("skip_buffer_effects", "Leave out effects", "Much faster. Many games lose effects or show nothing."),
            own("skip_gpu_readbacks", "Do not read pictures back", "Faster. Some effects are missing."),
            own("lower_resolution_for_effects", "Effects in a lower resolution", ""),
            own("inflight_frames", "Pictures prepared ahead", "Fewer answer faster, more are smoother."),
        )
        Console.VITA -> listOfNotNull(
            own("disableSurfaceSync", "Do not read pictures back", "Much faster. A few games need them for effects or show nothing."),
            own("asyncPipelineCompilation", "Do not wait for shaders", "Less stutter. Things may be missing for a moment."),
            own("memoryMapping", "Memory shared with the GPU", "Faster and more exact. Try another one, or Off, when a game closes or draws errors.", start = true) { if (it.value == "disabled") "Off" else it.label },
            own("cpuOpt", "Faster processor code", "Off is only for games that fail with it.", start = true),
            own("turboMode", "Keep the GPU at full speed", "Smoother, and it takes more battery."),
            own("fileLoadingDelay", "Slower loading", "For the few games that load too fast for themselves.") { if (it.value == "0") "Off" else it.label },
        )
        Console.N64 -> listOfNotNull(
            own("CountPerOpDenomPot", "Speed of the console's processor", "Higher makes games smoother that slow down by themselves. Some break.", start = true) { if (it.value == "0") "Its own" else "Step ${it.value}" },
            own("Framerate", "Pictures a second", "Full speed is for games that were held back. Some run too fast.", start = true) { if (it.value == "Original") "As the console" else "Full speed" },
            own("ThreadedRenderer", "Draw on a core of its own", "For the sharp way. Faster on some phones.", start = true),
            own("EnableCopyColorToRDRAM", "Pictures the game reads back", "For the sharp way. Off is faster and breaks some effects.") { mapOf("Off" to "Off", "Sync" to "At once, exact", "Async" to "One picture later", "TripleBuffer" to "Two pictures later")[it.value] ?: it.label },
            own("rsp-plugin", "Sound and geometry", "Exact is slow. Off for most games.", start = true) { mapOf("hle" to "Fast", "parallel" to "Exact", "cxd4" to "Exact, slowest")[it.value] ?: it.label },
        )
        Console.DS -> listOfNotNull(
            own("jit_enable", "Fast processor", "Off is only for games that fail with it.", start = true),
            own("threaded_renderer", "Draw on a core of its own", "Faster in nearly every game."),
        )
        Console.N3DS -> listOfNotNull(
            own("cpu_clock_percentage", "Speed of the console's processor", "Lower helps a slow phone, higher makes games smoother that slow down by themselves. Some break.") { "${it.value} %" },
            own("shaders_accurate_mul", "Exact shaders", "Off is faster and draws errors in some games."),
            own("use_hw_shader", "Shaders on the GPU", "Off is exact and very slow."),
            own("use_disk_shader_cache", "Keep the shaders", "Less stutter from the second start on."),
            own("use_cpu_jit", "Fast processor", "Off is only for games that fail with it.", start = true),
        )
        Console.GAMECUBE -> listOfNotNull(
            own("shader_compilation_mode", "New shaders", "What happens while one is made.") { mapOf("0" to "The game waits", "1" to "A large one for all, slower", "2" to "A large one until it is there", "3" to "Leave the thing out until it is there")[it.value] ?: it.label },
            own("cpu_clock_rate", "Speed of the console's processor", "Lower helps a slow phone, higher makes games smoother that slow down by themselves. Some break.") { it.label },
            own("main_cpu_thread", "Two cores", "Processor and pictures each on a core of its own. Off is for games that hang with it.", start = true),
            own("fast_disc_speed", "Faster disc", "Shorter loading. Some games break."),
            own("efb_to_texture", "Effects stay on the GPU", "Faster. Some games need it off for an effect."),
            own("efb_access_enable", "The game reads its pictures", "Some games need it, and it is slow."),
            own("skip_dupe_frames", "Leave out the same picture", "Nothing is drawn when nothing has changed."),
            own("vi_skip", "Leave out pictures", "Faster, less smooth. Some games break."),
        )
        Console.GBC, Console.GBA -> listOfNotNull(
            own("frameskip", "Leave out pictures", "Faster, less smooth.") { if (it.value == "0") "None" else it.label },
            if (console == Console.GBA) own("idle_optimization", "Skip waiting", "Saves battery: the processor does nothing while the game only waits.") { mapOf("Remove Known" to "In known games", "Detect and Remove" to "In all games", "Don't Remove" to "Off")[it.value] ?: it.label } else null,
        )
    }

    fun system(): List<Setting> = when (console) {
        Console.PS1 -> listOfNotNull(own("Console_Region", "Region of the console", "Automatic takes the disc's.", start = true), own("BIOS_PatchFastBoot", "Skip the start screen", "", start = true))
        Console.PS2 -> listOfNotNull(own("fast_boot", "Skip the start screen", "", start = true), own("bios", "BIOS", "", start = true))
        Console.PSP -> listOfNotNull(own("language", "Language", "What the console tells the game."), own("button_preference", "Button to agree", "Cross in the West, circle in Japan."), own("psp_model", "Model", "", start = true))
        Console.VITA -> listOfNotNull(own("sysLang", "Language", "What the console tells the game.", start = true), own("sysButton", "Button to agree", "Cross in the West, circle in Japan.", start = true),
            own("pstvMode", "As a PlayStation TV", "The console for a television: with L2, R2, L3 and R3, and for up to four players.", start = true))
        Console.N64 -> listOfNotNull(own("ForceDisableExtraMem", "Without the Expansion Pak", "A few older games fail with the larger memory.", start = true), own("pak1", "In the first controller", "What saves or what shakes.", start = true) { pak(it) },
            own("pak2", "In the second controller", "", start = true) { pak(it) })
        Console.DS -> listOfNotNull(
            own("firmware_language", "Language", "What the console tells the game.", start = true) { if (it.value == "auto") "The phone's" else if (it.value == "default") "As in your own firmware" else it.label },
            own("console_mode", "Console", "The DSi needs the files of a real one.", start = true) { mapOf("auto" to "The one the game is for", "dsi" to "DSi")[it.value] ?: it.label },
            own("boot_mode", "Start", "The console's own menu needs the files of a real one.", start = true) { if (it.value == "direct") "The game at once" else "The console's menu" },
            own("slot2_device", "In the second slot", "", start = true) { if (it.value == "auto") "What the game wants" else it.label },
            own("network_mode", "Online", "Over the phone's connection, to servers that players keep up. Nintendo's own are gone.", start = true) { if (it.value == "disabled") "Off" else "On" },
        )
        Console.N3DS -> listOfNotNull(own("language_value", "Language", "What the console tells the game.", start = true), own("region_value", "Region of the console", "Automatic takes the game's.", start = true) { if (it.value == "Auto") "Automatic" else it.label },
            own("is_new_3ds", "Model", "", start = true))
        Console.GAMECUBE -> listOfNotNull(own("language", "Language", "What the console tells the game. Only games from Europe ask for it.", start = true),
            own("progressive_scan", "Whole pictures", "Games that ask for it get a steadier picture.", start = true), own("pal60", "60 pictures in games from Europe", "", start = true))
        Console.GBC, Console.GBA -> listOfNotNull(own("use_bios", "Use your own BIOS", "When it is there.", start = true), own("skip_bios", "Skip the start screen", "", start = true))
    }

    fun controller(): List<Setting> = when (console) {
        Console.PS1 -> listOfNotNull(
            own("Controller1_ForceAnalog", "Sticks from the start", "Off for the oldest games, which know no sticks: there the left stick is the D-pad."),
            own("ControllerPorts_MultitapMode", "More than two players", "The adapter for four controllers.", start = true) { ports(it.value) ?: it.label },
            own("Controller_EnableRumble", "Vibration of the games", ""),
        )
        Console.PS2 -> listOfNotNull(own("multitap", "More than two players", "The adapter for four controllers.", start = true) { ports(it.value) ?: it.label })
        Console.PSP -> listOfNotNull(own("analog_sensitivity", "Reach of the stick", "Higher reaches the edge sooner.") { "${it.value}×" })
        Console.VITA -> listOfNotNull(own("controllerAnalogMultiplier", "Reach of the sticks", "Higher reaches the edge sooner.") { "${it.value.removeSuffix(".0")}×" }, own("disableMotion", "No motion", "The game does not feel how the phone or the controller is held."))
        Console.N64 -> listOfNotNull(own("astick-sensitivity", "Reach of the stick", "Higher reaches the edge sooner.") { "${it.value} %" }, own("astick-deadzone", "Rest of the stick", "How far it can move before the game feels it.") { "${it.value} %" },
            own("alt-map", "C buttons on a controller", "On: also on B, Y, LB and RB. The right stick has them always, and the shoulder buttons move to LT and RT.", start = true))
        Console.DS -> listOfNotNull(
            own("mic_input", "Microphone", "What the game hears.") { mapOf("silence" to "Nothing", "blow" to "Blowing", "noise" to "Noise", "microphone" to "The phone's own")[it.value] ?: it.label },
            own("mic_input_active", "Microphone button", "") { mapOf("hold" to "Listens while it is held", "toggle" to "Turns it on and off", "always" to "Not needed, it always listens")[it.value] ?: it.label },
            own("touch_mode", "Touching the lower screen", "With the finger, or with the right stick of a controller.") { mapOf("joystick" to "The stick", "touch" to "The finger", "auto" to "Both")[it.value] ?: it.label },
            own("rumble_intensity", "Vibration", "") { it.label }, own("solar_sensor_host_sensor", "Light sensor", "The few games with one feel the light at the phone."),
        )
        Console.N3DS -> listOfNotNull(
            own("analog_function", "Right stick", "") { mapOf("c_stick_and_touchscreen" to "Its own and touching", "touchscreen_pointer" to "Touches the lower screen", "c_stick" to "Its own")[it.value] ?: it.label },
            own("analog_deadzone", "Rest of the sticks", "How far they can move before the game feels it.") { "${it.value} %" },
            own("enable_motion", "Motion", "The game feels how the phone is held."), own("motion_sensitivity", "How strong it feels motion", "") { it.label },
            own("input_type", "Microphone", "What the game hears.") { mapOf("auto" to "The phone's own", "frontend" to "The phone's own, always", "none" to "Nothing", "static_noise" to "Noise")[it.value] ?: it.label },
        )
        Console.GAMECUBE -> listOfNotNull(own("enable_rumble", "Vibration of the games", ""))
        Console.GBC, Console.GBA -> listOfNotNull(
            own("solar_sensor_level", "Light sensor", "The few games with one feel the light at the phone, or this much.") { if (it.value == "sensor") "The phone's own" else it.label },
            if (console == Console.GBA) own("force_gbp", "Vibration of the games", "A few shake a controller as they did on a television.", start = true) else null,
        )
    }

    private fun pak(o: Option) = mapOf("none" to "Nothing", "memory" to "Memory for saves", "rumble" to "Vibration", "transfer" to "A Game Boy game")[o.value] ?: o.label

    private fun ports(value: String) = mapOf("disabled" to "Off", "port1only" to "In port 1", "port1" to "In port 1", "port2only" to "In port 2", "port2" to "In port 2",
        "bothports" to "In both", "both" to "In both")[value.lowercase()]

    /** Every setting the core has, in its own words and order. */
    fun everything(): List<SettingsSection> = v.options.groupBy { it.group }.map { (group, all) ->
        SettingsSection(Topic.ADVANCED, GROUPS[group] ?: group.replaceFirstChar(Char::uppercase), all.filter { shown(it.key) }.mapNotNull { own(it.key.removePrefix(console.option)) })
    }.filter { it.items.isNotEmpty() } + listOfNotNull(modules())

    /** The PS Vita's own modules, once its system files are there. */
    private fun modules(): SettingsSection? {
        val all = if (console == Console.VITA) VitaSystem.modules(ctx) else emptyList()
        val now = VitaConfig.modules(v)
        return if (all.isEmpty()) null else SettingsSection(Topic.ADVANCED, "Modules", all.map { m ->
            Setting.Toggle("module $m", m, "", m in now) { on -> put(VitaConfig.MODULES, (if (on) now + m else now - m).distinct().joinToString(",")) }
        }, "They count from the next start, and only when Modules Mode is not Automatic.")
    }

    // ---- Allulator's own ----

    private fun choice(key: String, title: String, note: String, options: List<Option>, value: String = v[key]) = Setting.Choice(key, title, note, options, value) { put(key, it) }
    private fun toggle(key: String, title: String, note: String = "") = Setting.Toggle(key, title, note, v.on(key)) { put(key, "$it") }

    fun screen(): List<Setting> = listOfNotNull(
        choice(Values.SHAPE, "Shape", "", listOf(Option("0", "As the console has it"), Option("1.3333", "4:3"), Option("1.7778", "16:9"), Option("-1", "The whole screen", "Stretched"))),
        if (console == Console.VITA) null else choice(Values.FILTER, "Pixels", "How the picture is made as large as the screen.", listOf(Option("0", "Smooth"), Option("1", "Sharp"), Option("2", "Plain pixels"), Option("3", "Lines of a television"))),
        toggle(Values.WHOLE, "Only whole sizes", "Every pixel is equally large. The picture may be smaller."),
        Setting.Choice(Values.SIDES, "Beside the picture", "", (if (v.game == null || v[Values.SIDES].isEmpty()) listOf(Option("", "Same as Allulator's setting")) else emptyList()) +
            listOf(Option("0", "Black"), Option("1", "A pattern"), Option("2", "The controls"), Option("3", "Live numbers")), v[Values.SIDES]) { put(Values.SIDES, it) },
        Setting.Toggle(Values.NUMBERS, "Numbers over the game", "Pictures a second and the speed.", numbers(ctx, v)) { put(Values.NUMBERS, "$it") },
    )

    fun sound(): List<Setting> = listOfNotNull(
        Setting.Range(Values.VOLUME, "Volume", "", 0, 100, 5, v.int(Values.VOLUME), "%") { put(Values.VOLUME, "$it") },
        if (console == Console.VITA) null else choice(Values.LATENCY, "Sound ahead", "Less answers faster. More helps when it crackles.", listOf(32, 48, 64, 96, 128, 200).map { Option("$it", "$it ms") }),
        if (console == Console.GBC || console == Console.GBA) own("audio_low_pass_filter", "Softer sound", "Takes away the harsh edge that the small speaker did not have.") else null,
    )

    fun touch(): List<Setting> = listOf(
        choice(Values.TOUCH, "Touch buttons", "", listOf(Option("auto", "Without a controller"), Option("on", "Always"), Option("off", "Never"))),
        Setting.Range(Values.TOUCH_SIZE, "Size", "", 60, 160, 5, v.int(Values.TOUCH_SIZE), "%") { put(Values.TOUCH_SIZE, "$it") },
        Setting.Range(Values.TOUCH_SEEN, "How strong they are seen", "", 10, 100, 5, v.int(Values.TOUCH_SEEN), "%") { put(Values.TOUCH_SEEN, "$it") },
        toggle(Values.TOUCH_TICK, "A tick at each press"),
    )

    /** Null for the PS Vita: its core has one speed. */
    fun fast(): Setting? = if (console == Console.VITA) null else choice(Values.FAST, "Fast forward", "How fast it is when it is on.", listOf(Option("2", "2×"), Option("3", "3×"), Option("4", "4×"), Option("8", "8×"), Option("100", "As fast as it can")))
    fun menuPauses(): Setting = toggle(Values.MENU_PAUSES, "Pause while the menu is open")
    fun keepPlace(): Setting = toggle(Values.KEEP_PLACE, "Keep the place when you leave", "The next start offers to go on from there. It does not take the place of saving in the game.")

    /** The GameCube has two kinds, and they cannot be told apart by their looks. */
    fun cheats(): List<Setting> = listOfNotNull(
        codes(Values.CHEATS, if (console == Console.GAMECUBE) "Action Replay codes" else "Cheat codes"),
        if (console == Console.GAMECUBE) codes(Values.GECKO, "Gecko codes") else null,
    )

    private fun codes(key: String, title: String): Setting = Setting.Text(key, title, when (console) {
        Console.GAMECUBE, Console.N3DS -> "A line with the cheat's name, then its codes, each in a line of its own. They count from the next start."
        Console.N64, Console.DS, Console.GBC, Console.GBA -> "A line with the cheat's name, then its codes, each in a line of its own. " +
            when (console) { Console.N64 -> "GameShark."; Console.DS -> "Action Replay."; Console.GBC -> "GameShark or Game Genie."; else -> "GameShark or Action Replay." }
        Console.PS1 -> "GameShark codes, one cheat in a line, its parts joined with +"
        Console.VITA -> "As in a .psv file: a line with _V1 and the cheat's name, _V0 for one that is off, then its codes, each in a line that begins with $."
        else -> "CWCheat codes, one cheat in a line, its parts joined with +. Turn on Internal Cheats Support too."
    }, v[key], multiline = true) { put(key, it) }

    /** Null for a console that the phone's processor draws. */
    fun driver(): Setting? {
        if (!console.usesGpu) return null
        val drivers = Drivers.list(ctx)
        val usual = Drivers.default(ctx).let { id -> drivers.firstOrNull { it.id == id }?.name ?: PHONE }
        return choice(Values.DRIVER, "GPU driver", "Try another one if the picture is wrong or the game closes. ${if (console == Console.N64) "Only the exact way uses it. " else ""}Counts from the next start.",
            listOf(Option("*", "Same as Allulator's setting", usual), Option(GpuDrivers.SYSTEM, PHONE)) + drivers.map { Option(it.id, it.name, it.version) })
    }

    companion object {
        private const val PHONE = "The phone's own"
        private val GROUPS = mapOf("console" to "Console", "enhancement" to "Better picture", "display" to "Display", "port" to "Controllers and memory cards", "advanced" to "Details",
            "video" to "Picture", "system" to "Console", "performance" to "Speed", "input" to "Controllers", "hacks" to "Speed hacks", "network" to "Network", "audio" to "Sound", "camera" to "Cameras",
            "" to "Console", "gliden64" to "Sharp and fast drawing", "parallel_rdp" to "Exact drawing", "cpu" to "Processor", "core" to "Console", "layout" to "Screens", "screen" to "Screens", "firmware" to "What the console knows of you", "time" to "Clock",
            "osd" to "Notes over the game", "storage" to "Memory card", "graphics" to "Picture", "interface" to "Notes over the game", "sysconf" to "Settings of the console", "sysconf_gc" to "What is plugged in", "graphics_settings" to "Picture",
            "graphics_enhancements" to "Better picture", "graphics_hacks" to "Speed and exactness of the picture", "graphics_gamespecific" to "For single games")

        /** These cores are here with Vulkan only, so no other way to draw can be chosen. The DS's core is built without raw network access. */
        private val LEFT_OUT = mapOf("swanstation_GPU_Renderer" to setOf("OpenGL"), "armsx2_renderer" to setOf("OpenGL"), "ppsspp_backend" to setOf("opengl", "none"), "citra_graphics_api" to setOf("OpenGL"),
            "melonds_network_mode" to setOf("direct"), "melonds_firmware_username" to setOf("melonDS DS"))
        /** What is for glasses in front of both eyes, for the Wii, for people who work on a core, or what Allulator does itself. */
        private val NOWHERE = setOf("ppsspp_vr_mode", "dolphin_vr_mode", "dolphin_emulation_speed", "dolphin_cheats_enabled", "dolphin_renderer", "dolphin_debug_mode_enabled", "dolphin_disc_based_games_boot_to_wii_menu",
            "dolphin_widescreen", "dolphin_sensor_bar_position", "dolphin_alt_gc_ports_on_wii", "dolphin_bluetooth_passthrough", "dolphin_ir_passthrough", "dolphin_call_back_audio_method", "dolphin_skip_gc_bios",
            "citra_use_libretro_save_path", "citra_enable_mouse_touchscreen", "melonds_direct_network_interface", "melonds_show_camera_state")
        private val NOWHERE_LIKE = listOf("dolphin_wii", "dolphin_dsu_", "dolphin_log_", "dolphin_ir_", "dolphin_swing_", "dolphin_hotkey_sideways", "dolphin_hotkey_upright", "dolphin_cheats_import", "dolphin_save_load", "dolphin_libretro_", "dolphin_default_mouse")
        internal fun shown(key: String) = key !in NOWHERE && NOWHERE_LIKE.none { key.startsWith(it) }

        fun sides(ctx: Context, v: Values): Int = v[Values.SIDES].toIntOrNull() ?: SharedDefaults.sideBars(ctx)
        fun numbers(ctx: Context, v: Values): Boolean = v[Values.NUMBERS].toBooleanStrictOrNull() ?: SharedDefaults.overlay(ctx)
    }
}
