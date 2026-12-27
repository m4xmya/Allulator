package com.K1rAQu.Machlator

import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import kotlin.math.roundToInt

/**
 * The game's own picture settings that can be changed from outside ([GameGraphics]): one choice for all of them, and each by itself as in
 * the menu inside the game. The game takes the saved levels when it starts, and while it runs at once. Only a few games have them.
 */
internal class MacPresets(private val rows: SettingRows, private val groups: List<GameGraphics.Group>, private val s: LiveSettings, private val running: Boolean = false) {
    /** A group in our words: the engine's own have abbreviations and measured times in them. [levels] as in [GameGraphics.Group.levels]. */
    class Words(val title: String, val levels: List<Option>)

    fun rows(population: Boolean): List<Setting> {
        if (groups.isEmpty()) return emptyList()
        if (groups.size == 1) return page(population).single().items
        val now = PRESETS.indices.lastOrNull { p -> groups.all { s.gfxLevel(it) == level(it, p) } }
        return listOfNotNull(
            Setting.Choice("gfx_preset", "Graphics preset", "Lower is faster.",
                PRESETS.mapIndexed { i, name -> Option("$i", name) } + (if (now == null) listOf(Option(OWN, "Your own")) else emptyList()), now?.toString() ?: OWN) { v ->
                v.toIntOrNull()?.let { p -> rows.live("gfx_preset") { groups.forEach { setGfxLevel(it, level(it, p)) } } }
            },
            Setting.Page("gfx_groups", "Shadows, distance and more", "", "", rows.livePage { presets().page(population) }),
        )
    }

    fun page(population: Boolean): List<SettingsSection> = listOf(SettingsSection(Topic.PICTURE, "", groups.map { g ->
        val w = words(g)
        Setting.Choice("gfx_${g.id}", w.title, if (running && g.atStart) "From the next start of the game." else "", w.levels, "${s.gfxLevel(g)}") { v -> v.toIntOrNull()?.let { rows.live("gfx_${g.id}") { setGfxLevel(g, it) } } }
    } + (if (population) listOf(rows.range("gfx_population", "People and traffic", "At 100% the game decides. For those who appear anew.", 0, 100, 5, s.population, "%") {
        this.population = it
    }) else emptyList()), if (running) "Going back to \"$GAME\" may take a new start of the game." else "From the next start of the game."))

    companion object {
        const val OWN = "own"
        val PRESETS = listOf("Lowest", "Low", "Medium", "High", "As the game sets it")

        /** The same share of every group's way from its lowest level to the game's own. */
        fun level(g: GameGraphics.Group, preset: Int): Int = (g.ultra * preset / PRESETS.lastIndex.toFloat()).roundToInt()

        private const val GAME = "As the game sets it"
        private fun levels(vararg l: String) = l.mapIndexed { i, text -> text.split('|').let { Option("$i", it[0], it.getOrElse(1) { "" }) } }
        private val WORDS = mapOf(
            "shadows" to Words("Shadows", levels("Off", "Low|Only from the sun, and nearer", "Medium|From the sun and lamps", "High", GAME)),
            "aa" to Words("Smooth edges", levels("Off|Fastest, with rough and flickering edges", "On, softer|Without the game's sharpening", GAME)),
            "fog" to Words("Fog and clouds", levels("Off", "Low|Only haze in the distance", "Medium|Clouds, but no thick fog", GAME)),
            "lighting" to Words("Lighting", levels("Off|A flat picture", "Low|No light from far away, no soft shadows in corners", "Medium|No soft shadows in corners", GAME)),
            "post" to Words("Camera effects", levels("Off|No glow, blur, grain or lens flares", GAME)),
            "reflections" to Words("Reflections", levels("Off", GAME)),
            "mipbias" to Words("Sharpness of surfaces", levels("Softest|Fastest", "Softer", "Normal", GAME)),
            "world" to Words("Small things in the world", levels("Off|No hair, dirt on walls or weather", GAME)),
            "pal_view" to Words("How far you see", levels("30%", "50%", "65%|As on handhelds", "80%", "100%", GAME)),
            "pal_far" to Words("Far mountains and towers", levels("Within 1 km", "Within 2 km", "Within 4 km", "Within 8 km", GAME)),
            "pal_lod" to Words("Detail of models", levels("Lowest", "Low|As on handhelds", "Medium", "Full", GAME)),
            "pal_foliage" to Words("Grass and bushes", levels("Lowest|Small plants are not drawn", "Low|As on handhelds", "Medium", "Full", GAME)),
            "poe2_shadows" to Words("Shadows", levels("Off", "Low|Only from heroes and monsters", "Medium|Not from plants", "High|Thinner from plants", GAME)),
            "poe2_plants" to Words("Leaves on plants", levels("25%", "50%", "75%", GAME)),
            "poe2_weather" to Words("Weather", levels("Off", GAME)),
            "acs_ground" to Words("Ground", levels("Simpler|Faster, thin cracks are possible", GAME)),
            "ds_aniso" to Words("Anisotropic filtering", levels("Off|Ground and roads far away are blurry", "2×", GAME)),
        )

        /** One that a later version of the engine adds or changes shows in its own words. */
        fun words(g: GameGraphics.Group): Words = WORDS[g.id]?.takeIf { it.levels.size == g.levels.size }
            ?: Words(g.title, g.levels.mapIndexed { i, l -> Option("$i", OverlayModel.sentenceCase(l.label)) })
    }
}
