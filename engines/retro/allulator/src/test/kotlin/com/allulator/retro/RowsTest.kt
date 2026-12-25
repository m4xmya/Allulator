package com.allulator.retro

import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RowsTest : ConsoleTest() {
    /** A row whose name the core does not have would be missing without a word. */
    @Test fun everyNamedSettingIsOneOfTheCore() {
        ps2Bios(File(Dirs.ps2Bios(ctx), "a.bin"))
        for (c in Console.entries) {
            val r = Rows(ctx, Values(ctx, c, null))
            val all = r.graphics() + r.speed() + r.system() + r.controller() + r.sound()
            assertEquals("$c", emptyList<String>(), r.missing)
            assertTrue("$c", all.size > if (c.option == "mgba_") 7 else 10)
            assertEquals("$c", all.size, all.map { it.key }.toSet().size)
        }
    }

    @Test fun whatWeChooseIsSomethingTheCoreHas() {
        for (c in Console.entries) {
            val v = Values(ctx, c, null)
            val byKey = v.options.associateBy { it.key }
            for ((key, value) in listOf(Values.PHONE, Resolution.HIGH, Resolution.MIDDLE, Resolution.NATIVE).flatMap { it.toList() }) if (key.startsWith(c.option)) assertTrue("$key=$value", value in byKey.getValue(key).values.map { it.value })
            for (o in v.options) {
                assertTrue(o.key, o.key.startsWith(c.option))
                assertTrue("${o.key}: ${o.default}", o.default in o.values.map { it.value })
            }
            // every one is on the page of all of them, but the one that is told in the release notes
            val all = Rows(ctx, v).everything().flatMap { it.items }.map { it.key }
            assertEquals(all.size, all.toSet().size)
            assertEquals(emptySet<String>(), v.options.filter { it.values.size > 1 && Rows.shown(it.key) }.map { it.key }.toSet() - all.toSet() - setOf("armsx2_bios"))
            val hidden = v.options.map { it.key }.filterNot(Rows::shown).map { it.removePrefix(c.option) }
            if (c == Console.GAMECUBE) assertTrue("$hidden", hidden.all { h -> Regex("wii|dsu_|log_|ir_|swing|hotkey_(side|up)|libretro|mouse|vr_mode|cheats|speed|renderer|debug|widescreen|sensor_bar|bluetooth|save_load|audio_method|skip_gc_bios").containsMatchIn(h) })
            else assertEquals(mapOf(Console.PSP to listOf("vr_mode"), Console.N3DS to listOf("use_libretro_save_path", "enable_mouse_touchscreen"), Console.DS to listOf("direct_network_interface", "show_camera_state"))[c].orEmpty().sorted(), hidden.sorted())
        }
    }

    @Test fun noRowSpeaksOfWhatIsNotHere() {
        for (c in Console.entries) for (s in texts(Rows(ctx, Values(ctx, c, null)).run { graphics() + speed() + system() + controller() + screen() + sound() + touch() + listOfNotNull(fast(), driver()) + cheats() })) {
            assertFalse(s, Regex("(?i)retroarch|frontend|opengl|swanstation|armsx2|pcsx2|ppsspp|duckstation|vita3k|mupen|gliden|parallel|melon|citra|azahar|dolphin|mgba|libretro|dynarec|\\bhle\\b").containsMatchIn(s))
        }
    }

    private fun texts(all: List<Setting>) = all.flatMap { s -> listOf(s.title, s.note) + ((s as? Setting.Choice)?.options?.flatMap { listOf(it.label, it.note) }.orEmpty()) }

    /** One choice for all consoles, under what a console or a game has of its own. By itself it goes by the phone. */
    @Test fun theResolutionOfAllConsoles() {
        fun now() = listOf(Console.PS2 to "armsx2_upscale", Console.GAMECUBE to "dolphin_efb_scale", Console.N3DS to "citra_resolution_factor", Console.PS1 to "swanstation_GPU_ResolutionScale").map { (c, key) -> Values(ctx, c, null)[key] }
        val row = { bridge(Console.PS1).settings(ctx).row("retro_resolution") as Setting.Choice }
        assertTrue(Console.entries.drop(1).all { c -> rows(bridge(c).settings(ctx)).none { it.key == "retro_resolution" } })
        assertTrue(Resolution.strong(ctx))
        assertEquals(listOf("2x", "2", "2", "4"), now())
        assertEquals("Automatic, high on this phone", row().options.first().label)
        row().set.set(Resolution.OWN)
        assertEquals(listOf("1x", "1", "1", "1"), now())
        Values(ctx, Console.PS2, null)["armsx2_upscale"] = "3x"
        assertEquals(listOf("3x", "1", "1", "1"), now())
        row().set.set(Resolution.SHARP)
        assertEquals(listOf("3x", "2", "2", "4"), now())
        val sizes = (Rows(ctx, Values(ctx, Console.GAMECUBE, null)).graphics().single { it.key == "dolphin_efb_scale" } as Setting.Choice).options.map { it.label }
        assertEquals(listOf("1×, as the console, fastest", "2×, usual here", "3×"), sizes.take(3))
        // the upper class: 8 Elite Gen 5, 870; not: 778G, a phone with 6 GB
        assertTrue(Resolution.strong(4_608_000, 16L shl 30) && Resolution.strong(3_187_200, 7_600L shl 20) && Resolution.strong(0, 0))
        assertFalse(Resolution.strong(2_400_000, 8L shl 30) || Resolution.strong(3_000_000, 6L shl 30))
        assertEquals(listOf("1x", "1", "1"), listOf("armsx2_upscale", "dolphin_efb_scale", "citra_resolution_factor").map { Resolution.MIDDLE[it] })
    }

    @Test fun aNewShaderDoesNotStopTheGameCube() {
        val v = Values(ctx, Console.GAMECUBE, null)
        assertEquals("2", v.forCore().toList().chunked(2).associate { it[0] to it[1] }["dolphin_shader_compilation_mode"])
        assertEquals("A large one until it is there", (Rows(ctx, v).speed().first { it.key == "dolphin_shader_compilation_mode" } as Setting.Choice).run { options.single { it.value == value }.label })
    }

    @Test fun aGamesOwnChoiceComesFirst() {
        val all = Values(ctx, Console.PS1, null)
        val one = Values(ctx, Console.PS1, "g")
        val key = "swanstation_GPU_ResolutionScale"
        assertEquals("ours", "4", one[key])
        all[key] = "2"
        assertEquals("2", one[key])
        one[key] = "8"
        assertEquals(listOf("2", "8"), listOf(all[key], one[key]))
        assertTrue(one.changed)
        assertEquals("8", one.forCore().toList().chunked(2).associate { it[0] to it[1] }[key])
        one.reset()
        assertEquals("2", one[key])
        assertFalse(one.changed)
        assertEquals("the core's own", "true", one["swanstation_CDROM_RegionCheck"].let { if (it == "false") "true" else it })
    }

    @Test fun theGamesPageHasAllItsParts() {
        for (c in Console.entries) {
            val g = add(c, file("$c.${ending(c)}").also { it.writeBytes(image(c)) })
            val page = bridge(c).gameSettings(ctx, g)
            assertEquals(rows(page).map { it.key }.sorted(), rows(page).map { it.key }.distinct().sorted())
            (page.row(c.option + when (c) {
                Console.PS1 -> "GPU_ResolutionScale"; Console.PS2 -> "upscale"; Console.PSP -> "internal_resolution"; Console.VITA -> "resolutionMultiplier"; Console.N64 -> "43screensize"; Console.DS -> "screen_layout1"
                Console.N3DS -> "resolution_factor"; Console.GAMECUBE -> "efb_scale"; Console.GBC -> "gb_model"; Console.GBA -> "frameskip"
            }) as Setting.Choice).run { set.set(options.last().value) }
            val again = bridge(c).gameSettings(ctx, g)
            assertTrue(again.row("reset").run().ok)
            assertTrue(rows(bridge(c).gameSettings(ctx, g)).none { it.key == "reset" })
            // and the page for all games of the console
            val everyGame: List<SettingsSection> = bridge(c).settings(ctx).row("retro_${c.key}").open()
            assertTrue("$c ${rows(everyGame).size}", rows(everyGame).size > 20)
            everyGame.row("everything").open()
        }
    }
}
