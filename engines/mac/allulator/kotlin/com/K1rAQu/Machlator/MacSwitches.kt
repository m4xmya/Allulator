package com.K1rAQu.Machlator

/** The runtime's on/off variables with a name and a line of explanation: MainActivity.runtimeSwitches, without the Steam one. */
internal object MacSwitches {
    /** [value] is what the variable gets when the switch is changed from what the runtime does by itself ([onByDefault]). */
    class Switch(val name: String, val value: String, val title: String, val note: String, val onByDefault: Boolean = false)

    private fun on(name: String, title: String, note: String) = Switch("MACHLATOR_$name", "0", title, note, true)
    private fun off(name: String, title: String, note: String, value: String = "1") = Switch("MACHLATOR_$name", value, title, note)

    fun of(bundleId: String): List<Pair<String, List<Switch>>> {
        val lrz = GameProfiles.hangsWithLrz(bundleId)
        return listOf(
            "Shaders" to listOf(
                off("SHADER_AUDIT", "Log shader warnings", "And keep each such shader."),
                off("AIR_STATIC_INIT_TRACE", "Log fixed values in shaders", ""),
                off("BUILD_ALL_PIPELINES", "Prepare everything the game makes", "Also what it never drew with."),
                off("DRAW_TRAIL", "Log what was drawn last", "For games that end because the GPU hangs. Leave \"Mark every step of the GPU\" off."),
                Switch(RuntimeVars.TURNIP_NOLRZ, if (lrz) "0" else "1", "No early depth test", if (lrz) "Turnip: this game hangs with that test." else
                    "Turnip: worth a try if the GPU hangs. May be slower.", lrz),
                off("TURNIP_NO_OVERLAP", "Separate registers", "Turnip: a test for GPU crashes."),
                off("TURNIP_ONE_WAVE", "One group of pixels at a time", "Turnip: the stricter form of it. Much slower."),
                on("TURNIP_HELPER_TEX", "Keep helper pixels", "Turnip on Adreno 8xx: without it some games crash the GPU."),
                off("TURNIP_NO_SCALAR_ALU", "No shared registers", "Turnip: a test for GPU crashes. All shaders are made again."),
                on("OCCLUSION_QUERIES", "Leave out hidden objects", "The GPU tells the game what is behind something else."),
                off("KEEP_PIPELINES", "Never delete shaders", "Turnip: a test for GPU crashes. Uses more and more memory."),
                off("TEXBUF_CHECK", "Shaders check their own reads", "Turnip: slower. Worth a try when models are torn."),
                off("SERIAL_COMPUTE", "One calculation after the other", "Worth a try when the picture flickers."),
            ),
            "Picture" to listOf(
                on("SPLIT_PASS", "Reflections in two halves", "No Man's Sky: faster."),
                on("SKIP_COPY_WAIT", "Don't wait for every texture", "No Man's Sky: worlds load with fewer stops."),
                on("SPARE_BAKES", "Skip textures above the limit", "No Man's Sky with a lower texture quality."),
                off("BINDLESS_FALLBACK", "Show missing textures in magenta", "", "magenta"),
                off("SWAP_CLEAR", "Show undrawn places in magenta", ""),
                off("NO_DEPTH", "No depth test on the screen", "Tells why a picture is black."),
                off("NO_BLEND", "No transparency", "Shows what was drawn invisible."),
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
            ),
            "Processor" to listOf(
                off("FSR4_NPU_LOG", "Log everything about the AI processor", "", "2"),
                off("CLOCK_SPIN", "Let threads wait at full speed", "As before. Keeps a core busy."),
            ),
            "OpenGL" to listOf(
                on("GL_ERRORS", "Log OpenGL errors", ""),
                Switch("ZINK_DEBUG", "noshobj,nobgc", "Prepare shaders whole", "Worth a try if the GPU hangs while a world loads."),
                off("GL_PROBE", "Try OpenGL once", "Writes to the log what it is."),
            ),
            "Crashes" to listOf(
                off("ADDRESS_REPORT", "Name what the GPU was reading", "In the log, when the driver fails."),
                off("INDIRECT_PLAIN", "Also give empty draws to the GPU", "Turnip: only to compare."),
                off("INDIRECT_COUNT", "Let the GPU leave out empty draws", "Turnip: a test for games that hang."),
                off("SCHEDULED_LATE", "Wait for earlier work before showing", "Only to compare."),
                off("TRACE_SIGNALS", "Log errors the game handles itself", ""),
                off("HEAP_GUARD", "Watch small memory blocks", "For crashes at a different place every time. Slower."),
            ),
        )
    }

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
