package com.K1rAQu.Machlator

import android.os.Build

/** The runtime's on/off variables with a name and a line of explanation: DebugWindows.runtimeSwitches. */
internal object MacSwitches {
    /** [value] is what the variable gets when the switch is changed from what the runtime does by itself ([onByDefault]). */
    class Switch(val name: String, val value: String, val title: String, val note: String, val onByDefault: Boolean = false)

    private fun on(name: String, title: String, note: String) = Switch("MACHLATOR_$name", "0", title, note, true)
    private fun off(name: String, title: String, note: String, value: String = "1") = Switch("MACHLATOR_$name", value, title, note)

    /** What decides which switches are on by themselves: a Turnip driver, a console's game packed for the Mac, a Unity game made for Windows. */
    class Here(val turnip: Boolean = false, val console: Boolean = false, val windowsPad: Boolean = false)

    fun of(bundleId: String, here: Here = Here()): List<Pair<String, List<Switch>>> {
        val lrz = GameProfiles.hangsWithLrz(bundleId)
        val flickers = GameProfiles.flickersWithPreamble(bundleId, Build.SOC_MODEL)
        val cronos = here.turnip && GameProfiles.isCronos(bundleId)
        /** One that Cronos has on by itself with Turnip. */
        fun forCronos(name: String, title: String, note: String, itself: Boolean = cronos) = if (itself) on(name, title, note) else off(name, title, note)
        return listOf(
            "Shaders" to listOf(
                off("SHADER_AUDIT", "Log shader warnings", "And keep each such shader."),
                off("AIR_STATIC_INIT_TRACE", "Log fixed values in shaders", ""),
                off("BUILD_ALL_PIPELINES", "Prepare everything the game makes", "Also what it never drew with."),
                off("DRAW_TRAIL", "Log what was drawn last", "For games that end because the GPU hangs. Leave \"Mark every step of the GPU\" off."),
                Switch(RuntimeVars.TURNIP_NOLRZ, if (lrz) "0" else "1", "No early depth test", if (lrz) "Turnip: this game hangs with that test." else
                    "Turnip: worth a try if the GPU hangs. May be slower.", lrz),
                Switch(RuntimeVars.TURNIP_NOPREAMBLE, if (flickers) "0" else "1", "No work ahead in shaders", if (flickers) "Turnip: this game's ground flickers with it." else
                    "Turnip: worth a try if surfaces flicker. May be slower.", flickers),
                if (cronos) off("TURNIP_HELPER_TEX", "Keep helper pixels", "Turn it on if the GPU crashes. Slower.")
                else on("TURNIP_HELPER_TEX", "Keep helper pixels", "Turnip on Adreno 8xx: without it some games crash the GPU."),
                off("TURNIP_LOOP_UBO", "Read lists from the GPU's fast memory", "Turnip: may be faster. All shaders are made again."),
                on("OCCLUSION_QUERIES", "Leave out hidden objects", "The GPU tells the game what is behind something else."),
                off("TEXBUF_CHECK", "Shaders check their own reads", "Turnip: slower. Worth a try when models are torn."),
                off("SERIAL_COMPUTE", "One calculation after the other", "Worth a try when the picture flickers."),
                off("ONLY_DRAWN", "Prepare only what is drawn", "Less heat, but new things may appear a moment late."),
                off("ROW_LOADS", "Read whole rows at once", "May be faster. All shaders are made again."),
                off("JOINED_READS", "Read models in one go", "Games made from Direct3D: may be faster. Turn it off if models look broken."),
                off("SUBMIT_THREAD", "Hand work to the GPU on its own thread", "Turnip: may be faster."),
                off("GRID_CONSTANT", "Fewer checks in calculations", "May be faster. The game stutters more at first."),
                off("HELPER_END_SWAP", "Keep helper pixels in one step", "Turnip on Adreno 8xx: may be faster. Turn it off if the picture breaks."),
                if (here.console) on("HONEST_NAN", "Exact handling of impossible numbers", "As the console does it.")
                else off("HONEST_NAN", "Exact handling of impossible numbers", "Against coloured or black squares. A little slower."),
                forCronos("VOLUMES_DIRECT", "Draw light in smoke directly", "May be faster. Turn it off if the world gets dark."),
                off("ZONE_BLOCKS", "Take large memory blocks one by one", "Only if a game began to crash after an update.", "0"),
                off("JOIN_PASSES", "Join drawing steps", "May be faster. Look at the edges of the picture."),
                forCronos("VIS_MARK", "Note what is seen while drawing", "Unreal Engine: may be faster. Turn it off if things vanish near walls."),
                forCronos("DRAW_MERGE", "Draw fog in fewer steps", "Unreal Engine 5: may be faster. Turn it off if fog looks wrong."),
                off("PASS_OVERLAP", "Overlap drawing steps", "Mali: may be faster. Look for shapes that flicker."),
                off("COMPRESS_MIPS", "Compress glow and reflections", "Adreno: may be faster. Look for coloured blocks."),
                off("MALI_CONST_HOIST", "Read constants where they are used", "Mali with the phone's own driver: may be faster.", "0"),
                // Allulator's build leaves this wait out by itself and drops the fences with Turnip (engines/PATCHES.md).
                off("HOST_PROLOGUE", "Wait for the processor before calculations", "Worth a try when the picture breaks."),
                on("SG_FENCE_DROP", "Skip waits the driver makes anyway", "Turnip: a little faster."),
            ) + (if (!GameProfiles.isCyberpunk(bundleId)) emptyList() else listOf(
                off("PROBE_SKIP", "Skip the hidden views of braindances", "Faster. Look for missing reflections."),
                off("AO_TILE", "Soft shadows in smaller blocks", "May be faster."),
            )) + (if (!GameProfiles.asksForApple8(bundleId)) emptyList() else listOf(
                off("APPLE8", "Act like an Apple M2", "The game may draw small shapes in one step instead of two."),
            )) + (if (!GameProfiles.isBaldursGate3(bundleId)) emptyList() else listOf(
                on("BG3_SLICES", "Constants apart for each thread", "Turn it off if things show another one's surface for a moment."),
                on("BG3_PATCHES", "Faster game code", "Off: the game runs as it was made, slower."),
            )) + (if (!GameProfiles.isDeathStranding(bundleId)) emptyList() else listOf(
                on("QUEUE_AHEAD", "Find out early what is visible", "Faster. Turn it off if things vanish. Not with added frames or low latency."),
            )),
            "Picture" to listOf(
                on("SPLIT_PASS", "Reflections in two halves", "No Man's Sky: faster."),
                on("SKIP_COPY_WAIT", "Don't wait for every texture", "No Man's Sky: worlds load with fewer stops."),
                on("SPARE_BAKES", "Skip textures above the limit", "No Man's Sky with a lower texture quality."),
                off("BINDLESS_FALLBACK", "Show missing textures in magenta", "", "magenta"),
                off("SWAP_CLEAR", "Show undrawn places in magenta", ""),
                off("NO_DEPTH", "No depth test on the screen", "Tells why a picture is black."),
                off("NO_BLEND", "No transparency", "Shows what was drawn invisible."),
                on("EVENT_ORDER", "Keep the order the game asks for", "In games that send work to the GPU in two queues."),
                on("JOIN_SUBMITS", "Send work in larger parts", "In games that send work to the GPU in two queues."),
                on("A8_FORMAT", "Exact transparency", "Turn it off if shadows, text or smoke look wrong."),
                on("CHECKED_ACCESS", "Read shared numbers once", "Games made from Direct3D: faster."),
                on("FIELD_CHECKS", "Fewer checks of the same data", "Games made from Direct3D: faster. Turn it off if objects or light look wrong."),
                on("MSAA", "Smooth edges when the game asks for them", "Turn it off if the picture breaks or the game is slow."),
                off("EMPTY_FRAGMENT", "Leave out what shadows don't need", "Turnip: may be faster, but can flash or crash."),
                on("PREROTATE", "Draw the picture already turned", "Turn it off if the phone restarts or shows nothing at the first picture."),
                on(RuntimeVars.FAST_DISPLAY.removePrefix("MACHLATOR_"), "Ask for the fastest screen", "Off: the screen keeps the rate it has."),
                off("EVEN_PRESENTS", "Show every frame equally long", "With a limit of frames per second: smoother, but a little later."),
                off("VRS", "One colour for 2 × 2 pixels", "Faster and softer. Menus stay sharp."),
                off("VRS_4X4", "One colour for 4 × 4 pixels", "Much softer. Counts instead of 2 × 2."),
                on("MESH_SHADERS", "Mesh shaders by the driver", "Grass, leaves and ground in some games. Turn it off if they look wrong."),
                on("MESH_FALLBACK", "Mesh shaders without the driver", "When the driver has none. Off: those things are missing."),
                off("MOVIE_NETWORK", "Improve films as the console does", "$CONSOLE Slow."),
                on("SHADERS_AHEAD", "Prepare shaders as soon as they are loaded", CONSOLE),
                on("SHADERS_STEADY", "Prepare them one by one", "$CONSOLE Less heat."),
                on("LIMIT_AT_PRESENT", "Limit the frames when they are shown", "$CONSOLE More even."),
                on("METAL4_SCALER", "Enlarge the picture with MetalFX", CONSOLE),
                on("METAL4_DLSS", "Enlarge the picture in place of DLSS", CONSOLE),
            ),
            "Memory" to listOfNotNull(
                on("DRIVER_HEAP", "Fast memory for the driver", "Turnip: turn it off to compare if the game crashes."),
                on("ENGINE_OBJECTS", "Free the engine's objects", "Unreal Engine 4 and 5: keeps textures sharp."),
                off("HEAP_SCAN", "Log how much memory is used", "Every 30 seconds, with a short stop."),
                // A game with a memory profile has this one among its everyday settings.
                if (GameProfiles.hasMemoryProfile(bundleId)) null else Switch(RuntimeVars.SPARSE_HEAPS, "1", "Take memory only where it is used",
                    "Turnip: for games that reserve far more than they need."),
                off("SPARSE_KEEP", "Keep memory once taken", "Only with the switch for memory where it is used."),
                off("SPARSE_SYNC", "Wait before memory changes", "Only with the switch for memory where it is used. Slower."),
                on("HEAP_RANGES", "One address for each large block", "Only with the switch for memory where it is used."),
                on("PACK_MAPS", "Keep small blocks side by side", "Without it a long game can run out of blocks."),
                off("LAZY_CODE", "Load the game's code when it is needed", "Less memory, with tiny stops."),
                off("ARGS_RING_LEAN", "Fewer spare lists for the GPU", "16 to 32 MB less memory."),
                on("BC_SMALL", "Small formats for light and sky", "Mali: turn it off if such surfaces look wrong."),
                off("BC_DECODE", "Convert textures as for a Mali", "Adreno: only to compare. Loading takes longer."),
                off("MEM_RESERVE_MIB", "Always keep 1 GB free", "For a game that Android closes. Many games then end by themselves.", "1024"),
                forCronos("KEEP_MEMORY", "Keep freed memory for a minute", "Fewer short stops while textures load."),
                forCronos("HEAP_RESERVE", "Make large blocks ahead", "Fewer stops in new areas. For phones with much memory.", cronos && MacPrefs.deviceRamMb >= 14 * 1024),
                on("FACTORY_OBJECTS", "Free what was read", CONSOLE),
                on("MEMORY_TWICE", "Memory in two places at once", "$CONSOLE Many need it."),
            ),
            "Processor" to listOf(
                off("FSR4_NPU_LOG", "Log everything about the AI processor", "", "2"),
                off("CLOCK_SPIN", "Let threads wait at full speed", "As before. Keeps a core busy."),
                forCronos("CLOCK_STARVED", "Higher GPU clock while it waits", "May be faster. Hotter, and the battery drains sooner."),
            ),
            "Controller" to listOf(
                Switch(RuntimeVars.PAD_XINPUT_ORDER, if (here.windowsPad) "0" else "1", "Buttons in the order of Windows",
                    "Unity games made for Windows. Change it when the wrong buttons answer.", here.windowsPad),
            ),
            "OpenGL" to listOf(
                on("GL_ERRORS", "Log OpenGL errors", ""),
                Switch("ZINK_DEBUG", "noshobj,nobgc", "Prepare shaders whole", "Worth a try if the GPU hangs while a world loads."),
                off("GL_PROBE", "Try OpenGL once", "Writes to the log what it is."),
            ),
            "Crashes" to listOf(
                off("LOOP_GUARD", "End loops that never stop", "When the picture freezes and the game closes. The log names the shader."),
                on("ARM_FIXES", "Go around the driver's mistakes", "Mali with the phone's own driver. Shaders are made again after a change."),
                on("UNCACHED_ATOMICS", "Safe locks in the GPU's memory", "Mali and Xclipse: without it some games close or restart the phone."),
                off("MALI_COUNTERS", "Log the load of the GPU", "Mali: few phones allow it."),
                off("ADDRESS_REPORT", "Name what the GPU was reading", "In the log, when the driver fails."),
                on("GPU_FAULT_GO_ON", "Go on after a GPU error", "Turnip: the picture may be wrong for a moment."),
                off("RECORD_SURFACE", "Record video the old way", "Only to compare."),
                off("TRACE_SIGNALS", "Log errors the game handles itself", ""),
                off("HEAP_GUARD", "Watch small memory blocks", "For crashes at a different place every time. Slower."),
            ),
        )
    }

    private const val CONSOLE = "Console games packed for the Mac."

    fun values(text: String): Map<String, String> = LogStorage.parseEnvVars(text).associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun nameOf(line: String): String = line.trim().removePrefix("export ").substringBefore('=').trim()

    private fun names(bundleId: String) = of(bundleId).flatMap { it.second }.map { it.name }.toSet()

    /** The lines of the variables text that no switch stands for. */
    fun others(text: String, bundleId: String): String = names(bundleId).let { n -> text.lines().filter { it.isNotBlank() && nameOf(it) !in n } }.joinToString("\n")

    /** [typed] in place of [others]; the switches keep theirs, unless it was typed there. */
    fun merge(stored: String, typed: String, bundleId: String): String {
        val n = names(bundleId)
        val mine = typed.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val named = mine.map { nameOf(it) }.toSet()
        return (stored.lines().filter { nameOf(it) in n && nameOf(it) !in named } + mine).joinToString("\n")
    }
}
