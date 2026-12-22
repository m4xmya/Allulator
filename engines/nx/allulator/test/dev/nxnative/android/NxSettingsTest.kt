package dev.nxnative.android

import com.allulator.core.GpuDrivers
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NxSettingsTest : NxTest() {
    private val names = Regex("winlator|ludashi|machlator|elden native|banananative|nxnative|\\bdump\\b|\\bpack\\b|romfs", RegexOption.IGNORE_CASE)

    /** Every row with every page opened, as path → row */
    private fun all(sections: List<SettingsSection>, at: String = ""): Map<String, Setting> {
        val out = LinkedHashMap<String, Setting>()
        for (s in sections) for (r in s.items) {
            assertNull("two rows $at/${r.key}", out.put("$at/${r.key}", r))
            if (r is Setting.Page) out += all(r.sections.read(ctx), "$at/${r.key}")
        }
        return out
    }

    private fun texts(sections: List<SettingsSection>): List<String> = sections.flatMap { s ->
        listOf(s.title, s.note) + s.items.flatMap { r ->
            listOf(r.title, r.note) + when (r) {
                is Setting.Choice -> r.options.flatMap { listOf(it.label, it.note) }
                is Setting.Task -> listOf(r.confirm.orEmpty(), r.value)
                is Setting.Page -> texts(r.sections.read(ctx))
                else -> emptyList()
            }
        }
    }

    /** Each value of each row is written, and the page read again shows it */
    private fun roundTrips(read: () -> List<SettingsSection>) {
        val start = all(read())
        for ((path, row) in start) when (row) {
            is Setting.Toggle -> for (v in listOf(!row.value, row.value)) {
                row.set.set(v)
                val again = all(read())[path] ?: continue   // a switch may take its row away
                assertEquals(path, v, (again as Setting.Toggle).value)
            }
            is Setting.Choice -> {
                assertTrue("$path has no entry for ${row.value}", row.options.any { it.value == row.value })
                assertEquals("$path has an entry twice", row.options.size, row.options.map { it.value }.toSet().size)
                for (o in row.options.map { it.value } + row.value) {
                    row.set.set(o)
                    val again = all(read())[path] ?: continue
                    assertEquals(path, o, (again as Setting.Choice).value)
                }
            }
            is Setting.Range -> for (v in listOf(row.min, row.max, row.value)) {
                row.set.set(v)
                assertEquals(path, v, (all(read())[path] as Setting.Range).value)
            }
            is Setting.Text -> {
                row.set.set("A_B=1")
                assertEquals(path, "A_B=1", (all(read())[path] as Setting.Text).value)
                row.set.set(row.value)
                assertEquals(path, row.value, (all(read())[path] as Setting.Text).value)
            }
            else -> Unit
        }
    }

    @Test fun everyGamesRowsKeepWhatIsSet() {
        for (p in Profile.all()) {
            val d = dump("game ${p.titleId}", p.titleId)
            NxLibrary.put(ctx, Game(p.titleId, p.name, d.path, pack(ownPack(p.titleId), d, p.titleId, shaders = true).path), null)
        }
        val games = games()
        assertEquals(Profile.all().size, games.size)
        for (g in games) roundTrips { NxBridge.gameSettings(ctx, g) }
    }

    @Test fun theCommonRowsKeepWhatIsSet() {
        roundTrips { NxBridge.settings(ctx) }
    }

    @Test fun theTextNamesNoEngineAndIsPlain() {
        for (p in Profile.all()) {
            val d = dump("game ${p.titleId}", p.titleId)
            NxLibrary.put(ctx, Game(p.titleId, p.name, d.path, pack(ownPack(p.titleId), d, p.titleId, shaders = true).path), null)
        }
        val said = games().flatMap { texts(NxBridge.gameSettings(ctx, it)) } + texts(NxBridge.settings(ctx))
        val bad = said.filter { names.containsMatchIn(it) }.distinct()
        assertTrue(bad.joinToString("\n"), bad.isEmpty())
    }

    /** The rows of a game that is being prepared, waits, stopped or failed: none twice, and none names an engine */
    @Test fun everyStateOfAPreparationHasItsRows() {
        val look = { key: String ->
            val s = NxBridge.gameSettings(ctx, now(key))
            val bad = texts(s).filter { names.containsMatchIn(it) }
            assertTrue(bad.joinToString("\n"), bad.isEmpty())
            all(s).values.map { it.title }
        }
        assertTrue(look(ready(shaders = false).key).containsAll(listOf("Prepare again", "Make all shaders now")))
        assertNull(NxBridge.remove(ctx, games().single(), true))

        val g = add(dump("One", one))
        val job = asked().single()
        preparing(true)
        val next = add(dump("Two", two))
        assertTrue(look(g.key).contains("Pause preparing"))
        assertTrue(look(next.key).contains("Do not prepare it now"))
        stop(job, "paused", "user")
        assertTrue(look(g.key).containsAll(listOf("Go on", "Delete working files")))
        assertTrue(look(next.key).contains("Prepare now"))
        for (fix in listOf(PrepareText.FIX_RETRY, PrepareText.FIX_ANYWAY, PrepareText.FIX_NONE)) {
            Job.read(File(job)).run { fail(PrepareText.Failure("It stopped", "why", fix)); save() }
            val rows = look(g.key)
            assertEquals(fix, fix != PrepareText.FIX_NONE, "Try again" in rows)
            assertEquals(fix, fix == PrepareText.FIX_ANYWAY, "Try anyway" in rows)
        }
    }

    // ---- Allulator's own defaults ----

    @Test fun allulatorsDefaultsHoldUntilAGameHasItsOwn() {
        val g = ready()
        val shared = SharedDefaults.prefs(ctx)
        shared.edit().putInt(SharedDefaults.SIDE_BARS, 2).putBoolean(SharedDefaults.OVERLAY, false).commit()
        assertEquals(2, Prefs.aspectFrame(ctx, one))
        assertFalse(Prefs.overlay(ctx))
        val bars = { row<Setting.Choice>(NxBridge.gameSettings(ctx, g), "nx.bars") }
        assertEquals("", bars().value)
        assertEquals("Same as Allulator's setting (Button guide)", bars().label)
        bars().set.set("0")
        assertEquals(0, Prefs.aspectFrame(ctx, one))
        bars().set.set("")
        assertEquals(2, Prefs.aspectFrame(ctx, one))
        row<Setting.Choice>(NxBridge.settings(ctx), "nx.overlay").set.set("on")
        assertTrue(Prefs.overlay(ctx))
        row<Setting.Choice>(NxBridge.settings(ctx), "nx.overlay").set.set("")
        assertFalse(Prefs.overlay(ctx))
    }

    @Test fun resettingAGameBringsItsDefaultsBackAndKeepsTheRest() {
        val g = ready()
        val read = { NxBridge.gameSettings(ctx, g) }
        val before = row<Setting.Choice>(read(), "nx.cap").value
        row<Setting.Choice>(read(), "nx.cap").run { set.set(options.last().value) }
        row<Setting.Toggle>(read(), "nx.ram").set.set(true)
        row<Setting.Choice>(read(), "nx.lang").run { set.set(options.last().value) }
        assertTrue(row<Setting.Task>(read(), "nx.reset").go().ok)
        assertEquals(before, row<Setting.Choice>(read(), "nx.cap").value)
        assertFalse(row<Setting.Toggle>(read(), "nx.ram").value)
        assertTrue(row<Setting.Choice>(read(), "nx.lang").value.isNotEmpty())
    }

    // ---- Saves ----

    @Test fun aSaveIsBackedUpAndRestored() {
        val g = ready()
        val slot = File(AppStorage.save(ctx, one), "slot0").apply { parentFile!!.mkdirs(); writeText("first") }
        val rows = { NxBridge.gameSettings(ctx, g) }
        val backup = row<Setting.Task>(rows(), "nx.save.backup").go()
        assertTrue(backup.message, backup.ok)
        assertTrue(slot.delete())   // Windows, where these tests may run, does not rename over a file
        val later = File(slot.parentFile, "slot1").apply { writeText("second") }
        val restore = all(rows()).values.filterIsInstance<Setting.Task>().first { it.key.startsWith("nx.save.restore") }
        val r = restore.go()
        assertTrue(r.message, r.ok)
        assertEquals("first", slot.readText())
        assertFalse(later.exists())
    }

    @Test fun saveWorkWaitsForTheGame() {
        val g = ready()
        File(AppStorage.save(ctx, one), "slot0").apply { parentFile!!.mkdirs(); writeText("x") }
        val task = row<Setting.Task>(NxBridge.gameSettings(ctx, g), "nx.save.backup")
        assertTrue(NxLibrary.take(one))
        try {
            assertFalse(task.go().ok)
        } finally {
            NxLibrary.give(one)
        }
    }

    // ---- Drivers ----

    private fun driver(name: String) = File(folder, "driver.zip").apply {
        ZipOutputStream(outputStream()).use { z ->
            z.putNextEntry(ZipEntry("meta.json"))
            z.write("""{"schemaVersion":1,"name":"$name","description":"","author":"","packageVersion":"1","vendor":"Mesa","driverVersion":"Vulkan 1.3","minApi":28,"libraryName":"vulkan.ad07xx.so"}""".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("vulkan.ad07xx.so"))
            z.write(byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0) + ByteArray(120))
            z.closeEntry()
        }
    }

    @Test fun aDriverIsInstalledChosenAndDeleted() {
        val store = NxBridge.drivers
        assertEquals(GpuDrivers.SYSTEM, store.default(ctx))
        assertNull(store.install(ctx, driver("Test Driver")))
        val d = store.list(ctx).single { it.name == "Test Driver" }
        store.setDefault(ctx, d.id)
        assertEquals(d.id, store.default(ctx))
        assertEquals(d.id, GpuDriver.selected(ctx, one)?.dir?.name)
        GpuDriver.choice(ctx, one, d.id)
        playing(true)
        assertNotNull(store.delete(ctx, d.id))
        playing(false)
        assertNull(store.delete(ctx, d.id))
        assertEquals(GpuDrivers.SYSTEM, store.default(ctx))
        assertNull(GpuDriver.choice(ctx, one))
        assertNotNull(store.install(ctx, File(folder, "no.zip").apply { writeText("not a zip") }))
        assertNotNull(store.delete(ctx, "../saves"))
    }

    // ---- Storage ----

    @Test fun cleaningUpLeavesSavesAndGames() {
        val g = ready()
        val save = File(AppStorage.save(ctx, one), "slot0").apply { parentFile!!.mkdirs(); writeText("x") }
        val old = File(ownPack(one), "shaders/v-old/dmsh_vk.lib").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(5000)) }
        val tasks = { row<Setting.Page>(NxBridge.settings(ctx), "nx.storage").sections.read(ctx).flatMap { it.items }.filterIsInstance<Setting.Task>() }
        assertTrue(tasks().any { it.key == "nx.storage.OLD_SHADERS" })
        for (t in tasks()) assertTrue(t.go().message, t.go().ok)
        assertFalse(old.exists())
        assertTrue(save.isFile)
        assertTrue(File(folder, "One/base/exefs/main").isFile)
        assertEquals(g.key, games().single().key)
        playing(true)
        assertTrue(tasks().isEmpty())
    }
}
