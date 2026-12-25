package dev.nxnative.android

import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Cheat files, volume, added frames and numbers for one game, gifts, games folders and the folder for saves. */
class NxMoreTest : NxTest() {
    private fun settings(g: GameRef) = NxBridge.gameSettings(ctx, g)
    private fun keys(s: List<SettingsSection>) = rows(s).map { it.key }

    // ---- Cheat files ----

    private val cheater = Profile.all().first { it.cheats && it.buildMap().isNotEmpty() }.titleId
    private val build = Profile.of(cheater).buildMap().values.first().getValue("main").take(16).uppercase()

    private fun cheats(name: String, of: String = build, cheat: String = "My cheat") = File(storage, "Download/$name").apply { parentFile!!.mkdirs(); writeText("build $of\n[$cheat]\n04000000 00000010 00000001\n") }
    private fun files(g: GameRef) = page(settings(g), "nx.cheats.files")
    private fun atStart(on: Set<String> = emptySet()) = Cheats.installText(NxCheats.shipped(ctx, cheater, build, File(ownPack(cheater).path)), NxCheats.folder(ctx, cheater), build, on)

    @Test fun ownCheatFilesJoinTheOnesThatComeWithTheApp() {
        val g = ready("Cheater", cheater)
        val shipped = atStart()?.count { it.toggles() } ?: 0
        val add = { f: File -> row<Setting.Task>(files(g), "nx.cheats.add").go(path = f.path) }
        val wrong = add(cheats("other.txt", "1111111111111111"))
        assertFalse(wrong.ok)
        assertTrue(wrong.message, "1111111111111111" in wrong.message)
        assertFalse(add(File(storage, "Download/none.txt").apply { writeText("hello") }).ok)
        assertTrue(add(cheats("mine.txt")).ok)
        assertEquals("1 added", row<Setting.Page>(settings(g), "nx.cheats.files").value)
        assertTrue(texts(files(g)).none { names.containsMatchIn(it) })

        val all = atStart(setOf("My cheat"))!!
        assertEquals(shipped + 1, all.count { it.toggles() })
        assertTrue(all.last { it.toggles() }.imported())
        assertEquals("My cheat\n", File(NxCheats.folder(ctx, cheater), "$build.enabled").readText())

        // out and in again, with the switches
        Prefs.cheats(ctx, cheater, true)
        Prefs.cheatsOn(ctx, cheater, setOf("My cheat"))
        val out = File(storage, "Out").apply { mkdirs() }
        assertTrue(row<Setting.Task>(files(g), "nx.cheats.export").go(path = out.path).ok)
        val gone = row<Setting.Task>(files(g), "nx.cheats.delete.mine.txt").go()
        assertTrue(gone.message, gone.ok)
        assertEquals(shipped, atStart()?.count { it.toggles() } ?: 0)
        Prefs.cheats(ctx, cheater, false)
        Prefs.cheatsOn(ctx, cheater, emptySet())
        val back = row<Setting.Task>(files(g), "nx.cheats.import").go(path = out.listFiles()!!.single().path)
        assertTrue(back.message, back.ok)
        assertEquals("1 added", row<Setting.Page>(settings(g), "nx.cheats.files").value)
        assertTrue(Prefs.cheats(ctx, cheater))
        assertEquals(setOf("My cheat"), Prefs.cheatsOn(ctx, cheater))
    }

    @Test fun cheatFilesWaitForTheGame() {
        val g = ready("Cheater", cheater)
        val task = row<Setting.Task>(files(g), "nx.cheats.add")
        assertTrue(NxLibrary.take(cheater))
        try { assertFalse(task.go(path = cheats("mine.txt").path).ok) } finally { NxLibrary.give(cheater) }
    }

    // ---- What came with Banana Native of December 2026 ----

    /** The app is installed under one of two names, and a prepare job of the other one is not taken over. */
    @Test fun theAppIsNamedAsItIsInstalled() {
        val r = DumpCheck.Result().apply { titleId = one; dump = File(storage, "Games/dump-of-one").apply { mkdirs() }; work = File(storage, "Games/$one-work").apply { mkdirs() }; version = 65536 }
        val job = Job.create(r, File(storage, "Games/pack-of-one"))
        job.save()
        val text = job.file.readText()
        assertEquals(ctx.packageName, org.json.JSONObject(text).getString("app"))
        assertEquals(one, Job.read(job.file).titleId())
        job.file.writeText(text.replace("\"${ctx.packageName}\"", "\"com.ludashi.benchmark\""))
        assertThrows(java.io.IOException::class.java) { Job.read(job.file) }
        assertTrue("no fixed name is left", engineSources().none { "BuildConfig.APPLICATION_ID" in it.readText() })
    }

    private fun engineSources() = listOf("engines/nx/runtime/android/app/src/main/java", "engines/nx/runtime/android/app/src/ondevice/java", "engines/nx/allulator/java")
        .flatMap { File(root(), it).walk().filter { f -> f.extension in setOf("java", "kt") } }

    private fun root() = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }

    @Test fun aGameNobodyHasTestedIsAskedAboutOnce() {
        val id = Profile.all().first { ExperimentalGames.contains(it.titleId) && it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() && !ShaderLibs.requiresPreparation(it.titleId) && it.titleId !in setOf(one, two) }.titleId
        val g = ready("New", id)
        assertEquals("Not tested yet", g.detail)
        val ask = NxBridge.play(ctx, g) as Launch.Ask
        assertTrue(ask.question, "Nobody has tested" in ask.question)
        NxLibrary.tried(ctx, id)
        assertTrue(NxBridge.play(ctx, now(g.key)) is Launch.Start)
        assertFalse(NxLibrary.untried(ctx, EldenResolution.TITLE_ID))   // one that is known to run is never asked about
    }

    @Test fun cheatsAndModsAreForEveryGame() {
        for (p in Profile.all().filter { it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() }.let { listOf(it.first(), it[it.size / 2], it.last()) }) {
            val s = settings(ready(p.titleId, p.titleId))
            row<Setting.Page>(s, "nx.cheats.files")
            row<Setting.Task>(page(s, "nx.mods"), "nx.mod.add")
        }
    }

    @Test fun theConsoleModeIsThisGamesOwn() {
        val id = Profile.all().first { it.consoleChoice() && it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() }.titleId
        val g = ready("Console", id)
        val mode = { row<Setting.Choice>(settings(g), "nx.console") }
        assertEquals("", mode().value)
        for ((value, stored) in listOf("docked" to 1, "handheld" to 0, "" to -1)) {
            mode().set.set(value)
            assertEquals(value, mode().value)
            assertEquals(stored, Prefs.consoleMode(ctx, id))
        }
    }

    @Test fun theMouseHasItsRowsOnlyWhileAFingerIsOne() {
        val id = Profile.all().first { TouchControls.touchMouseGame(it.titleId) && it.buildMap().isNotEmpty() && it.romfsChecks.isEmpty() }.titleId
        val g = ready("Mouse", id)
        val mouse = { keys(settings(g)).filter { it.startsWith("nx.mouse.") } }
        row<Setting.Choice>(settings(g), "nx.touch.input").set.set("0")
        assertEquals(emptyList<String>(), mouse())
        row<Setting.Choice>(settings(g), "nx.touch.input").set.set("1")
        assertEquals(3, mouse().size)
        assertEquals(TouchControls.INPUT_MOUSE, TouchControls.touchInput(ctx, id))
    }

    @Test fun aGameWithItsOwnSizesOffersOnlyWhatGoesTogether() {
        val p = Profile.all().first { it.wtQuality() }
        val g = ready("Table", p.titleId)
        val at = { key: String -> row<Setting.Choice>(settings(g), key) }
        for (quality in listOf("quality", "performance")) {
            at("nx.render.gfx").set.set(quality)
            for (out in at("nx.render.out").options.map { it.value }) {
                at("nx.render.out").set.set(out)
                assertEquals(out, at("nx.render.out").value)
                val parts = rows(settings(g)).firstOrNull { it.key == "nx.render.pct" } as Setting.Choice? ?: continue
                assertTrue("$out ${parts.value}", parts.options.any { it.value == parts.value })
                for (o in parts.options) { at("nx.render.pct").set.set(o.value); assertEquals("$out ${o.value}", out to o.value, at("nx.render.out").value to at("nx.render.pct").value) }
            }
        }
    }

    // ---- One game's own values ----

    @Test fun aGameHasItsOwnVolumeUntilItFollowsTheOthersAgain() {
        val g = ready()
        row<Setting.Range>(NxBridge.settings(ctx), "nx.volume.all").set.set(80)
        val volume = { row<Setting.Range>(settings(g), "nx.volume").value }
        assertEquals(80, volume())
        assertFalse("nx.volume.clear" in keys(settings(g)))
        row<Setting.Range>(settings(g), "nx.volume").set.set(35)
        row<Setting.Range>(NxBridge.settings(ctx), "nx.volume.all").set.set(60)
        assertEquals(35, volume())
        assertEquals("DM_AUDIO_VOLUME=35", AppVolume.envLine(Prefs.volume(ctx, one)))
        assertTrue(row<Setting.Task>(settings(g), "nx.volume.clear").go().ok)
        assertEquals(60, volume())
        assertEquals(Topic.SOUND, settings(g).single { s -> s.items.any { it.key == "nx.volume" } }.topic)
    }

    @Test fun addedFramesCanBeSetForOneGameAlone() {
        if (!BuildConfig.NX_LSFG) return
        val g = ready()
        val all = { page(NxBridge.settings(ctx), "nx.fg") }
        val own = { page(settings(g), "nx.fg") }
        fun env(id: String) = mutableListOf<String>().also { Lsfg.env(ctx, it, id) }
        assertFalse("nx.fg.own" in keys(all()))
        // while it has none of its own, its page changes the setting for all
        row<Setting.Toggle>(own(), "nx.fg.on").set.set(true)
        row<Setting.Choice>(own(), "nx.fg.engine").set.set("zero")
        assertTrue(row<Setting.Toggle>(all(), "nx.fg.on").value)
        row<Setting.Toggle>(own(), "nx.fg.own").set.set(true)
        assertEquals("it starts with what it had", "zero", row<Setting.Choice>(own(), "nx.fg.engine").value)
        row<Setting.Toggle>(all(), "nx.fg.on").set.set(false)
        assertTrue(row<Setting.Toggle>(own(), "nx.fg.on").value)
        assertTrue("DM_LSFG=1" in env(one))
        assertFalse("DM_LSFG=1" in env(two))
        row<Setting.Choice>(own(), "nx.fg.engine").set.set("native")
        assertEquals("zero", row<Setting.Choice>(all(), "nx.fg.engine").value)
        row<Setting.Toggle>(own(), "nx.fg.own").set.set(false)
        assertFalse(row<Setting.Toggle>(own(), "nx.fg.on").value)
        assertFalse("DM_LSFG=1" in env(one))
    }

    @Test fun numbersOverTheGameCanBeSetForOneGameAlone() {
        val g = ready()
        Prefs.overlay(ctx, true)
        row<Setting.Choice>(NxBridge.settings(ctx), "nx.hud").set.set("2")
        assertEquals("", row<Setting.Choice>(settings(g), "nx.hud").value)
        row<Setting.Choice>(settings(g), "nx.hud").set.set("0")
        row<Setting.Choice>(settings(g), "nx.hud.tag").set.set("off")
        assertEquals(listOf(0, 2, 2), listOf(Overlay.style(ctx, one), Overlay.style(ctx, two), Overlay.style(ctx, null)))
        assertEquals(listOf(false, true), listOf(Prefs.showBuildVersion(ctx, one), Prefs.showBuildVersion(ctx, two)))
        row<Setting.Choice>(settings(g), "nx.overlay").set.set("off")
        assertEquals(listOf(false, true), listOf(Prefs.overlay(ctx, one), Prefs.overlay(ctx, two)))
        row<Setting.Choice>(settings(g), "nx.overlay").set.set("")
        row<Setting.Choice>(settings(g), "nx.hud").set.set("")
        assertEquals(2, Overlay.style(ctx, one))
    }

    // ---- Gifts and events ----

    @Test fun giftsComeFromAFileOrAFolder() {
        val g = ready()
        val look = { page(settings(g), "nx.gifts") }
        val from = File(storage, "Event/news").apply { mkdirs(); File(this, "a.bin").writeText("one"); File(this, "b.bin").writeText("two") }.parentFile!!
        val r = row<Setting.Task>(look(), "nx.gifts.folder").go(path = from.path)
        assertTrue(r.message, r.ok)
        val there = { AppStorage.bcat(ctx, one).walkTopDown().filter { it.isFile }.map { it.name }.toSet() }
        assertTrue("${there()}", there().containsAll(listOf("a.bin", "b.bin")))
        assertTrue(row<Setting.Page>(settings(g), "nx.gifts").value.endsWith("files"))
        assertFalse(row<Setting.Task>(look(), "nx.gifts.file").go(path = File(storage, "bad.zip").apply { writeText("no") }.path).ok)
        assertTrue("a bad file leaves what was there", there().contains("a.bin"))
        val task = row<Setting.Task>(look(), "nx.gifts.clear")
        assertTrue(NxLibrary.take(one))
        try { assertFalse(task.go().ok) } finally { NxLibrary.give(one) }
        assertTrue(task.go().ok)
        assertEquals(emptySet<String>(), there())
        assertFalse("nx.gifts.clear" in keys(look()))
        val zipped = row<Setting.Task>(look(), "nx.gifts.file").go(path = zip(File(storage, "event.zip"), from).path)
        assertTrue(zipped.message, zipped.ok)
        assertTrue(there().contains("b.bin"))
    }

    // ---- Games folders ----

    private fun folders() = page(NxBridge.settings(ctx), "nx.folders")
    private fun start() = NxFolders.look(ctx, GamesFolder.Trigger.START, NxFolders.list(ctx)).added

    @Test fun newGamesInAFolderJoinTheLibraryAndRemovedOnesStayOut() {
        val at = File(storage, "Switch games").apply { mkdirs() }
        dump("First", one, at = at)
        val r = row<Setting.Task>(folders(), "nx.folders.add").go(path = at.path)
        assertTrue(r.message, r.ok)
        assertEquals(listOf(one), Game.load(ctx).map { it.titleId })
        assertEquals("nothing is prepared unasked", emptyList<String>(), asked())
        assertEquals(GameStatus.NEEDS_SETUP, games().single().status)

        dump("Deep", two, at = File(at, "More/Other").apply { mkdirs() })
        assertEquals(listOf(title(two)), start())
        assertEquals(emptyList<String>(), start())
        assertNull(NxBridge.remove(ctx, games().single { NxLibrary.of(ctx, it.key)!!.titleId == one }, false))
        assertEquals("a removed game stays out", emptyList<String>(), start())
        assertTrue(row<Setting.Task>(folders(), "nx.folders.look").go().ok)
        assertEquals(setOf(one, two), Game.load(ctx).map { it.titleId }.toSet())

        assertTrue(row<Setting.Task>(folders(), "nx.folder." + NxFolders.list(ctx).single()).go().ok)
        assertEquals(emptyList<String>(), NxFolders.list(ctx))
        assertEquals(2, games().size)
    }

    @Test fun theWholeStorageIsNoGamesFolder() {
        assertFalse(row<Setting.Task>(folders(), "nx.folders.add").go(path = storage.path).ok)
        assertEquals(emptyList<String>(), NxFolders.list(ctx))
    }

    // ---- The folder for saves ----

    private fun save(id: String, name: String, uid: String = Users.FIRST) = File(Users.saveDir(Folders.save(ctx, Game.load(ctx).single { it.titleId == id }), uid), name)
    private fun put(f: File, text: String) = f.apply { parentFile!!.mkdirs(); writeText(text) }
    private fun app() = rows(NxBridge.settings(ctx)).associateBy { it.key }
    private fun Setting?.run(path: String? = null) = (this as Setting.Task).go(path = path)

    @Test fun savesAreCopiedToAFolderAndBackAndNothingIsLost() {
        ready()
        ready("Two", two)
        val old = put(save(one, "slot0"), "first")
        val sam = Users.list(ctx)[0].uid
        assertEquals(Users.FIRST, sam)
        val mine = File(storage, "My saves").apply { mkdirs() }
        // the second game has a save in the folder already, from another phone
        put(File(mine, "$two/slot9"), "from before")
        put(save(two, "slot0"), "new here")

        val r = app()["nx.saves.folder"].run(mine.path)
        assertTrue(r.message, r.ok)
        assertTrue(r.message, title(two) in r.message)
        assertEquals(mine.path, Prefs.savesRoot(ctx))
        assertEquals("first", File(mine, "$one/slot0").readText())
        assertEquals(File(mine, "$one/slot0").canonicalPath, save(one, "slot0").canonicalPath)
        assertEquals("from before", save(two, "slot9").readText())
        assertFalse("the other one is not mixed in", save(two, "slot0").exists())
        assertEquals("the old place is kept", "first", old.readText())

        // played on in the folder, then back: the newer save goes on, and the older one is backed up
        assertTrue(save(one, "slot0").delete())
        put(save(one, "slot1"), "later")
        val b = app()["nx.saves.own"].run()
        assertTrue(b.message, b.ok)
        assertNull(Prefs.savesRoot(ctx))
        assertEquals("later", File(AppStorage.save(ctx, one), "slot1").readText())
        assertFalse(old.exists())
        assertEquals("later", File(mine, "$one/slot1").readText())
        val kept = NxSaves.backups(ctx, Game.load(ctx).single { it.titleId == one })
        assertEquals("first", kept.single().dir.walk().single { it.name == "slot0" }.readText())
        assertFalse("nx.saves.own" in app())
    }

    @Test fun theSavesStayWhereTheyAreWhileAGameRunsOrTheFolderIsWrong() {
        ready()
        put(save(one, "slot0"), "first")
        val mine = File(storage, "My saves").apply { mkdirs() }
        playing(true)
        assertFalse(app()["nx.saves.folder"].run(mine.path).ok)
        playing(false)
        assertFalse(app()["nx.saves.folder"].run(File(folder, "One").path).ok)
        assertNull(Prefs.savesRoot(ctx))
        assertEquals(emptyList<String>(), mine.list()!!.toList())
    }
}
