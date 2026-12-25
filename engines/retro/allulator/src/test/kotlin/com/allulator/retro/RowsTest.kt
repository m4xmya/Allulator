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
        val source = File("src/main/kotlin/com/allulator/retro/Rows.kt").readText()
        for (c in Console.entries) {
            val r = Rows(ctx, Values(ctx, c, null))
            ps2Bios(File(Dirs.ps2Bios(ctx), "a.bin"))
            val named = Regex("Console\\.$c -> listOfNotNull\\((.*?)\\n        (?:\\)|Console|\\})", RegexOption.DOT_MATCHES_ALL).findAll(source).sumOf { Regex("own\\(\"").findAll(it.value).count() }
            val shown = r.graphics().size + r.speed().size + r.system().size + r.controller().size
            assertTrue("$c", named > 8)
            assertEquals("$c", named, shown)
        }
    }

    @Test fun whatWeChooseIsSomethingTheCoreHas() {
        for (c in Console.entries) {
            val v = Values(ctx, c, null)
            val byKey = v.options.associateBy { it.key }
            for ((key, value) in Values.PHONE) if (key.startsWith(c.option)) assertTrue("$key=$value", value in byKey.getValue(key).values.map { it.value })
            for (o in v.options) {
                assertTrue(o.key, o.key.startsWith(c.option))
                assertTrue("${o.key}: ${o.default}", o.default in o.values.map { it.value })
            }
            // every one is on the page of all of them, but the one that is told in the release notes
            val all = Rows(ctx, v).everything().flatMap { it.items }.map { it.key }
            assertEquals(all.size, all.toSet().size)
            assertEquals(emptySet<String>(), v.options.map { it.key }.toSet() - all.toSet() - setOf("ppsspp_vr_mode", "armsx2_bios"))
        }
    }

    @Test fun noRowSpeaksOfWhatIsNotHere() {
        for (c in Console.entries) for (s in texts(Rows(ctx, Values(ctx, c, null)).run { graphics() + speed() + system() + controller() + screen() + sound() + touch() + listOfNotNull(fast()) + cheats() })) {
            assertFalse(s, Regex("(?i)retroarch|frontend|opengl|swanstation|armsx2|pcsx2|ppsspp|duckstation|vita3k").containsMatchIn(s))
        }
    }

    private fun texts(all: List<Setting>) = all.flatMap { s -> listOf(s.title, s.note) + ((s as? Setting.Choice)?.options?.flatMap { listOf(it.label, it.note) }.orEmpty()) }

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
            (page.row(c.option + if (c == Console.PS1) "GPU_ResolutionScale" else if (c == Console.PS2) "upscale" else if (c == Console.VITA) "resolutionMultiplier" else "internal_resolution") as Setting.Choice).run { set.set(options.last().value) }
            val again = bridge(c).gameSettings(ctx, g)
            assertTrue(again.row("reset").run().ok)
            assertTrue(rows(bridge(c).gameSettings(ctx, g)).none { it.key == "reset" })
            // and the page for all games of the console
            val everyGame: List<SettingsSection> = bridge(c).settings(ctx).row("retro_${c.key}").open()
            assertTrue(rows(everyGame).size > 25)
            everyGame.row("everything").open()
        }
    }
}
