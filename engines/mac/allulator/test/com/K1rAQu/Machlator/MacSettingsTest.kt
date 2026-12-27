package com.K1rAQu.Machlator

import android.os.Environment
import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.Topic
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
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
                    for (o in if (r.key.startsWith("pad_key")) r.options.take(2) + r.options.takeLast(2) else r.options) {   // some 80 for each button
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
            assertFalse(it.hudOn)
            assertEquals(LiveSettings.SCREEN_RATE_60, it.screenRate)
            assertFalse(it.asksFastScreen)
        }
        // Saving something else does not freeze them.
        choose("fps_limit", "30")
        SharedDefaults.prefs(ctx).edit().putInt("side_bars", 1).putBoolean("overlay", true).putBoolean("max_refresh", true).apply()
        live().let {
            assertEquals(1, it.sideBarMode)
            assertTrue(it.hudOn)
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
        val source = File("../android-app/src/main/kotlin/com/K1rAQu/Machlator/DebugWindows.kt").readText()
        val known = mapOf("RuntimeVars.TURNIP_NOLRZ" to RuntimeVars.TURNIP_NOLRZ, "RuntimeVars.DRIVER_HEAP" to RuntimeVars.DRIVER_HEAP,
            "RuntimeVars.SPARSE_HEAPS" to RuntimeVars.SPARSE_HEAPS, "RuntimeVars.PAD_XINPUT_ORDER" to RuntimeVars.PAD_XINPUT_ORDER,
            "RuntimeVars.TURNIP_NOPREAMBLE" to RuntimeVars.TURNIP_NOPREAMBLE, "RuntimeVars.FAST_DISPLAY" to RuntimeVars.FAST_DISPLAY)
        val theirs = Regex("(?:RuntimeSwitch|forCronos)\\((\"[A-Z0-9_]+\"|RuntimeVars\\.[A-Z_0-9]+),").findAll(source)
            .map { m -> m.groupValues[1].let { known[it] ?: it.trim('"') } }.toSet()
        assertTrue(theirs.size > 60)
        val games = listOf("", "com.cdprojektred.cyberpunk2077", "com.ubisoft.assassinscreed.Red", "com.larian.bg3", "com.505games.deathstranding", "com.bloober.Cronos")
        // One that upstream has given up and still works.
        assertEquals(theirs + "MACHLATOR_AIR_STATIC_INIT_TRACE", games.flatMap { MacSwitches.of(it) }.flatMap { it.second }.map { it.name }.toSet())
        // What a game or a driver has on by itself is shown as on, under the same names.
        val all = MacSwitches.Here(turnip = true, console = true, windowsPad = true)
        for (g in games) {
            val usual = MacSwitches.of(g).flatMap { it.second }
            val here = MacSwitches.of(g, all).flatMap { it.second }
            assertEquals(usual.map { it.name }, here.map { it.name })
            assertEquals(here.size, here.map { it.name }.toSet().size)
            assertTrue(here.single { it.name == "MACHLATOR_HONEST_NAN" }.onByDefault && here.single { it.name == RuntimeVars.PAD_XINPUT_ORDER }.onByDefault)
            assertEquals(g == games.last(), here.single { it.name == "MACHLATOR_VIS_MARK" }.onByDefault)
        }
    }

    @Test fun aGameWithAMemoryProfileSavesMemoryByItself() {
        val p = MacPrefs.game(ctx, moon.key)
        fun entry(bundle: String) = MacBridge.withGame(ctx, moon.key) { it }!!.let { GameEntry(bundle, it.name, it.version, it.appDir, it.exePath, it.dataRoot, "", "", it.arch, "", "", 0, 0, 0) }
        fun env(bundle: String) = MacLaunch.environment(entry(bundle), p, emptyList(), false).map { it.substringBefore('=') }
        assertFalse(RuntimeVars.COLD_MEMORY in env("com.example.moon"))
        switch("cold_memory", true)
        assertTrue(RuntimeVars.COLD_MEMORY in env("com.example.moon"))
        switch("cold_memory", false)
        assertFalse(RuntimeVars.COLD_MEMORY in env("com.Facepunch-Studios-LTD.Rust"))
        assertEquals(0, MacPrefs.profileFlags(p, entry("com.example.moon")))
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

    // ---- the game's own picture settings ----

    @Test fun onePresetForAllOrEachByItself() {
        assertNull(row("gfx_preset"))  // most games have none
        for (profile in listOf(GameProfiles.CP2077, GameProfiles.PALWORLD, GameProfiles.POE2)) {
            val groups = GameGraphics.groupsFor(profile)
            fun presets() = MacBridge.withGame(ctx, moon.key) { MacPresets(SettingRows(ctx, moon.key), groups, LiveSettings.load(ctx)) }!!
            fun preset() = presets().rows(true).first() as Setting.Choice
            fun part(id: String) = presets().page(true).single().items.first { it.key == "gfx_$id" } as Setting.Choice
            assertEquals("As the game sets it", preset().label)
            val seen = HashSet<List<Int>>()
            for (o in preset().options) {
                preset().set.set(o.value)
                assertEquals(o.label, preset().label)
                assertTrue(o.label, seen.add(groups.map { live().gfxLevel(it) }))
            }
            assertEquals(MacPresets.PRESETS.size, seen.size)
            preset().set.set("0")
            assertTrue(groups.all { live().gfxLevel(it) == 0 })
            part(groups[0].id).set.set("2")
            assertEquals("Your own", preset().label)
            preset().set.set(MacPresets.OWN)
            assertEquals(2, live().gfxLevel(groups[0]))
            preset().set.set("4")
            assertEquals("As the game sets it", preset().label)
            // Our words fit the engine's levels, and none of its own are left.
            for (g in groups) assertFalse(g.id, MacPresets.words(g).title == g.title && g.id !in setOf("shadows", "fog", "lighting", "reflections", "poe2_shadows", "poe2_weather"))
        }
    }

    @Test fun aGameWithOneChoiceShowsItAtOnce() {
        for ((profile, last) in listOf(GameProfiles.ACSHADOWS to 1, GameProfiles.DEATHSTRANDING to 2)) {
            val g = GameGraphics.groupsFor(profile).single()
            fun row() = MacBridge.withGame(ctx, moon.key) { MacPresets(SettingRows(ctx, moon.key), listOf(g), LiveSettings.load(ctx)) }!!.rows(false).single() as Setting.Choice
            assertFalse(MacPresets.words(g).title == g.title && g.id !in setOf("ds_aniso", "acs_ground"))
            assertEquals("As the game sets it", row().label)
            row().set.set("0")
            assertEquals(0, live().gfxLevel(g))
            row().set.set("$last")
            assertEquals("As the game sets it", row().label)
        }
    }

    // ---- a console's game packed on the phone ----

    @Test fun aPackedGameOffersWhatItsPackerWrites() {
        assertNull(row("packed_game"))
        val build = File(tmp.root, "NxNative Games/0100_build").apply { mkdirs() }
        File(build, "nxnative-game.txt").writeText("name=Star\nstate=ready\napp=nxnative-game.app\n")
        val star = app(build, "nxnative-game", title = "Star")
        val dm = File(star, "Contents/Resources/dm").apply { mkdirs() }
        val g = MacBridge.add(ctx, MacBridge.find(ctx, star).single(), Progress.None).game!!
        assertTrue(MacBridge.withGame(ctx, g.key) { NxNativeGames.isOne(it) }!!)
        assertNotNull(row("packed_none", g))
        File(dm, "nxnative-settings.en.tsv").writeText("# list\nDM_RES\tchoice\tPicture\t720\t\t\tResolution\tLower is faster\t720=720p\t1080=1080p\n" +
            "DM_FOG\ttoggle\tPicture\t1\tDM_RES=1080\t\tFog\t\t1=On\t0=Off\nDM_MINE\ttoggle\tOther\t1\t\t\tMine\t\t1=On\t0=Off\n")
        val env = File(dm, "env.txt").apply { writeText("DM_MINE=0\n") }
        assertNull(row("packed_DM_FOG", g))
        choose("packed_DM_RES", "1080", g)
        assertEquals("1080", chosen("packed_DM_RES", g))
        assertTrue((row("packed_DM_FOG", g) as Setting.Toggle).value)
        (row("packed_DM_FOG", g) as Setting.Toggle).set.set(false)
        assertTrue(row("packed_DM_MINE", g) is Setting.Info)
        assertEquals(setOf("DM_RES=1080", "DM_FOG=0", "DM_MINE=0"), env.readLines().filter { "=" in it }.toSet())
        // Without its packer it cannot start, and the reason is a sentence.
        val no = MacBridge.play(ctx, g) as Launch.Blocked
        assertTrue(no.reason, "not installed" in no.reason)
    }

    // ---- videos ----

    @Test fun videosOfThisGameAreListed() {
        assertNotNull(row("record_folder"))
        assertNull(row("record_mic_allow"))
        switch("record_mic", true)
        assertNotNull(row("record_mic_allow"))
        val dir = MacRecordings.dir().apply { mkdirs() }
        for (n in listOf("Moon 2026-12-19_23-59-01.mp4", "Moon 2026-12-20_08-05-00.mp4", "Moon 2 2026-12-19_23-59-01.mp4", "Moon.mp4")) File(dir, n).writeText("x")
        assertEquals("2", (row("recordings") as Setting.Page).value)
        assertEquals(listOf("2026-12-20 08:05", "2026-12-19 23:59"), all(page()).filter { it.key.startsWith("video ") }.map { it.title })
        assertNull(row("record_folder"))
    }

    // ---- games on a PC ----

    private class FakePc(private val games: File) : PcCalls() {
        var wifi = true
        var wrong = ""
        var typed = true
        var cancelled = false
        var address = "10.0.0.5"
        override fun onWifi(ctx: android.content.Context) = wifi
        override fun discover(address: String) = listOf(FoundHost("pc1", "Desk", this.address, 47632))
        override fun check(h: NetHost) = if (h.addr == address) wrong else "unreachable: timed out"
        override fun pairBegin(address: String, port: Int, phone: String) = "ok\t7\t123456\tpc1\tDesk"
        override fun pairFinish(handle: Int): String {
            val end = System.currentTimeMillis() + 5_000
            while (!typed && !cancelled && System.currentTimeMillis() < end) Thread.sleep(10)
            return if (cancelled) "err\tcancelled" else "ok\tclient\t00ff"
        }
        override fun pairCancel(handle: Int) { cancelled = true }
        override fun browse(h: NetHost) = "ok\nroot\tGames\napp\tGames\tMoon/Moon.app\napp\tGames\tOld.app\n"
        override fun read(h: NetHost, root: String, path: String, max: Int): ByteArray? = File(games, path).takeIf { it.isFile }?.readBytes()
        override fun sync(h: NetHost, root: String, base: String, dir: File, app: String): String {
            File(File(games, base), app).copyRecursively(File(dir, "netcache/tree/$app"), true)
            return ""
        }
        override fun synced(out: LongArray) { out[0] = 1; out[1] = 2 }
    }

    private fun withPc(work: (FakePc) -> Unit) {
        val games = tmp.newFolder("pc")
        app(File(games, "Moon"), "Moon", title = "Moon on the PC")
        app(games, "Old", cpu = MachO.CPU_X86_64)
        val before = MacPc.calls
        try {
            MacPc.lookAgain()
            work(FakePc(games).also { MacPc.calls = it })
        } finally {
            MacPc.calls = before
            MacPc.lookAgain()
        }
    }

    /** Windows does not rename a file over another: a test there finishes what the engine's list of PCs began. */
    private fun listWritten() = File(ctx.macFilesDir, "net_hosts.json.tmp").let { if (it.isFile) { it.copyTo(File(ctx.macFilesDir, "net_hosts.json"), true); it.delete() } }

    private fun pcRow(key: String) = all(MacBridge.settings(ctx)).firstOrNull { it.key == key }

    @Test fun aPcIsPairedAndItsGameAdded() = withPc { pc ->
        val steps = ArrayList<String>()
        val r = (pcRow("pc_pair pc1") as Setting.Task).run.run(ctx, TaskInput("", null), object : Progress { override fun step(text: String, percent: Int) { steps += text } override fun cancelled() = false })
        assertTrue(r.message, r.ok)
        assertTrue(steps.toString(), pc.typed)
        assertEquals("client", NetHosts.find(ctx, "pc1")!!.clientId)
        assertNull(pcRow("pc_pair pc1"))
        // Every word on these pages, too.
        wordsAreOursAndKeysAreUnique()
        assertTrue(run(pcRow("pc_check pc1")).ok)
        assertTrue(run(pcRow("pc_game pc1 Games/Old.app")).message.contains("Intel"))
        assertEquals(0, MacBridge.games(ctx).count { it.title != "Moon" })
        // The copy on the phone is another game with the same name for the library.
        assertTrue(run(pcRow("pc_game pc1 Games/Moon/Moon.app")).message.contains("already"))
        assertNull(MacBridge.remove(ctx, moon, false))
        assertTrue(run(pcRow("pc_game pc1 Games/Moon/Moon.app")).ok)
        val g = MacBridge.games(ctx).single()
        assertEquals("Moon on the PC", g.title)
        assertEquals("Desk/Games/Moon", g.source)
        assertEquals("Added", (pcRow("pc_game pc1 Games/Moon/Moon.app") as Setting.Task).value)
        assertNotNull(MacBridge.play(ctx, g) as? com.allulator.core.Launch.Start)
        // Elsewhere on the network now: found again by its id.
        pc.address = "10.0.0.9"
        assertNotNull(MacBridge.play(ctx, g) as? com.allulator.core.Launch.Start)
        listWritten()
        assertEquals("10.0.0.9", NetHosts.find(ctx, "pc1")!!.addr)
        pc.wrong = "unreachable: refused"
        assertTrue((MacBridge.play(ctx, g) as com.allulator.core.Launch.Blocked).reason.contains("Desk can't be reached"))
        pc.wifi = false
        assertEquals("Try anyway", (MacBridge.play(ctx, g) as com.allulator.core.Launch.Ask).yes)
        assertTrue(run(pcRow("pc_forget pc1")).ok)
        listWritten()
        assertTrue((MacBridge.play(ctx, g) as com.allulator.core.Launch.Blocked).reason.contains("not paired"))
        // Removing it leaves the PC's files alone.
        assertNull(MacBridge.removableFiles(ctx, g))
        assertNull(MacBridge.remove(ctx, g, false))
        assertTrue(File(tmp.root, "pc/Moon/Moon.app/Contents/Resources/data.bin").isFile)
    }

    @Test fun theCodeIsShownAndPairingCanBeCancelled() = withPc { pc ->
        pc.typed = false
        val steps = ArrayList<String>()
        val r = (pcRow("pc_pair pc1") as Setting.Task).run.run(ctx, TaskInput("", null), object : Progress {
            override fun step(text: String, percent: Int) { steps += text }
            override fun cancelled() = steps.size > 2
        })
        assertTrue(r.ok)
        assertTrue(steps.toString(), steps.any { it.contains("on Desk: 123 456") })
        assertTrue(pc.cancelled)
        assertNull(NetHosts.find(ctx, "pc1"))
    }

    @Test fun withoutANetworkThePagesStillOpen() {
        val rows = all(MacBridge.settings(ctx))
        assertNotNull(rows.firstOrNull { it.key == "pc_no_wifi" })
        assertFalse(run(rows.first { it.key == "pc_address" }, "10.0.0.5").ok)
        (rows.first { it.key == "pc_cache" } as Setting.Choice).set.set("8192")
        assertEquals("8 GB", (pcRow("pc_cache") as Setting.Choice).label)
    }

    @Test fun theProgramForThePcIsSaved() {
        val out = tmp.newFolder("out")
        val r = run(pcRow("pc_program"), path = out.path)
        assertTrue(r.message, r.ok)
        assertTrue(out.listFiles()!!.single().readBytes().contentEquals(File("../tools/machlator_host.py").readBytes()))
        assertFalse(run(pcRow("pc_program"), path = File(tmp.root, "gone").path).ok)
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

    // ---- saves on the phone ----

    private val storage get() = Environment.getExternalStorageDirectory()
    private fun file(at: File, text: String) = at.apply { parentFile!!.mkdirs(); writeText(text) }
    private fun found(prefix: String = "found ") = all(page()).filter { it.key.startsWith(prefix) }

    @Test fun aFoldersPlaceIsKnownOrItIsNotOffered() {
        val home = GameLibrary.savesDir(ctx, moon.key)
        assertNotNull(row("place_none"))
        assertNotNull(row("saves_search_none"))
        val config = file(File(home, "Library/Application Support/Studio/Moon/Saved/Config/game.ini"), "now")
        val slot = file(File(home, "Library/Application Support/Studio/Moon/Saved/Slots/slot1.sav"), "now")
        val other = file(File(home, "Library/Preferences/com.test.Moon.plist"), "keep")
        // From a Mac: the same name and the same file in the same place, with another number.
        val mac = File(storage, "Backup/Moon")
        file(File(mac, "Saved/Slots/slot7.sav"), "mac")
        // The same name, but a program, and one with nothing in common; a part of the name; another game's.
        file(File(storage, "Games/Moon/Saved/Slots/slot1.sav"), "no"); file(File(storage, "Games/Moon/Moon.exe"), "x")
        file(File(storage, "Pics/Moon/moon.txt"), "no")
        file(File(storage, "Moon 2/Saved/Slots/slot1.sav"), "no")
        MacSearch.forget()
        assertEquals(listOf("place Library/Application Support/Studio/Moon/Saved", "place Library/Preferences"), found("place ").map { it.key })
        val hit = found().single() as Setting.Task
        assertEquals("found ${mac.path}", hit.key)
        assertTrue(hit.danger && hit.confirm!!.contains("backed up first"))
        gameRuns(true)
        assertFalse(run(hit).ok)
        gameRuns(false)
        val r = run(hit)
        assertTrue(r.message, r.ok)
        // It took the place of the whole folder, and of nothing else.
        assertEquals("mac", File(slot.parentFile, "slot7.sav").readText())
        assertFalse(slot.exists() || config.exists())
        assertEquals("keep", other.readText())
        assertEquals("mac", File(mac, "Saved/Slots/slot7.sav").readText())
        Thread.sleep(1100)
        assertTrue(run(all(page()).first { it.key.startsWith("old ") }).ok)
        assertEquals("now", slot.readText())
    }

    @Test fun aContainerIsTheGamesHome() {
        val mac = File(storage, "From Mac/com.test.Moon")
        file(File(mac, "Data/Library/Application Support/Moon/a.sav"), "mac")
        file(File(mac, "Data/Library/Caches/big.bin"), "x")
        file(File(mac, "Data/Desktop/other.txt"), "x")
        assertTrue(run(found().single()).ok)
        val home = GameLibrary.savesDir(ctx, moon.key)
        assertEquals("mac", File(home, "Library/Application Support/Moon/a.sav").readText())
        assertFalse(File(home, "Library/Caches").exists() || File(home, "Desktop").exists())
    }

    @Test fun archivesAreKnownByWhatIsInThem() {
        val save = file(File(GameLibrary.savesDir(ctx, moon.key), "Library/Application Support/Moon/save.dat"), "one")
        assertTrue(run(row("saves_export"), path = storage.path).ok)
        val mine = storage.listFiles()!!.single { it.extension == "zip" }
        assertTrue(mine.renameTo(File(storage, "whatever.zip")))
        // Another game's under this one's name.
        file(File(GameLibrary.savesDir(ctx, game("Sun").key), "s.dat"), "sun")
        assertTrue(run(row("saves_export", game("Sun")), path = storage.path).ok)
        val sun = storage.listFiles()!!.single { it.name.startsWith("Sun_saves") }
        assertTrue(sun.renameTo(File(storage, "Moon_saves_20260101_0000.zip")))
        file(File(storage, "Moon_saves.zip"), "not a zip")
        MacSearch.forget()
        val hit = found().single()
        assertEquals("found ${File(storage, "whatever.zip").path}", hit.key)
        save.writeText("two")
        assertTrue(run(hit).ok)
        assertEquals("one", save.readText())
    }

    @Test fun withoutABackupNothingIsReplaced() {
        val save = file(File(GameLibrary.savesDir(ctx, moon.key), "Library/Application Support/Moon/save.dat"), "one")
        file(File(storage, "Moon/save.dat"), "mac")
        val hit = found().single()
        // A file where the backups' folder should be.
        val dir = SavesUi.backupDir(ctx, moon.key).apply { deleteRecursively(); parentFile!!.mkdirs(); writeText("x") }
        val r = run(hit)
        assertFalse(r.ok)
        assertTrue(r.message, r.message.contains("could not be backed up"))
        assertEquals("one", save.readText())
        assertFalse(run(row("saves_backup")).ok)
        dir.delete()
        assertTrue(run(row("saves_backup")).ok)
        assertEquals(1, SaveArchive.backups(dir).size)
    }

    // ---- ready-made shaders ----

    private fun library(g: GameRef = moon) = File(GameLibrary.dataDir(ctx, g.key), "shader_cache/pso_library").apply { mkdirs() }

    private fun function(stage: Int, name: String, code: ByteArray, version: Int = 1) = ByteBuffer.allocate(52 + name.length + code.size).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0x464C5350).putInt(version).putInt(stage).putInt(name.length).putInt(code.size).put(ByteArray(32)).put(name.toByteArray()).put(code).array()

    private fun code(text: String) = byteArrayOf(0x42, 0x43, 0xC0.toByte(), 0xDE.toByte()) + " $text".toByteArray()

    // The keys, and the names of the book's records, were worked out from the runtime's formulas by another program.
    private val vs = "98e5c9356c28f9d1"
    private val fs = "93381a148a0d7340"
    private val linked = "5d9553171ec880a0"
    private val line = "R $vs $fs 1 126 1 97 0 1 0 0 1 0 0 15 DC V2:b0.32.0,a0.0.106.0,"
    private val linkedLine = "R $linked 0000000000000000 1 126 0 MS4"

    private fun record(dir: File) {
        File(dir, "fn_$vs.bin").writeBytes(function(0, "main_vs", code("vertex")))
        File(dir, "fn_$fs.bin").writeBytes(function(1, "main_fs", code("fragment")))
        val parts = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(vs.toULong(16).toLong()).putLong(fs.toULong(16).toLong()).array()
        File(dir, "fn_$linked.bin").writeBytes(function(0, "main_vs", parts, 2))
        File(dir, "states.txt").writeText("$line\n$linkedLine\nR cut")
        File(dir, "hot.txt").writeText(line)
        File(dir.parentFile, "v9/vk_pipeline_cache.x.bin").apply { parentFile!!.mkdirs() }.writeText("driver")
    }

    /** A copy of [from] with some entries changed: null takes one out. */
    private fun changed(from: File, name: String, change: Map<String, ByteArray?>): File = File(storage, name).also { to ->
        ZipFile(from).use { z ->
            ZipOutputStream(to.outputStream()).use { o ->
                val all = z.entries().toList().associate { it.name to z.getInputStream(it).readBytes() } + change
                for ((n, b) in all) if (b != null) { o.putNextEntry(ZipEntry(n)); o.write(b) }
            }
        }
    }

    @Test fun shadersGoOutAndIntoTheSameGame() {
        assertNotNull(row("shaders_now"))
        assertNull(row("compile_now"))
        assertNull(row("shaders_save"))
        record(library())
        assertTrue(row("shaders_now")!!.title.startsWith("2 "))
        assertNotNull(row("compile_now"))
        assertTrue(run(row("shaders_save"), path = storage.path).ok)
        val zip = storage.listFiles()!!.single { it.extension == "zip" }
        assertEquals(setOf("manifest.json", "states.txt", "fn_$vs.bin", "fn_$fs.bin", "fn_$linked.bin"), ZipFile(zip).use { z -> z.entries().toList().map { it.name }.toSet() })
        // On another phone, where the game has recorded something else; the last line was cut off when the game was killed.
        library().deleteRecursively()
        File(library(), "states.txt").writeText("$line\nU 00000000000000aa 8 8 1")
        val hit = found("shaders ").single { it is Setting.Task }
        gameRuns(true)
        assertFalse(run(hit).ok)
        assertFalse(run(row("shaders_save"), path = storage.path).ok)
        gameRuns(false)
        val r = run(hit)
        assertTrue(r.message, r.message.startsWith("1 added"))
        assertEquals(listOf(line, "U 00000000000000aa 8 8 1", linkedLine), File(library(), "states.txt").readLines())
        assertTrue(File(library(), "fn_$linked.bin").isFile)
        assertFalse(File(library().parentFile, "pso_import").exists())
        assertTrue(run(hit).message.contains("Nothing new"))
        // Not for another game.
        assertTrue(run(row("shaders_use", game("Sun")), path = zip.path).message.contains("not from Sun"))
        assertTrue(all(page(game("Sun"))).none { it.key.startsWith("shaders /") || it.key == "shaders ${zip.path}" })
    }

    @Test fun shadersThatDoNotFitAreRefusedWhole() {
        record(library())
        assertTrue(run(row("shaders_save"), path = storage.path).ok)
        val zip = storage.listFiles()!!.single { it.extension == "zip" }
        library().deleteRecursively()
        val good = function(0, "main_vs", code("vertex"))
        val bad = mapOf(
            "a driver's cache" to mapOf("vk_pipeline_cache.x.bin" to ByteArray(9)),
            "a path" to mapOf("../fn_$vs.bin" to good),
            "a capital" to mapOf("fn_${vs.uppercase()}.bin" to good),
            "other content" to mapOf("fn_$vs.bin" to function(0, "main_vs", code("vertey"))),
            "another key" to mapOf("fn_00000000000000aa.bin" to good),
            "no magic" to mapOf("fn_$vs.bin" to good.copyOf().also { it[0] = 0 }),
            "a later version" to mapOf("fn_$vs.bin" to good.copyOf().also { it[4] = 3 }),
            "a wrong length" to mapOf("fn_$vs.bin" to good + 0),
            "a missing function" to mapOf("fn_$fs.bin" to null),
            "a strange line" to mapOf("states.txt" to "R $vs $fs 1 126 9\n".toByteArray()),
            "a number no driver knows" to mapOf("states.txt" to line.replace(" 97 0 1 ", " 97 0 77 ").toByteArray()),
            "a broken book" to mapOf("vulkan_pipelines.bin" to "MLBOOK01 and more".toByteArray()),
        )
        for ((what, change) in bad) {
            val r = run(row("shaders_use"), path = changed(zip, "bad.zip", change).path)
            assertFalse(what, r.ok)
            assertTrue("$what: ${r.message}", r.message.contains("damaged"))
            assertEquals(what, 0, library().list()!!.size)
        }
        assertTrue(run(row("shaders_use"), path = changed(zip, "bad.zip", mapOf("manifest.json" to "{}".toByteArray())).path).message.contains("no shaders"))
        assertTrue(run(row("shaders_use"), path = zip.path).ok)
    }

    @Test fun theBookOfAVulkanGameIsMergedByRecord() {
        fun number(v: String) = v.toULong(16).toLong()
        fun rec(kind: Int, raw: ByteArray, a: String, b: String): ByteArray {
            val packed = if (raw.size < 256) raw else ByteArray(raw.size).let { o -> Deflater(1).run { setInput(raw); finish(); o.copyOf(deflate(o)) } }
            val head = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putInt(0x43455242).putInt(kind).putInt(packed.size).putInt(raw.size).putInt(3).putInt(0).putLong(number(a)).putLong(number(b))
            return head.putLong(ShaderFiles.checkOf(head.array())).array() + packed
        }
        assertEquals(number("65058b81a11a8495"), ShaderFiles.checkOf(ByteArray(48) { it.toByte() }))
        val shader = rec(1, ByteArray(300) { (it * 37 + 5).toByte() }, "61a7fe84e180c770", "e2a5d397cc162727")
        val pipeline = rec(6, "draws with it".toByteArray(), "692f44f8c0772e67", "99e81012f8321442")
        val magic = "MLBOOK01".toByteArray()
        val book = File(library(), "vulkan_pipelines.bin").apply { writeBytes(magic + shader + pipeline) }
        assertTrue(row("shaders_now")!!.title.startsWith("1 "))
        assertTrue(run(row("shaders_save"), path = storage.path).ok)
        val zip = storage.listFiles()!!.single { it.extension == "zip" }
        // The other phone has the shader, and half a record behind it.
        book.writeBytes(magic + shader + pipeline.copyOf(20))
        assertTrue(run(row("shaders_use"), path = zip.path).message.startsWith("1 added"))
        assertTrue(book.readBytes().contentEquals(magic + shader + pipeline))
        val other = pipeline.copyOf().also { it[it.size - 1] = 0 }
        book.writeBytes(magic)
        assertFalse(run(row("shaders_use"), path = changed(zip, "bad.zip", mapOf("vulkan_pipelines.bin" to magic + shader + other)).path).ok)
        assertEquals(8L, book.length())
    }

    @Test fun theRuntimeStillKeepsShadersThisWay() {
        val runtime = File("../runtime/graphics")
        fun has(file: String, vararg texts: String) = File(runtime, file).readText().let { t -> texts.forEach { assertTrue("$file: $it", it in t) } }
        has("metal/metal_runtime_pso_library.inl", "kPsoLibFnMagic = 0x464C5350", "kPsoLibFnVersion = 1;", "kPsoLibLinkedVersion = 2;", "\"/states.txt\"", "\"R %016llx %016llx %d %d %u\"", "\"U %016llx %u %u %u\"",
            "\" %d %u %d %d %d %d %d %d %u\"", "psolib_linked_key(parts) == key",
            "state += \" DC\"", "state += \" AC\"", "state += \" MS\" + std::to_string(sig.samples)", "state += \" \" + vin->key")
        has("metal/metal_shaders.cpp", "uint64_t key = 0xcbf29ce484222325ULL;", "a = (a ^ p[i]) * 0x100000001b3ULL;", "return function_keys(fn).key;")
        has("metal/metal_runtime_vk_direct.inl", "\"/vulkan_pipelines.bin\"")
        has("mvk/pipeline_book.cpp", "0x31304B4F4F424C4DULL", "0x43455242", "sizeof(Record) == 48", "kShader = 1, kSampler, kSetLayout, kLayout, kPass, kGraphics, kCompute, kDrawn")
    }

    // ---- drivers ----

    private fun driverZip(name: String, dir: File = tmp.root): File = File(dir, "$name.zip").also { f ->
        ZipOutputStream(f.outputStream()).use {
            it.putNextEntry(ZipEntry("meta.json"))
            it.write("""{"schemaVersion":1,"name":"$name","vendor":"Mesa","driverVersion":"Vulkan 1.4","minApi":28,"libraryName":"vulkan.ad.so"}""".toByteArray())
            it.putNextEntry(ZipEntry("vulkan.ad.so"))
            it.write(ByteArray(4096).also { b -> byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1).copyInto(b); b[18] = 183.toByte(); name.toByteArray().copyInto(b, 64) })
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

    @Test fun theAiProcessorsFilesAreAdded() {
        val r = MacBridge.ai.install(ctx, npuPackage(tmp.newFolder("mine")), Progress.None)
        assertTrue(r.message, r.ok)
        assertEquals("81", Components.npuPack(ctx)!!.arch)
        assertTrue(MacBridge.ai.page(ctx)!!.value.contains("Hexagon V81"))
        assertFalse(MacBridge.ai.install(ctx, File(tmp.root, "broken.aar").apply { writeText("no") }, Progress.None).ok)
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

    /** From 0.94 on a game is held at 30 frames a second until 0.75 (heat_hold.hpp), so a single hot reading must not count. */
    @Test fun onlyHeatThatLastsCounts() {
        val h = ChipHeat()
        var now = 0L
        fun look(c: Double, shell: Double? = null) = h.look(now, c, 60.0, shell).also { now += 2000 }
        repeat(30) { assertTrue(look(80.0) < 0.70f) }
        assertTrue("one core for a moment", look(99.0) < 0.75f)
        repeat(5) { look(80.0) }
        repeat(60) { i -> assertTrue("up and down around 88", look(if (i % 4 == 0) 98.0 else 85.0) < 0.90f) }
        val hot = (1..60).first { look(99.0) >= 0.94f } * 2
        assertTrue("heat that stays: after $hot s", hot in 10..40)
        val cool = (1..60).first { look(75.0) <= 0.75f } * 2
        assertTrue("and it is let go after $cool s", cool in 4..30)
        assertTrue("the case is slow by itself", look(60.0, 47.0) > 0.94f)
        now += 60_000
        assertEquals("after a break nothing of before counts", ChipHeat.of(50.0, 60.0, null), look(50.0), 0.001f)
        assertTrue(h.look(now, null, null, null).isNaN())
    }

    @Test fun aBuildForNewProcessorsLooksAtThePhone() {
        val old = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm lrcpc dcpop asimddp\n"   // Snapdragon 888
        val new = "Features\t: fp asimd evtstrm aes pmull sha1 sha2 crc32 atomics fphp asimdhp cpuid asimdrdm jscvt fcma lrcpc dcpop sha3 sm3 sm4 asimddp sha512 sve asimdfhm dit uscat ilrcpc flagm ssbs sb paca pacg dcpodp sve2 flagm2 frint svei8mm svebf16 i8mm bf16 dgh bti\n"
        assertTrue(MacProcessor.isNew(new + new))
        assertFalse("one older core", MacProcessor.isNew(new + old))
        assertFalse("nothing to read", MacProcessor.isNew(""))
        assertNull("the usual build runs everywhere", MacProcessor.unavailable(high = false) { old })
        assertNotNull(MacProcessor.unavailable(high = true) { old })
        assertNull(MacProcessor.unavailable(high = true) { new })
    }

    @Test fun shadersMadeDuringPlayAreTold() {
        val w = ShaderWork()
        fun look(running: Long, asked: Long, rest: Long) = w.look(LongArray(13).also { it[0] = running; it[2] = asked; it[3] = rest })
        repeat(5) { assertNull("a few now and then", look(1, 2, 0)) }
        assertFalse(w.tell())
        assertNull(look(4, 10, 300))
        assertEquals(310, look(4, 6, 300))
        assertTrue(w.tell())
        assertFalse("once", w.tell())
        assertEquals("to the last one", 2, look(1, 1, 0))
        repeat(4) { assertNull(look(0, 0, 0)) }
        assertNull(look(1, 1, 0))
    }

    // ---- for all Mac games ----

    @Test fun losslessIsCheckedAddedAndDeleted() {
        val store = MacBridge.lossless
        assertNotNull(store.install(ctx, File(tmp.root, "a.dll").apply { writeText("MZ") }))
        assertFalse(store.added(ctx))
        val dll = File(tmp.root, "Lossless.dll").apply { writeBytes(ByteArray(70_000).also { it[0] = 'M'.code.toByte(); it[1] = 'Z'.code.toByte() }) }
        assertNull(store.install(ctx, dll))
        assertTrue(Components.lsfgDll(ctx).isFile && store.added(ctx))
        assertNull(store.delete(ctx))
        assertFalse(store.added(ctx))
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
