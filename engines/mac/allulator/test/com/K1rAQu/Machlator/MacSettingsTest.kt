package com.K1rAQu.Machlator

import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.Topic
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MacSettingsTest : MacTest() {
    private val moon by lazy { game("Moon") }

    private fun game(name: String): GameRef = MacBridge.add(ctx, MacBridge.find(ctx, app(File(tmp.root, name), name)).single(), Progress.None).game!!
    private fun page(g: GameRef = moon) = MacBridge.gameSettings(ctx, g)

    /** Every row, those of sub-pages included. */
    private fun all(sections: List<SettingsSection>): List<Setting> = sections.flatMap { s -> s.items.flatMap { listOf(it) + if (it is Setting.Page) all(it.sections.read(ctx)) else emptyList() } }
    private fun row(key: String, g: GameRef = moon) = all(page(g)).firstOrNull { it.key == key }
    private fun choose(key: String, value: String, g: GameRef = moon) = (row(key, g) as Setting.Choice).set.set(value)
    private fun chosen(key: String, g: GameRef = moon) = (row(key, g) as Setting.Choice).value
    private fun switch(key: String, on: Boolean) = (row(key) as Setting.Toggle).set.set(on)
    private fun live(g: GameRef = moon) = MacBridge.withGame(ctx, g.key) { LiveSettings.load(ctx) }!!
    private fun run(t: Setting?, text: String = "", path: String? = null) = (t as Setting.Task).run.run(ctx, TaskInput(text, path), Progress.None)

    @Test fun everyRowTakesItsOwnValueBack() {
        MacPrefs.game(ctx, moon.key).edit().putBoolean("debug_cleanup_20261208", true).putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        val rows = all(page())
        assertTrue(rows.size > 100)
        for (r in rows) {
            when (r) {
                is Setting.Toggle -> {
                    if (r.key == "debug_mode" || r.key == "core0") continue
                    r.set.set(!r.value)
                    assertEquals(r.key, !r.value, (row(r.key) as Setting.Toggle).value)
                    r.set.set(r.value)
                    assertEquals(r.key, r.value, (row(r.key) as Setting.Toggle).value)
                }
                is Setting.Choice -> {
                    assertTrue("${r.key}: ${r.value}", r.options.any { it.value == r.value })
                    for (o in r.options) {
                        r.set.set(o.value)
                        assertEquals(r.key, o.value, (row(r.key) as? Setting.Choice ?: continue).value)
                    }
                    r.set.set(r.value)
                }
                is Setting.Range -> {
                    assertTrue(r.key, r.value in r.min..r.max)
                    r.set.set(r.min + r.step)
                    assertEquals(r.key, r.min + r.step, (row(r.key) as Setting.Range).value)
                    r.set.set(r.value)
                }
                is Setting.Text -> {
                    r.set.set("a=1")
                    assertEquals(r.key, "a=1", (row(r.key) as Setting.Text).value)
                    r.set.set("")
                }
                else -> Unit
            }
        }
    }

    @Test fun wordsAreOursAndKeysAreUnique() {
        MacPrefs.game(ctx, moon.key).edit().putBoolean("debug_cleanup_20261208", true).putBoolean(LogStorage.KEY_DEBUG_MODE, true).apply()
        val names = Regex("machlator|winlator|ludashi|elden native|banananative|nxnative", RegexOption.IGNORE_CASE)
        val rows = all(page()) + all(MacBridge.settings(ctx))
        for (r in rows) {
            val words = r.title + "\n" + r.note + "\n" + ((r as? Setting.Choice)?.options?.joinToString("\n") { it.label + "\n" + it.note } ?: "")
            assertNull("${r.key}: $words", names.find(words))
            assertTrue(r.key, r.title.isNotBlank())
        }
        assertEquals(rows.map { it.key }.groupBy { it }.filter { it.value.size > 1 }.keys, emptySet<String>())
    }

    @Test fun aGameHasItsOwnValues() {
        val sun = game("Sun")
        choose("fps_limit", "60")
        choose("render_height", "720")
        assertEquals("0", chosen("fps_limit", sun))
        assertEquals("1080", chosen("render_height", sun))
        assertEquals(60, live().fpsLimit)
    }

    @Test fun allulatorsOwnSettingsCountUntilTheGameHasOne() {
        assertEquals("", chosen(LiveSettings.K_SIDE_BARS))
        SharedDefaults.prefs(ctx).edit().putInt("side_bars", 2).putBoolean("overlay", false).putBoolean("max_refresh", false).apply()
        live().let {
            assertEquals(2, it.sideBarMode)
            assertEquals(LiveSettings.HUD_OFF, it.hudMode)
            assertEquals(LiveSettings.SCREEN_RATE_60, it.screenRate)
            assertFalse(it.asksFastScreen)
        }
        // Saving something else does not freeze them.
        choose("fps_limit", "30")
        SharedDefaults.prefs(ctx).edit().putInt("side_bars", 1).putBoolean("overlay", true).putBoolean("max_refresh", true).apply()
        live().let {
            assertEquals(1, it.sideBarMode)
            assertEquals(LiveSettings.HUD_FPS, it.hudMode)
            assertEquals(LiveSettings.SCREEN_RATE_PANEL, it.screenRate)
        }
        choose(LiveSettings.K_SIDE_BARS, "3")
        SharedDefaults.prefs(ctx).edit().putInt("side_bars", 0).apply()
        assertEquals(3, live().sideBarMode)
        choose(LiveSettings.K_SIDE_BARS, "")
        assertEquals(0, live().sideBarMode)
    }

    @Test fun testingRowsShowOnlyWhenItIsOn() {
        assertNull(row("debug_log"))
        switch("debug_mode", true)
        assertNotNull(row("debug_log"))
        assertNotNull(row("ZINK_DEBUG"))
    }

    @Test fun switchesAndTypedVariablesShareOneText() {
        switch("debug_mode", true)
        (row("env_vars") as Setting.Text).set.set("MINE=1")
        switch("MACHLATOR_SHADER_AUDIT", true)
        switch("MACHLATOR_DRIVER_HEAP", false)
        assertEquals("MINE=1", (row("env_vars") as Setting.Text).value)
        fun stored() = MacPrefs.game(ctx, moon.key).getString(LogStorage.KEY_ENV_VARS, "")!!.lines().toSet()
        assertEquals(setOf("MINE=1", "MACHLATOR_SHADER_AUDIT=1", "MACHLATOR_DRIVER_HEAP=0"), stored())
        (row("env_vars") as Setting.Text).set.set("OTHER=2")
        assertEquals(setOf("OTHER=2", "MACHLATOR_SHADER_AUDIT=1", "MACHLATOR_DRIVER_HEAP=0"), stored())
        switch("MACHLATOR_DRIVER_HEAP", true)
        switch("MACHLATOR_SHADER_AUDIT", false)
        assertEquals(setOf("OTHER=2"), stored())
    }

    @Test fun theSwitchesAreTheOnesOfTheEngine() {
        // A switch that upstream adds or takes away: MacSwitches needs the same.
        val source = File("../android-app/src/main/kotlin/com/K1rAQu/Machlator/MainActivity.kt").readText()
        val known = mapOf("RuntimeVars.TURNIP_NOLRZ" to RuntimeVars.TURNIP_NOLRZ, "RuntimeVars.DRIVER_HEAP" to RuntimeVars.DRIVER_HEAP, "RuntimeVars.SPARSE_HEAPS" to RuntimeVars.SPARSE_HEAPS)
        val theirs = Regex("RuntimeSwitch\\((\"[A-Z0-9_]+\"|RuntimeVars\\.[A-Z_]+),").findAll(source).map { m -> m.groupValues[1].let { known[it] ?: it.trim('"') } }.toSet()
        assertEquals(theirs - "MACHLATOR_CLOUD_SAVES", MacSwitches.of("").flatMap { it.second }.map { it.name }.toSet())
    }

    @Test fun aLayoutIsCopiedSharedAndDeleted() {
        assertNull(row("layout_delete"))
        assertTrue(run(row("layout_copy"), "Mine").ok)
        assertEquals("Mine", (row("layout") as Setting.Choice).label)
        val out = tmp.newFolder("out")
        assertTrue(run(row("layout_export"), path = out.path).ok)
        assertTrue(run(row("layout_delete")).ok)
        assertFalse((row("layout") as Setting.Choice).options.any { it.label == "Mine" })
        assertTrue(run(row("layout_import"), path = out.listFiles()!!.single().path).ok)
        assertEquals("Mine", (row("layout") as Setting.Choice).label)
        assertFalse(run(row("layout_import"), path = File(tmp.root, "x.json").apply { writeText("{}") }.path).ok)
    }

    // ---- saves ----

    @Test fun savesGoOutAndComeBack() {
        val save = File(GameLibrary.savesDir(ctx, moon.key), "Library/Application Support/Moon/save.dat").apply { parentFile!!.mkdirs(); writeText("one") }
        val out = tmp.newFolder("out")
        assertTrue(run(row("saves_export"), path = out.path).ok)
        save.writeText("two")
        assertTrue(run(row("saves_import"), path = out.listFiles()!!.single().path).ok)
        assertEquals("one", save.readText())
        // What was there before is an older version now.
        val old = all(page()).first { it.key.startsWith("old ") }
        Thread.sleep(1100)  // versions are named by the second
        assertTrue(run(old).ok)
        assertEquals("two", save.readText())
    }

    @Test fun strangeFilesDoNotTouchSaves() {
        val save = File(GameLibrary.savesDir(ctx, moon.key), "save.dat").apply { parentFile!!.mkdirs(); writeText("one") }
        val zip = File(tmp.root, "x.zip")
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("a.txt")); it.write(1) }
        assertTrue(run(row("saves_import"), path = zip.path).message.contains("no saves"))
        val out = tmp.newFolder("out")
        File(GameLibrary.savesDir(ctx, game("Sun").key), "s.dat").apply { parentFile!!.mkdirs(); writeText("sun") }
        assertTrue(run(row("saves_export", game("Sun")), path = out.path).ok)
        assertTrue(run(row("saves_import"), path = out.listFiles()!!.single().path).message.contains("from Sun"))
        gameRuns(true)
        assertFalse(run(row("saves_import"), path = out.listFiles()!!.single().path).ok)
        assertEquals("one", save.readText())
    }

    // ---- drivers ----

    private fun driverZip(name: String, dir: File = tmp.root): File = File(dir, "$name.zip").also { f ->
        ZipOutputStream(f.outputStream()).use {
            it.putNextEntry(ZipEntry("meta.json"))
            it.write("""{"schemaVersion":1,"name":"$name","vendor":"Mesa","driverVersion":"Vulkan 1.4","minApi":28,"libraryName":"vulkan.ad.so"}""".toByteArray())
            it.putNextEntry(ZipEntry("vulkan.ad.so"))
            it.write(ByteArray(4096).also { b -> byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1).copyInto(b); b[18] = 183.toByte() })
        }
    }

    @Test fun aDriverForAllGamesAndOneForThisOne() {
        val d = MacBridge.drivers
        assertEquals(GpuDrivers.SYSTEM, d.default(ctx))
        assertNull(d.install(ctx, driverZip("Turnip A")))
        assertNull(d.install(ctx, driverZip("Turnip B")))
        assertNull(d.install(ctx, driverZip("Turnip B")))  // the same once more: one row
        val (a, b) = d.list(ctx).map { it.id }.also { assertEquals(2, it.size) }
        assertNull(MacPrefs.driver(ctx, moon.key))
        d.setDefault(ctx, a)
        assertEquals("*", chosen("vk_driver"))
        assertEquals(a, MacPrefs.driver(ctx, moon.key)!!.id)
        choose("vk_driver", b)
        assertEquals(b, MacPrefs.driver(ctx, moon.key)!!.id)
        choose("vk_driver", GpuDrivers.SYSTEM)
        assertNull(MacPrefs.driver(ctx, moon.key))
        choose("vk_driver", b)
        assertNull(d.delete(ctx, b))
        // Its own is gone: the default again. And without that, the phone's.
        assertEquals(a, MacPrefs.driver(ctx, moon.key)!!.id)
        assertNull(d.delete(ctx, a))
        assertEquals(GpuDrivers.SYSTEM, d.default(ctx))
        assertNull(MacPrefs.driver(ctx, moon.key))
        assertNotNull(d.install(ctx, File(tmp.root, "no.zip").apply { writeText("no") }))
    }

    /** Qualcomm's package as far as [NpuPacks] looks at it. */
    private fun npuPackage(dir: File) = File(dir, "qnn-runtime-2.48.0.aar").also { f ->
        fun elf(machine: Int) = ByteArray(4096).also { b -> byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1).copyInto(b); b[18] = machine.toByte() }
        ZipOutputStream(f.outputStream()).use {
            for (n in listOf("libQnnHtp.so", "libQnnHtpPrepare.so", "libQnnSystem.so", "libQnnHtpV81Stub.so")) { it.putNextEntry(ZipEntry("jni/arm64-v8a/$n")); it.write(elf(183)) }
            it.putNextEntry(ZipEntry("jni/arm64-v8a/libQnnHtpV81Skel.so")); it.write(elf(164))
        }
    }

    @Test fun aFolderOfDriversIsAdded() {
        fun row() = all(MacBridge.settings(ctx)).first { it.key == "driver_folder" }
        assertFalse(run(row(), path = tmp.newFolder("empty").path).ok)
        val dir = tmp.newFolder("mine")
        driverZip("Turnip A", dir)
        driverZip("Turnip B", File(dir, "drivers").apply { mkdirs() })
        npuPackage(File(dir, "npu").apply { mkdirs() })
        File(dir, "readme.txt").writeText("no")
        val broken = File(dir, "broken.zip").apply { writeText("no") }
        val r = run(row(), path = dir.path)
        assertTrue(r.message, r.ok)
        assertTrue(r.message, r.message.startsWith("Added 3 of 4 files.\nbroken.zip: "))
        assertEquals(setOf("Turnip A", "Turnip B"), MacBridge.drivers.list(ctx).map { it.name }.toSet())
        assertEquals("81", Components.npuPack(ctx)!!.arch)
        assertTrue(broken.isFile)
        assertEquals(GpuDrivers.SYSTEM, MacBridge.drivers.default(ctx))
    }

    @Test fun theInboxIsReadOnceAtAStart() {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "drivers-op15").apply { mkdirs() }
        try {
            val all = listOf(driverZip("Turnip A", dir), npuPackage(dir), File(dir, "broken.zip").apply { writeText("no") })
            fun start(files: Int) {
                MacBridge.started(ctx)
                val end = System.currentTimeMillis() + 20_000
                while (MacPrefs.seenFiles(ctx).size < files && System.currentTimeMillis() < end) Thread.sleep(20)
                assertEquals(files, MacPrefs.seenFiles(ctx).size)
            }
            start(3)
            val added = MacBridge.drivers.list(ctx).single()
            assertEquals("81", Components.npuPack(ctx)!!.arch)
            assertTrue(all.all { it.isFile })
            // Deleted by the person: it does not come back, and only the new file is read.
            assertNull(MacBridge.drivers.delete(ctx, added.id))
            driverZip("Turnip B", dir)
            start(4)
            assertEquals("Turnip B", MacBridge.drivers.list(ctx).single().name)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun heatFollowsTheHottestSensor() {
        assertTrue(ChipHeat.of(null, null, null).isNaN())
        assertEquals(0.5f, ChipHeat.of(72.0, 60.0, null), 0.001f)
        assertEquals(0.9f, ChipHeat.of(72.0, 93.0, 40.0), 0.001f)
        assertEquals(0.95f, ChipHeat.of(50.0, 50.0, 47.0), 0.001f)
        assertEquals(1.2f, ChipHeat.of(140.0, null, null), 0.001f)
        assertEquals(0f, ChipHeat.of(20.0, 20.0, 20.0), 0.001f)
    }

    // ---- for all Mac games ----

    @Test fun losslessIsCheckedAddedAndDeleted() {
        fun row(key: String) = all(MacBridge.settings(ctx)).firstOrNull { it.key == key }
        assertFalse(run(row("lsfg_import"), path = File(tmp.root, "a.dll").apply { writeText("MZ") }.path).ok)
        val dll = File(tmp.root, "Lossless.dll").apply { writeBytes(ByteArray(70_000).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() }) }
        assertTrue(run(row("lsfg_import"), path = dll.path).ok)
        assertTrue(Components.lsfgDll(ctx).isFile)
        assertTrue(run(row("lsfg_delete")).ok)
        assertNotNull(row("lsfg_import"))
        assertTrue(dll.isFile)
    }

    @Test fun gamesFolderAndLeftOvers() {
        fun row(key: String) = all(MacBridge.settings(ctx)).firstOrNull { it.key == key }
        val dir = tmp.newFolder("Mac")
        assertTrue(run(row("install_dir"), path = dir.path).ok)
        assertEquals(dir.absolutePath, DmgInstallUi.defaultInstallDir(ctx).absolutePath)
        assertTrue(run(row("install_dir_reset")).ok)
        assertNull(row("install_dir_reset"))
        val data = GameLibrary.dataDir(ctx, moon.key)
        File(data, "shader_cache/x").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(2 shl 20)) }
        val save = File(data, "home/save.dat").apply { parentFile!!.mkdirs(); writeText("one") }
        assertNull(row("left_overs"))
        assertNull(MacBridge.remove(ctx, moon, false))
        assertTrue(run(row("left_overs")).ok)
        assertFalse(File(data, "shader_cache").exists())
        assertEquals("one", save.readText())
    }

    @Test fun logsAreDeletedAndOtherFilesStay() {
        val logs = File(tmp.root, "Moon/logs").apply { mkdirs() }
        File(logs, "machlator_20260101_101010.log").writeText("x".repeat(3000))
        File(logs, "mine.log").writeText("x")
        moon
        assertTrue(run(row("delete_logs")).ok)
        assertEquals(listOf("mine.log"), logs.list()!!.toList())
        assertNull(row("delete_logs"))
    }

    @Test fun topicsAreSortedByFunction() {
        val topics = page().map { it.topic }
        assertEquals(topics.sorted(), topics)
        assertEquals(Topic.PICTURE, topics.first())
    }
}
