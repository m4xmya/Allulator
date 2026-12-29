package com.winlator.cmod

import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.TaskInput
import com.winlator.cmod.contents.ComponentCatalogCache
import com.winlator.cmod.contents.RemoteDriverCatalog
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.fexcore.FEXCorePreset
import com.winlator.cmod.ui.settings.readConfig
import com.winlator.cmod.ui.settings.writeConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The speed of each time, async DXVK, Cross86 and the Rutabaga drivers. */
class WineRunsTest : WineTest() {
    private val key: String by lazy { add(exe(File(storage, "Games/A/a.exe")), "A").key }
    private fun shortcut(k: String = key) = WineLibrary.open(ctx, k)!!
    private fun item(name: String, k: String = key): Setting? = WineBridge.gameSettings(ctx, game(k)).flatMap { it.items }.firstOrNull { it.key == name }
    private fun page(name: String) = (item(name) as Setting.Page).sections.read(ctx).flatMap { it.items }
    private fun choose(of: List<Setting>, name: String, value: String) = (of.first { it.key == name } as Setting.Choice).set.set(value)
    private fun dxvk(k: String = key) = readConfig(shortcut(k).getExtra("dxwrapperConfig"), "version", ',')

    /** @param rates frames per second, two seconds each */
    private fun play(meter: WineRuns.Meter, rates: List<Int>, from: Pair<Long, Long> = 0L to 0L): Pair<Long, Long> {
        var (now, all) = from
        meter.look(now, all)
        for (r in rates) { now += 2000; all += 2L * r; meter.look(now, all) }
        return now to all
    }

    @Test fun theMeterCountsOnlyWhatIsPlayed() {
        val m = WineRuns.Meter(5)
        val warm = List(15) { 5 }
        var at = play(m, warm + List(59) { 40 })
        assertNull("not two minutes yet", m.result(emptyMap()))
        at = play(m, List(300) { 0 }, at)          // a pause
        at = at.first + 3_600_000 to at.second     // another app in front: nobody looked
        play(m, List(31) { 40 } + List(10) { 20 }, at)
        val r = m.result(mapOf("a" to "b"))!!
        assertEquals(200, r.seconds)
        assertEquals(38f, r.fps, 0.01f)
        assertEquals(20f, r.low, 0.01f)
        assertEquals(5L, r.at)
    }

    @Test fun theSettingsOfTheBestTimeAreTakenAgain() {
        assertNull("nothing before the first time", item("runs"))
        val then = WineRuns.settingsOf(shortcut())
        WineRuns.write(ctx, key, WineRuns.Run(1000, 600, 41.4f, 30.2f, then))
        WineLibrary.edit(ctx, key) {
            putExtra("screenSize", "1920x1080"); putExtra("box64Preset", "STABILITY"); putExtra("nativeFpsLimit", "30"); putExtra("controlsProfile", "3")
            WineDrivers.choose(ctx, this, "")
        }
        WineRuns.write(ctx, key, WineRuns.Run(2000, 600, 22f, 15f, WineRuns.settingsOf(shortcut())))
        assertEquals("41 fps at best", (item("runs") as Setting.Page).value)
        val rows = page("runs")
        assertEquals(listOf("22 fps, 15 in the slowest parts", "41 fps, 30 in the slowest parts"), rows.map { it.title })
        assertTrue("those of now have nothing to press", rows[0] is Setting.Info)
        assertTrue(rows[0].note, "1920 × 1080" in rows[0].note && "at most 30 fps" in rows[0].note && "FEXCore" in rows[0].note)
        val use = rows[1] as Setting.Task
        assertTrue(use.note, "DXVK 2.3.1-gplasync" in use.note)
        val r = use.run.run(ctx, TaskInput("", null), Progress.None)
        assertTrue(r.message, r.ok)
        assertEquals(then, WineRuns.settingsOf(shortcut()))
        assertEquals("controls stay", "3", shortcut().getExtra("controlsProfile"))
        assertTrue(page("runs")[1] is Setting.Info)
    }

    @Test fun settingsWithAPartThatIsGoneAreNotTaken() {
        val old = WineRuns.settingsOf(shortcut()).toMutableMap()
        old["dxwrapperConfig"] = writeConfig(old["dxwrapperConfig"], "version", "9.9-gone", ',')
        val before = WineRuns.settingsOf(shortcut())
        val r = WineRuns.use(ctx, key, WineRuns.Run(1, 200, 60f, 50f, old))
        assertFalse(r.ok)
        assertTrue(r.message, "DXVK 9.9-gone" in r.message)
        assertEquals(before, WineRuns.settingsOf(shortcut()))
    }

    @Test fun onlyTheLastTimesAreKeptAndTheyGoWithTheGame() {
        for (i in 1L..20L) WineRuns.write(ctx, key, WineRuns.Run(1_700_000_000_000 + i, 200, i.toFloat(), 1f, emptyMap()))
        WineRuns.write(ctx, key, WineRuns.Run(1_700_000_000_020, 260, 99f, 1f, emptyMap()))
        val all = WineRuns.read(ctx, key)
        assertEquals(12, all.size)
        assertEquals("one file for one time", listOf(99f, 19f), all.take(2).map { it.fps })
        assertNull(WineBridge.remove(ctx, game(key), false))
        assertTrue(WineRuns.read(ctx, key).isEmpty())
    }

    /** A part that the settings name and the app does not bring would be a game without DirectX. */
    @Test fun everyBundledPartIsThere() {
        for (v in ctx.resources.getStringArray(R.array.dxvk_version_entries) + DefaultVersion.DXVK) ctx.assets.open("dxwrapper/dxvk-$v.tzst").use { assertTrue(v, it.available() > 1_000_000) }
        for (v in listOf(DefaultVersion.FEXCORE, WineCross86.VERSION)) ctx.assets.open("fexcore/fexcore-$v.tzst").use { assertTrue(v, it.available() > 1_000_000) }
        assertEquals("2.3.1-gplasync", readConfig(Container.DEFAULT_DXWRAPPERCONFIG, "version", ','))
        assertEquals("2.3.1-gplasync", dxvk())
    }

    @Test fun dxvkAsItCameBecomesAsyncOnce() {
        fun older(k: String, version: String, async: String) = WineLibrary.edit(ctx, k) {
            putExtra("dxwrapperConfig", listOf("version" to version, "async" to async, "asyncCache" to async).fold(getExtra("dxwrapperConfig")) { c, (n, v) -> writeConfig(c, n, v, ',') })
        }
        val b = add(exe(File(storage, "Games/B/b.exe")), "B").key
        val c = add(exe(File(storage, "Games/C/c.exe")), "C").key
        older(key, "2.3.1", "1"); older(b, "2.3.1", "0"); older(c, "1.10.3", "1")
        WineSpeed.asyncOnce(ctx)
        assertEquals(listOf("2.3.1-gplasync", "2.3.1", "1.10.3-async"), listOf(key, b, c).map(::dxvk))
        older(key, "2.3.1", "1")
        WineSpeed.asyncOnce(ctx)
        assertEquals("only once", "2.3.1", dxvk())
        assertNull(WineSpeed.async("version=2.7.1,async=1,asyncCache=1"))
        assertNull(WineSpeed.async(null))
    }

    @Test fun theOverlayNobodyChoseFollowsTheAppOnce() {
        val b = add(exe(File(storage, "Games/B/b.exe")), "B").key
        fun own(k: String, value: String?) = WineLibrary.edit(ctx, k) { putExtra("hudMode", value) }
        fun now(k: String) = WineLibrary.open(ctx, k)!!.getExtra("hudMode")
        own(key, "2"); own(b, "0")
        WineSpeed.overlayOnce(ctx)
        assertEquals(listOf("", "0"), listOf(now(key), now(b)))
        own(key, "2")
        WineSpeed.overlayOnce(ctx)
        assertEquals("only once", "2", now(key))
    }

    @Test fun cross86StandsInFexcoresPlace() {
        assertEquals("FEXCore", (page("page_processor").first { it.key == "emulator" } as Setting.Choice).value)
        choose(page("page_processor"), "emulator", "Cross86")
        assertEquals(listOf("FEXCore", "Cross86-0.1.0"), listOf("emulator", "fexcoreVersion").map(shortcut()::getExtra))
        assertEquals("Cross86", (item("page_processor") as Setting.Page).value)
        assertEquals("Cross86", (page("page_processor").first { it.key == "emulator" } as Setting.Choice).value)
        assertTrue("one version is no choice", page("page_processor").none { it.key == "fexcoreVersion" })
        choose(page("page_processor"), "emulator", "FEXCore")
        assertEquals(DefaultVersion.FEXCORE, shortcut().getExtra("fexcoreVersion"))
        val versions = page("page_processor").first { it.key == "fexcoreVersion" } as Setting.Choice
        assertEquals(listOf(DefaultVersion.FEXCORE), versions.options.map { it.value })
        choose(page("page_processor"), "emulator", "Cross86")
        choose(page("page_processor"), "emulator", "Box64")
        assertEquals(listOf("Box64", DefaultVersion.FEXCORE), listOf("emulator", "fexcoreVersion").map(shortcut()::getExtra))
        assertEquals(listOf("performance", "default", "default", "compat", "strict", "default"),
            listOf(FEXCorePreset.PERFORMANCE, FEXCorePreset.PERFORMANCE_TSO, FEXCorePreset.INTERMEDIATE, FEXCorePreset.COMPATIBILITY, FEXCorePreset.STABILITY, null).map(WineCross86::preset))
    }

    /** One release that gets every new driver, where the others make a release for each. */
    @Test fun rutabagaDriversAreOffered() {
        val url = "https://api.github.com/repos/The412Banner/Nightlies/releases/tags/rutabaga-drivers"
        val asset = { n: String -> JSONObject().put("name", n).put("browser_download_url", "https://example.invalid/$n") }
        val json = JSONObject().put("name", "Rutabaga drivers").put("assets", JSONArray().put(asset("Rutabaga-26.08.28.zip")).put(asset("notes.txt")).put(asset("Rutabaga-26.10.30.zip"))).toString()
        assertTrue(ComponentCatalogCache.isList(json) && ComponentCatalogCache.isList("[]") && !ComponentCatalogCache.isList("{\"message\":\"rate limit\"}") && !ComponentCatalogCache.isList("<html>"))
        val name = "driver_" + Integer.toHexString(url.hashCode())
        ctx.getSharedPreferences("component_catalog_cache", 0).edit().putString(name + "_url", url).putString(name, json).commit()
        val offers = RemoteDriverCatalog.load(ctx, false).filter { "Rutabaga" in it.repository }
        assertEquals(listOf("Rutabaga-26.10.30", "Rutabaga-26.08.28"), offers.map { it.name })
        assertEquals("https://example.invalid/Rutabaga-26.10.30.zip", offers[0].url)
    }
}
