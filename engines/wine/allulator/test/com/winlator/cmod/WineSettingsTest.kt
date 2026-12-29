package com.winlator.cmod

import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.lsfg.LosslessScaling
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WineSettingsTest : WineTest() {
    /** These ask the internet for their lists. */
    private fun online(s: Setting) = s.key.startsWith("win_addons_") || (s.key.startsWith("win_components_") && s is Setting.Page)

    private class Row(val path: List<String>, val setting: Setting)

    private fun rows(sections: List<SettingsSection>, path: List<String> = emptyList()): List<Row> = sections.flatMap { it.items }.flatMap { s ->
        listOf(Row(path + s.key, s)) + if (s is Setting.Page && !online(s) && path.size < 4) rows(s.sections.read(ctx), path + s.key) else emptyList()
    }

    private val game: GameRef by lazy { add(exe(File(storage, "Games/A/a.exe")), "A") }
    private fun gameRows() = rows(WineBridge.gameSettings(ctx, game))
    private fun at(path: List<String>): Setting {
        var sections = WineBridge.gameSettings(ctx, game)
        for (key in path.dropLast(1)) sections = (sections.flatMap { it.items }.first { it.key == key } as Setting.Page).sections.read(ctx)
        return sections.flatMap { it.items }.first { it.key == path.last() }
    }
    private fun choose(key: String, value: String) = (gameRows().first { it.path.last() == key }.setting as Setting.Choice).set.set(value)
    private fun chosen(key: String) = (gameRows().first { it.path.last() == key }.setting as Setting.Choice).value

    private fun values(c: com.winlator.cmod.container.Container) = listOf(c.box64Preset, c.fexCorePreset, c.rendererPresentMode)
    private fun values(s: com.winlator.cmod.container.Shortcut) = listOf("box64Preset", "fexcorePreset", "rendererPresentMode").map(s::getExtra)
    private val usual = listOf("INTERMEDIATE", "INTERMEDIATE", "mailbox")
    private val fast = listOf("PERFORMANCE", "PERFORMANCE", "mailbox")
    private val old = listOf("COMPATIBILITY", "INTERMEDIATE", "fifo")

    @Test fun windowsStartsInBetween() {
        assertEquals(usual, values(WineLibrary.containers(ctx).single()))
        assertEquals(usual, values(WineLibrary.open(ctx, game.key)!!))
        val config = com.winlator.cmod.container.Container.DEFAULT_DXWRAPPERCONFIG
        assertTrue(config, ",async=1,asyncCache=1," in config)
        assertEquals(listOf(0, 1, 2), listOf("immediate", "mailbox", "fifo").map { com.winlator.cmod.contentdialog.RendererOptionsDialog.toVkPresentMode(it) })
        assertEquals("INTERMEDIATE", chosen("fexcorePreset"))
    }

    /** After the update what nobody changed gets the values of now, once; what somebody chose stays. */
    @Test fun oldDefaultsChangeOnce() {
        fun older(name: String) = java.io.File(environment(if (name == "One") 1 else 2, name), ".container").run {
            writeText(org.json.JSONObject(readText()).put("box64Preset", old[0]).put("fexcorePreset", old[1]).put("rendererPresentMode", old[2]).toString())
        }
        older("One"); older("Two")
        val a = add(exe(File(storage, "Games/B/b.exe")), "B")
        val b = add(exe(File(storage, "Games/C/c.exe")), "C")
        assertEquals(old, values(WineLibrary.open(ctx, a.key)!!))
        WineLibrary.open(ctx, b.key)!!.run { putExtra("fexcorePreset", "STABILITY"); saveData() }
        WineSpeed.once(ctx)
        assertEquals(listOf(usual, usual), WineLibrary.containers(ctx).map(::values))
        assertEquals(usual, values(WineLibrary.open(ctx, a.key)!!))
        assertEquals("somebody chose here", listOf("COMPATIBILITY", "STABILITY", "fifo"), values(WineLibrary.open(ctx, b.key)!!))
        older("One")
        WineSpeed.once(ctx)
        assertEquals("only once", old, values(WineLibrary.containers(ctx).first()))
    }

    /** 0.6.1 made everything fast, and Another Crab's Treasure froze with it. */
    @Test fun whatWasMadeFastIsInBetweenAgain() {
        val a = add(exe(File(storage, "Games/B/b.exe")), "B")
        val b = add(exe(File(storage, "Games/C/c.exe")), "C")
        WineLibrary.containers(ctx).single().run { box64Preset = fast[0]; fexCorePreset = fast[1]; saveData() }
        fun set(key: String, to: List<String>) = WineLibrary.open(ctx, key)!!.run { listOf("box64Preset", "fexcorePreset", "rendererPresentMode").forEachIndexed { i, k -> putExtra(k, to[i]) }; saveData() }
        set(a.key, listOf("PERFORMANCE", "PERFORMANCE", "fifo")); set(b.key, listOf("COMPATIBILITY", "COMPATIBILITY", "mailbox"))
        WineSpeed.once(ctx)
        assertEquals(usual, values(WineLibrary.containers(ctx).single()))
        assertEquals("its own frames stay", listOf("INTERMEDIATE", "INTERMEDIATE", "fifo"), values(WineLibrary.open(ctx, a.key)!!))
        assertEquals(listOf("COMPATIBILITY", "COMPATIBILITY", "mailbox"), values(WineLibrary.open(ctx, b.key)!!))
        WineBridge.speed(ctx, a)!!.set.set("PERFORMANCE")
        WineSpeed.once(ctx)
        assertEquals("chosen since then", "PERFORMANCE", WineBridge.speed(ctx, a)!!.value)
    }

    @Test fun speedOrStabilityForAllWindowsGames() {
        val a = add(exe(File(storage, "Games/B/b.exe")), "B")
        val b = add(exe(File(storage, "Games/C/c.exe")), "C")
        val row = { WineBridge.settings(ctx).flatMap { it.items }.first { it.key == "win_speed" } as Setting.Choice }
        assertEquals("INTERMEDIATE", row().value)
        WineSpeed.careful(WineLibrary.open(ctx, b.key)!!)
        assertTrue(WineSpeed.isCareful(WineLibrary.open(ctx, b.key)!!))
        assertFalse(WineSpeed.isCareful(WineLibrary.open(ctx, a.key)!!))
        row().set.set("PERFORMANCE")
        assertEquals("PERFORMANCE", row().value)
        assertEquals(fast, values(WineLibrary.open(ctx, a.key)!!))
        assertEquals("its own choice", listOf("COMPATIBILITY", "COMPATIBILITY", "mailbox"), values(WineLibrary.open(ctx, b.key)!!))
    }

    @Test fun everyRowOfAGameKeepsWhatIsSet() {
        environment(2, "Second")
        ShadowLossless.status = LosslessScaling.STATUS_OK
        InputControlsManager(ctx).apply { getProfiles(true) }.createProfile("Mine")
        var tried = 0
        for (row in gameRows()) when (val s = row.setting) {
            is Setting.Toggle -> {
                s.set.set(!s.value)
                assertEquals(row.path.toString(), !s.value, (at(row.path) as Setting.Toggle).value)
                (at(row.path) as Setting.Toggle).set.set(s.value)
                assertEquals(row.path.toString(), s.value, (at(row.path) as Setting.Toggle).value)
                tried++
            }
            is Setting.Choice -> {
                for (o in s.options) {
                    (at(row.path) as Setting.Choice).set.set(o.value)
                    assertEquals(row.path.toString(), o.value, (at(row.path) as Setting.Choice).value)
                }
                (at(row.path) as Setting.Choice).set.set(s.value)
                tried++
            }
            is Setting.Range -> {
                s.set.set(s.min + s.step)
                assertEquals(row.path.toString(), s.min + s.step, (at(row.path) as Setting.Range).value)
                tried++
            }
            else -> Unit
        }
        assertTrue("$tried rows", tried > 50)
        assertEquals("A", game(game.key).title)
    }

    @Test fun valuesAreInTheirLists() {
        for (row in gameRows()) (row.setting as? Setting.Choice)?.let { c ->
            assertTrue("${row.path}: ${c.value} not in ${c.options.map { it.value }}", c.options.any { it.value == c.value })
        }
    }

    @Test fun keysAreTheirOwn() {
        for (all in listOf(WineBridge.gameSettings(ctx, game), WineBridge.settings(ctx))) for ((page, rows) in rows(all).groupBy { it.path.dropLast(1) })
            assertEquals("$page", rows.map { it.path.last() }.distinct(), rows.map { it.path.last() })
    }

    @Test fun noOtherProgramsNameIsShown() {
        val names = Regex("(?i)winlator|ludashi|machlator|elden ?native|banana|nxnative|goldberg|steam\\b")
        for (row in gameRows() + rows(WineBridge.settings(ctx))) {
            val s = row.setting
            val shown = listOf(s.title, s.note) + when (s) {
                is Setting.Choice -> s.options.flatMap { listOf(it.label, it.note) }
                is Setting.Task -> listOf(s.confirm.orEmpty(), s.input.orEmpty(), s.value)
                is Setting.Page -> listOf(s.value)
                else -> emptyList()
            }
            assertTrue("${row.path}: $shown", shown.none { names.containsMatchIn(it) })
        }
    }

    @Test fun gamesWithoutAValueFollowTheApp() {
        assertEquals("same", chosen("aspectFrameMode"))
        assertEquals("same", chosen("hudMode"))
        val shortcut = { WineLibrary.open(ctx, game.key)!! }
        assertEquals("", shortcut().getExtra("aspectFrameMode"))
        choose("aspectFrameMode", "${SharedDefaults.sideBars(ctx) + 1}")
        choose("hudMode", "0")
        assertEquals("${SharedDefaults.sideBars(ctx) + 1}", shortcut().getExtra("aspectFrameMode"))
        assertEquals("0", shortcut().getExtra("hudMode"))
        choose("aspectFrameMode", "same")
        choose("hudMode", "same")
        assertEquals("", shortcut().getExtra("aspectFrameMode"))
        assertEquals("", shortcut().getExtra("hudMode"))
    }

    @Test fun textThatWouldBreakTheFileIsRefused() {
        fun set(key: String, v: String) = (gameRows().first { it.path.last() == key }.setting as Setting.Text).set.set(v)
        fun refused(key: String, v: String) = assertTrue("$key: $v", runCatching { set(key, v) }.exceptionOrNull()?.message?.isNotEmpty() == true)
        set("execArgs", "-windowed\n-w 1280")
        set("envVars", "A=1\n\n  B=x=y ")
        val s = WineLibrary.open(ctx, game.key)!!
        assertEquals("-windowed -w 1280", s.getExtra("execArgs"))
        assertEquals("A=1 B=x=y", s.effectiveEnvVars)
        refused("envVars", "no variable")
        refused("envVars", "A = 1")
        refused("execArgs", "[Extra Data]")
        refused("customSize", "big")
        refused("customSize", "10x10")
        refused("blacklistedExtensions", "a;b")
        assertEquals("A=1 B=x=y", WineLibrary.open(ctx, game.key)!!.effectiveEnvVars)
        set("envVars", "")
        assertEquals("", WineLibrary.open(ctx, game.key)!!.effectiveEnvVars)
        set("customSize", " 1601 x 720 ")
        assertEquals("1600x720", WineLibrary.open(ctx, game.key)!!.getExtra("screenSize"))
        set("title", "  My: Game  ")
        assertEquals("My: Game", game(game.key).title)
        set("title", "")
        assertEquals("A", game(game.key).title)
    }

    @Test fun standardSettingsComeBack() {
        val before = WineLibrary.open(ctx, game.key)!!.getExtra("screenSize")
        choose("screenSize", "640x480")
        choose("gpuDriver", GpuDrivers.SYSTEM)
        WineLibrary.edit(ctx, game.key) { putExtra(WineLibrary.TITLE, "My name"); putExtra(WineLibrary.LAST_RUN, "5") }
        val reset = gameRows().first { it.path.last() == "reset" }.setting as Setting.Task
        assertTrue(reset.run.run(ctx, TaskInput("", null), Progress.None).ok)
        assertEquals(before, WineLibrary.open(ctx, game.key)!!.getExtra("screenSize"))
        assertEquals("same", chosen("gpuDriver"))
        assertEquals("My name", game(game.key).title)
        assertEquals(5L, game(game.key).lastPlayed)
    }

    @Test fun theDefaultDriverReachesGamesWithoutTheirOwn() {
        val drivers = WineBridge.drivers
        driver("Fast one")
        assertTrue(drivers.list(ctx).any { it.id == "Fast one" && !it.bundled })
        val other = add(exe(File(storage, "Games/B/b.exe")), "B")
        choose("gpuDriver", GpuDrivers.SYSTEM)
        drivers.setDefault(ctx, "Fast one")
        assertEquals("Fast one", drivers.default(ctx))
        fun of(key: String) = WineDrivers.toId(WineDrivers.versionOf(ctx, WineLibrary.open(ctx, key)!!.getExtra("graphicsDriverConfig")))
        assertEquals(GpuDrivers.SYSTEM, of(game.key))
        assertEquals("Fast one", of(other.key))
        choose("gpuDriver", "same")
        assertEquals("Fast one", of(game.key))
        drivers.setDefault(ctx, GpuDrivers.SYSTEM)
        assertEquals(GpuDrivers.SYSTEM, drivers.default(ctx))
        assertEquals(GpuDrivers.SYSTEM, of(game.key))
        // who uses a deleted driver goes back to the default
        choose("gpuDriver", "Fast one")
        assertEquals(null, drivers.delete(ctx, "Fast one"))
        assertEquals("same", chosen("gpuDriver"))
        assertEquals(GpuDrivers.SYSTEM, of(game.key))
        assertTrue(drivers.list(ctx).none { it.id == "Fast one" })
        assertTrue(drivers.install(ctx, tmp.newFile("no.zip"))!!.isNotEmpty())
    }

    private fun driver(name: String) = File(ctx.filesDir, "contents/adrenotools/$name").let {
        it.mkdirs()
        File(it, "meta.json").writeText(JSONObject().put("name", name).put("driverVersion", "1").put("libraryName", "x.so").toString())
        File(it, "x.so").writeText("x")
    }

    @Test fun layouts() {
        val file = tmp.newFile("pad.icp")
        file.writeText(JSONObject().put("id", 7).put("name", "Pad").put("cursorSpeed", 1).put("elements", JSONArray()).toString())
        assertTrue(WineSettings.importLayout(ctx, file).ok)
        assertTrue(WineSettings.importLayout(ctx, file).ok)
        assertFalse(WineSettings.importLayout(ctx, tmp.newFile("bad.icp")).ok)
        assertFalse(WineSettings.importLayout(ctx, null).ok)
        val made = InputControlsManager(ctx).getProfiles(true).filter { it.name.startsWith("Pad") }
        assertEquals(setOf("Pad", "Pad (2)"), made.map { it.name }.toSet())
        assertEquals(2, made.map { it.id }.toSet().size)
        val id = made.first().id
        choose("controlsProfile", "$id")
        val delete = rows(WineBridge.settings(ctx)).first { it.path == listOf("win_layouts", "win_layout_$id", "win_layout_delete") }.setting as Setting.Task
        assertTrue(delete.run.run(ctx, TaskInput("", null), Progress.None).ok)
        assertEquals("the usual one again", "3", chosen("controlsProfile"))
        assertEquals("", WineLibrary.open(ctx, game.key)!!.getExtra("controlsProfile"))
    }

    @Test fun cleaningKeepsWhatIsNotLeftOver() {
        val art = File(ctx.cacheDir, "art/a.png").apply { parentFile!!.mkdirs(); writeText("x") }
        val left = File(ctx.cacheDir, "wine-part-1").apply { writeText("x") }
        val log = File(ctx.filesDir, "logs/a.txt").apply { parentFile!!.mkdirs(); writeText("x") }
        val key = game.key
        val clean = rows(WineBridge.settings(ctx)).first { it.path.last() == "win_clean" }.setting as Setting.Task
        assertTrue(clean.run.run(ctx, TaskInput("", null), Progress.None).ok)
        assertTrue(art.isFile)
        assertFalse(left.exists() || log.exists())
        assertEquals(key, game(key).key)
    }
}
