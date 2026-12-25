package dev.nxnative.android

import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.GpuDrivers
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import com.allulator.core.Topic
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
    /** Every game there is, ready to play. All at once: adding one looks at each that is there */
    private fun everyGame() = Game.save(ctx, Profile.all().map { p ->
        val d = dump("game ${p.titleId}", p.titleId)
        Game(p.titleId, p.name, d.path, pack(ownPack(p.titleId), d, p.titleId, shaders = true).path)
    })

    @Test fun everyGamesRowsKeepWhatIsSet() {
        everyGame()
        val games = games()
        assertEquals(Profile.all().size, games.size)
        val seen = HashSet<String>()
        for (g in games) roundTrips(seen) { NxBridge.gameSettings(ctx, g) }
    }

    @Test fun theCommonRowsKeepWhatIsSet() {
        roundTrips { NxBridge.settings(ctx) }
    }

    @Test fun theTextNamesNoEngineAndIsPlain() {
        everyGame()
        val said = games().flatMap { texts(NxBridge.gameSettings(ctx, it)) } + texts(NxBridge.settings(ctx))
        val games = Profile.all().map { it.name }.sortedByDescending { it.length }   // one is called "... Expansion Pack"
        val bad = said.distinct().filter { names.containsMatchIn(it) && names.containsMatchIn(games.fold(it) { text, name -> text.replace(name, "") }) }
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
        assertTrue(look(ready(shaders = false).key).containsAll(listOf("Check prepared data", "Make all shaders now")))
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
        // one row for the numbers on the page: the one for every game. Who had set it apart for the Switch keeps that, and can go back
        val numbers = { rows(NxBridge.settings(ctx)).filter { it.key == "nx.overlay" } }
        assertEquals(0, numbers().size)
        Prefs.overlay(ctx, true)
        assertEquals("on", (numbers().single() as Setting.Choice).value)
        row<Setting.Choice>(NxBridge.settings(ctx), "nx.overlay").set.set("")
        assertFalse(Prefs.overlay(ctx))
        assertEquals(0, numbers().size)
    }

    @Test fun resettingAGameBringsItsDefaultsBackAndKeepsTheRest() {
        val g = ready()
        val read = { NxBridge.gameSettings(ctx, g) }
        val before = row<Setting.Choice>(read(), "nx.cap").value
        row<Setting.Choice>(read(), "nx.cap").run { set.set(options.last().value) }
        row<Setting.Toggle>(read(), "nx.ram").set.set(true)
        row<Setting.Choice>(read(), "nx.lang").run { set.set(options.last().value) }
        Prefs.modOff(ctx, one, "A mod", true)
        assertTrue(row<Setting.Task>(read(), "nx.reset").go().ok)
        assertEquals(before, row<Setting.Choice>(read(), "nx.cap").value)
        assertFalse(row<Setting.Toggle>(read(), "nx.ram").value)
        assertEquals("", row<Setting.Choice>(read(), "nx.lang").value)
        assertTrue("A mod" in Prefs.modsOff(ctx, one))
    }

    @Test fun addedFramesAreMadeByTheOneThatIsPicked() {
        if (!BuildConfig.NX_LSFG) return
        val read = { page(NxBridge.settings(ctx), "nx.fg") }
        val engine = { row<Setting.Choice>(read(), "nx.fg.engine") }
        row<Setting.Toggle>(read(), "nx.fg.on").set.set(true)
        for ((pick, menu, zero) in listOf(Triple("native", "mv", 0), Triple("zero", "lsfg", 1), Triple("lsfg", "lsfg", 0), Triple("native", "mv", 0))) {
            engine().set.set(pick)
            assertEquals(pick, engine().value)
            val env = mutableListOf<String>().also { Lsfg.env(ctx, it, one) }
            assertTrue("$pick: $env", env.containsAll(listOf("DM_LSFG=1", "DM_FG_MENU=$menu", "DM_ZEROFG=$zero")))
        }
        assertEquals("On", row<Setting.Page>(NxBridge.settings(ctx), "nx.fg").value)
    }

    // ---- Keep the phone cooler (Elden Ring) ----

    private val elden = EldenResolution.TITLE_ID
    private fun cool(g: GameRef) = row<Setting.Toggle>(NxBridge.gameSettings(ctx, g), "nx.er.cool")
    /** The resolution, the 3D resolution, and the limit when the game has one of its own */
    private fun eldenValues() = EldenResolution.values().map { it.choices[Prefs.resChoice(ctx, elden, it)] } +
        if (Prefs.ownFpsCap(ctx, elden)) "${Prefs.paceCap(ctx, elden)}" else "none"
    private val eldenDefaults = listOf("720", "", "none")
    private fun eldenSet(output: String, scene: String, limit: Int?) {
        Prefs.resChoice(ctx, elden, EldenResolution.OUTPUT, EldenResolution.OUTPUT.index(output))
        Prefs.resChoice(ctx, elden, EldenResolution.SCENE, EldenResolution.SCENE.index(scene))
        Prefs.fpsCap(ctx, elden, limit)
    }

    @Test fun coolerSetsTheThreeValuesAndBringsTheOldOnesBack() {
        val g = ready("Elden", elden)
        for (before in listOf(Triple("1080", "", 60), Triple("720", "", null), Triple("900", "87.5", 40), Triple("720", "75", 60), Triple("1080", "50", 20))) {
            eldenSet(before.first, before.second, before.third)
            val was = eldenValues()
            assertFalse("$was", cool(g).value)
            cool(g).set.set(true)
            assertTrue("$was", cool(g).value)
            // never up: a lower 3D resolution or limit stays
            assertEquals(listOf("720", if (before.second == "50") "50" else "62.5", when (before.third) { 20 -> "20"; null -> "none"; else -> "30" }), eldenValues())
            assertTrue("$was", Prefs.effectivePaceCap(ctx, elden) in 20..30)
            cool(g).set.set(false)
            assertFalse("$was", cool(g).value)
            assertEquals(was, eldenValues())
        }
    }

    @Test fun coolerSaysWhatTheValuesAddUpTo() {
        val g = ready("Elden", elden)
        eldenSet("720", "62.5", 30)   // by hand
        assertTrue(cool(g).value)
        cool(g).set.set(false)
        assertEquals(eldenDefaults, eldenValues())
        cool(g).set.set(true)
        row<Setting.Choice>(NxBridge.gameSettings(ctx, g), "nx.er.output").set.set("0")
        assertFalse(cool(g).value)
        assertEquals("1080", eldenValues()[0])
    }

    /** What the big games start with, and that each value can be raised again */
    @Test fun eldenRingStartsCoolAndCanBeRaised() {
        val g = ready("Elden", elden)
        val read = { NxBridge.gameSettings(ctx, g) }
        assertEquals(eldenDefaults, eldenValues())
        assertFalse("the 3D part is still the game's own", cool(g).value)
        assertEquals("1280 × 720 · default", row<Setting.Choice>(read(), "nx.er.output").run { options.single { it.value == value }.label })
        assertFalse(row<Setting.Toggle>(read(), "nx.er.60").value)
        assertEquals(30, Prefs.effectivePaceCap(ctx, elden))
        assertTrue(row<Setting.Choice>(read(), "nx.cap").options.first().label.contains("30 fps"))
        assertTrue(row<Setting.Toggle>(read(), "nx.gpuup").value)
        // aiming for 60 is one switch, the limit follows it
        row<Setting.Toggle>(read(), "nx.er.60").set.set(true)
        assertEquals(0, Prefs.effectivePaceCap(ctx, elden))
        row<Setting.Toggle>(read(), "nx.er.60").set.set(false)
        row<Setting.Choice>(read(), "nx.cap").set.set("0")
        assertEquals("a limit of one's own wins", 0, Prefs.effectivePaceCap(ctx, elden))
        // the cooler switch lets the clock go down, unless the GPU was told to stay awake
        cool(g).set.set(true)
        assertFalse(row<Setting.Toggle>(read(), "nx.gpuup").value)
        row<Setting.Toggle>(read(), "nx.gpuup").set.set(true)
        assertTrue(row<Setting.Toggle>(read(), "nx.gpuup").value && cool(g).value)
    }

    @Test fun bigGamesStartSmallAndTheOthersAsBefore() {
        val big = Profile.all().filter { NxHeavy.`is`(it.titleId) }
        assertTrue("${big.size}", big.size >= 40)
        println(big.joinToString("\n") { "BIG ${it.titleId} ${it.name} | starts ${Prefs.defaultWindow(ctx, it.titleId)} | ${Prefs.startLimit(ctx, it.titleId)} fps limit | ram ${NxHeavy.memory(ctx, it.titleId)} | presets ${it.presets.isNotEmpty()} render ${it.renderCfg()} res ${it.hasResolution()}" })
        for (p in big) {
            val window = Prefs.defaultWindow(ctx, p.titleId)
            val offered = p.hasResolution() && p.presets.isEmpty() && !p.renderCfg() && p.sceneWindows() == null && NxHeavy.WINDOW in p.windowChoices(Prefs.WINDOWS)
            if (offered) assertEquals(p.name, NxHeavy.WINDOW, window)
            assertTrue(p.name, NxHeavy.fps(p.titleId) in listOf(0, 30))
        }
        assertTrue(big.count { Prefs.defaultWindow(ctx, it.titleId) == NxHeavy.WINDOW } >= 6)
        for (p in Profile.all().filter { !NxHeavy.`is`(it.titleId) }) {
            assertNull(p.name, NxHeavy.window(p.titleId, p, Prefs.WINDOWS))
            assertEquals(p.name, 0, NxHeavy.memory(ctx, p.titleId))
            assertEquals(p.name, 0, NxHeavy.fps(p.titleId))
        }
        // a size for every game, and one for this game, both win
        val kart = "0400C3F00006E000"
        Prefs.of(ctx).edit().putString("window", "1920x1080").commit()
        assertEquals("1920x1080", Prefs.defaultWindow(ctx, kart))
        Prefs.of(ctx).edit().remove("window").commit()
        Prefs.gameWindow(ctx, kart, "2560x1440")
        assertEquals("2560x1440", Prefs.gameWindow(ctx, kart))
    }

    @Test fun gamesThatRanOutOfMemoryStartWithLess() {
        val ocarina = "0400486024DEC000"
        assertEquals(2, Prefs.ramSaverLevel(ctx, ocarina))
        assertFalse(Prefs.ownRamSaver(ctx, ocarina))
        assertEquals(listOf("DM_MEM_FILEBACK=1", "DM_MEM_FILEBACK_KINDS=shader,texture", "DM_VK_RAM_SAVER=2", "DM_VK_TEX_SOFT_LEVELS=1"), NxHeavy.memoryEnv(2, false, 20L shl 30))
        assertEquals("DM_MEM_FILEBACK_KINDS=shader", NxHeavy.memoryEnv(2, false, 1L shl 30)[1])
        assertEquals(listOf("DM_MEM_FILEBACK=1", "DM_MEM_FILEBACK_KINDS=shader,texture", "DM_VK_RAM_SAVER=2"), NxHeavy.memoryEnv(2, true, 1L shl 30))
        assertTrue(NxHeavy.memoryEnv(0, false, 1L shl 40).isEmpty())
        Prefs.ramSaverStrong(ctx, ocarina, false)
        assertEquals(1, Prefs.ramSaverLevel(ctx, ocarina))
        Prefs.ramSaver(ctx, ocarina, false)
        assertEquals("off stays off", 0, Prefs.ramSaverLevel(ctx, ocarina))
        // any big game on a phone with 12 GB
        assertEquals(0, Prefs.ramSaverLevel(ctx, elden))
        org.robolectric.Shadows.shadowOf(ctx.getSystemService(android.app.ActivityManager::class.java)).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply { totalMem = 11L shl 30 })
        assertEquals(1, Prefs.ramSaverLevel(ctx, elden))
    }

    @Test fun aResetForgetsWhatWasBeforeCooler() {
        val g = ready("Elden", elden)
        eldenSet("900", "87.5", 40)
        cool(g).set.set(true)
        assertTrue(row<Setting.Task>(NxBridge.gameSettings(ctx, g), "nx.reset").go().ok)
        assertEquals(eldenDefaults, eldenValues())
        eldenSet("720", "62.5", 30)
        cool(g).set.set(false)
        assertEquals(eldenDefaults, eldenValues())
    }

    @Test fun onlyEldenRingHasTheCoolerRow() {
        assertFalse(rows(NxBridge.gameSettings(ctx, ready())).any { it.key == "nx.er.cool" })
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

    private fun save(id: String = one, uid: String = Users.FIRST, text: String = "now") =
        File(Users.saveDir(AppStorage.save(ctx, id), uid), "slot0").apply { parentFile!!.mkdirs(); writeText(text) }

    private fun saves(g: GameRef): List<Setting> {
        NxSearch.forget()
        return rows(page(NxBridge.gameSettings(ctx, g), "nx.save.search"))
    }
    private fun found(rows: List<Setting>) = rows.filter { it.key.startsWith("nx.save.found.") }

    @Test fun copiesOfAGamesSaveAreFoundAndUsed() {
        val g = ready()
        val slot = save()
        val name = title(one)
        fun copy(path: String, text: String = path) = File(storage, "$path/slot0").apply { parentFile!!.mkdirs(); writeText(text) }.parentFile!!
        val right = listOf(copy("Switch/user/save/0000000000000000/$one"), copy("JKSV/$name/Before the end"), copy("Switch/Checkpoint/saves/0x$one $name/20260101"))
        // the same title elsewhere, the next part of the game, another game, a change to the game, a photo album
        copy("Documents/$name")
        copy("JKSV/$name 2/x")
        copy("JKSV/Something Else/x")
        copy("Mods/switch save fix/$one/romfs")
        copy("Pictures/$one")
        val zipped = zip(File(storage, "Download/$one.zip"), File(storage, "Switch/user/save"), "save/")
        zip(File(storage, "Download/holiday.zip"), File(storage, "Pictures"))
        File(storage, "Download/$one save.zip").writeText("not a zip")
        val rows = saves(g)
        assertEquals((right + zipped).map { "nx.save.found." + it.path }.toSet(), found(rows).map { it.key }.toSet())
        assertTrue(rows.none { it.key == "nx.save.search.none" })
        assertTrue(row<Setting.Info>(page(NxBridge.gameSettings(ctx, g), "nx.save.search"), "nx.save.now").note.contains("1 file"))

        val task = found(rows).first { it.key.endsWith("Before the end") } as Setting.Task
        assertTrue(task.danger && task.confirm!!.contains("backed up first"))
        assertTrue(slot.delete())
        File(slot.parentFile, "slot1").writeText("now")
        val r = task.go()
        assertTrue(r.message, r.ok)
        assertEquals("JKSV/$name/Before the end", slot.readText())
        val kept = NxSaves.backups(ctx, NxLibrary.of(ctx, g.key)!!)
        assertEquals("now", kept.single().dir.walk().single { it.name == "slot1" }.readText())
        assertTrue(slot.delete())
        assertTrue((found(saves(g)).first { it.key.endsWith(".zip") } as Setting.Task).go().ok)
        assertTrue(slot.isFile)
    }

    @Test fun aSaveIsNotReplacedWhenItCannotBeBackedUp() {
        val g = ready()
        val slot = save()
        File(storage, "JKSV/${title(one)}/x/slot0").apply { parentFile!!.mkdirs(); writeText("other") }
        val task = found(saves(g)).single() as Setting.Task
        val backups = SaveUi.appBackups(ctx, NxLibrary.of(ctx, g.key)!!)
        for (d in listOf(backups, SaveUi.backups(NxLibrary.of(ctx, g.key)!!))) { d.deleteRecursively(); d.parentFile!!.mkdirs(); d.writeText("in the way") }
        assertFalse(task.go().ok)
        assertEquals("now", slot.readText())
    }

    @Test fun noOtherSaveIsSaidPlainly() {
        val g = ready()
        assertTrue(saves(g).any { it.key == "nx.save.search.none" })
        ShadowFiles.allowed = false
        assertEquals("The phone was not searched", saves(g).single { it.key == "nx.save.search.none" }.title)
    }

    // ---- Players ----

    private fun player(name: String) = row<Setting.Task>(page(NxBridge.settings(ctx), "nx.players"), "nx.players.add").go(name)

    @Test fun playersAreAddedRenamedChosenAndDeleted() {
        val g = ready()
        val mine = save(text = "mine")
        val players = { page(NxBridge.settings(ctx), "nx.players") }
        assertTrue(rows(players()).none { it.key == "nx.players.start" })
        assertFalse(player("  ").ok)
        assertTrue(player("Sam").ok)
        assertFalse("a second player with the same name", player("sam").ok)
        val sam = Users.list(ctx).single { it.name == "Sam" }.uid
        assertEquals("Save", row<Setting.Info>(NxBridge.gameSettings(ctx, g), "nx.save.where").title.substringBefore(" of"))
        row<Setting.Choice>(players(), "nx.players.start").set.set(sam)
        assertTrue(row<Setting.Info>(NxBridge.gameSettings(ctx, g), "nx.save.where").title.endsWith("Sam"))

        // everything about saves is about the chosen player's
        val theirs = save(uid = sam, text = "theirs")
        assertTrue(row<Setting.Task>(NxBridge.gameSettings(ctx, g), "nx.save.backup").go().ok)
        assertTrue(theirs.delete())
        val restore = all(NxBridge.gameSettings(ctx, g)).values.filterIsInstance<Setting.Task>().first { it.key.startsWith("nx.save.restore") }
        assertTrue(restore.note, restore.note.startsWith("Save of Sam."))
        assertTrue(restore.go().ok)
        assertEquals("theirs", theirs.readText())
        assertEquals("mine", mine.readText())

        val one = { page(players(), "nx.player.$sam") }
        assertTrue(row<Setting.Task>(one(), "nx.player.rename").go("Alex").ok)
        assertEquals("Alex", row<Setting.Page>(NxBridge.settings(ctx), "nx.players").value)
        playing(true)
        assertTrue(rows(players()).none { it is Setting.Task || it is Setting.Choice })
        assertTrue(rows(one()).none { it is Setting.Task })
        playing(false)
        val delete = row<Setting.Task>(one(), "nx.player.delete")
        assertTrue(delete.confirm!!, delete.confirm!!.contains("saves stay on the phone"))
        playing(true)
        assertFalse(delete.go().ok)
        playing(false)
        assertTrue(delete.go().ok)
        assertEquals(listOf(Users.FIRST), Users.list(ctx).map { it.uid })
        assertTrue(theirs.isFile)
        assertTrue(rows(page(players(), "nx.player.${Users.FIRST}")).none { it.key == "nx.player.delete" })
    }

    // ---- Shaders ----

    private fun shaders(g: GameRef): List<Setting> {
        NxSearch.forget()
        NxLibrary.forgetAll()
        return rows(page(NxBridge.gameSettings(ctx, g), "nx.shaders.ready"))
    }
    private fun hits(g: GameRef) = shaders(g).filter { it.key.startsWith("nx.shaders.found.") }.associateBy { it.title }

    @Test fun shaderFilesThatFitAreOfferedAndTheOthersExplained() {
        val g = ready(shaders = false)
        assertEquals("Made while playing", row<Setting.Page>(NxBridge.gameSettings(ctx, g), "nx.shaders.ready").value)
        val d = File(storage, "Download")
        library(File(d, "right.lib"), one)
        library(File(d, "older.lib"), one, chain = OLD, abi = BuildConfig.NX_DMSH_VK_ABI_COMPAT.substringBefore(' '))
        library(File(d, "too old.lib"), one, chain = OLD, abi = "ffffffffffff")
        library(File(d, "tables.lib"), one, inputs = "abcabcabcabc")
        library(File(d, "empty.lib"), one, entries = 0)
        library(File(d, "cut.lib"), one, entries = 9000, cut = true)
        library(File(d, "other game.lib"), two)
        File(d, "windows.lib").writeBytes(ByteArray(500))
        val h = hits(g)
        assertEquals(setOf("right.lib", "older.lib", "too old.lib", "tables.lib", "empty.lib", "cut.lib"), h.keys)
        assertEquals(setOf("right.lib", "older.lib"), h.filterValues { it is Setting.Task }.keys)
        for (n in listOf("too old.lib", "tables.lib")) assertTrue(h[n]!!.note, h[n]!!.note.contains("another version of Allulator"))
        for (n in listOf("empty.lib", "cut.lib")) assertTrue(h[n]!!.note, h[n]!!.note.contains("damaged"))
        assertTrue(shaders(g).single { it.key == "nx.shaders.others" }.note.startsWith("1 file"))
        val r = (h["right.lib"] as Setting.Task).go()
        assertTrue(r.message, r.ok)
        assertEquals("All ready", row<Setting.Page>(NxBridge.gameSettings(ctx, g).also { NxLibrary.forgetAll() }, "nx.shaders.ready").value)
        assertTrue(hits(g).values.none { it is Setting.Task })
        assertTrue(shaders(g).none { it.title == "Make all shaders now" })
    }

    @Test fun aGameWithNoShadersAtAllIsNotCalledReadyWhileTheyAreMade() {
        val g = ready(shaders = false)
        assertEquals(GameStatus.READY, now(g.key).status)
        assertTrue(now(g.key).detail, now(g.key).detail.startsWith("Black at first"))
        assertTrue((shaders(g).single { it.title == "Make all shaders now" } as Setting.Task).go().ok)
        inPlace(asked().single())
        preparing(true)
        assertEquals(GameStatus.BUSY, now(g.key).status)
        library(File(ownPack(one), "shaders/v-$OLD/dmsh_vk.lib"), one, chain = OLD)   // with older ones it can be played meanwhile
        NxLibrary.forgetAll()
        assertEquals(GameStatus.READY, now(g.key).status)
    }

    @Test fun shadersMadeByBananaNativeAreUsed() {
        val g = ready(shaders = false)
        library(File(ownPack(one), "shaders/v-35ab6d63d120/dmsh_vk.lib"), one, chain = "35ab6d63d120", abi = "2059ca1e9d54", inputs = "d8446140ca21")
        assertEquals("Most are ready", row<Setting.Page>(NxBridge.gameSettings(ctx, g).also { NxLibrary.forgetAll() }, "nx.shaders.ready").value)
        games()   // the shaders that are new since then are asked for by themselves
        asked().forEach { inPlace(it) }
        assertEquals(GameStatus.READY, now(g.key).status)
        val file = library(File(storage, "Download/banana.lib"), one, chain = "35ab6d63d120", abi = "2059ca1e9d54", inputs = "d8446140ca21")
        assertTrue(hits(g)[file.name] is Setting.Task)
    }

    @Test fun preparedDataThatFitsIsFoundAndUsed() {
        val d = dump("One", one)
        NxLibrary.put(ctx, Game(one, title(one), d.path, ownPack(one).path), null)
        val g = games().single()
        assertEquals("None", row<Setting.Page>(NxBridge.gameSettings(ctx, g), "nx.shaders.ready").value)
        fun data(name: String, dump: File, id: String) = pack(File(storage, "Data/$name"), dump, id).also { library(File(it, "shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}/dmsh_vk.lib"), id) }
        val right = data("right", d, one)
        zip(File(storage, "Download/right.zip"), right, "$one/")
        zip(File(storage, "Download/top.zip"), right)
        data("version", dump("Changed", one, known = false, at = File(storage, "Elsewhere")), one)
        data("half", d, one).run { File(this, "main.android.key").delete() }
        pack(File(storage, "Data/no shaders"), d, one)
        data("other game", dump("Two", two), two)
        File(storage, "Download/broken.zip").writeText("PK")
        val h = hits(g)
        assertEquals(setOf("right", "right.zip", "top.zip", "version", "half", "no shaders"), h.keys)
        assertEquals(setOf("right", "right.zip", "top.zip"), h.filterValues { it is Setting.Task }.keys)
        assertTrue(h["version"]!!.note, h["version"]!!.note.endsWith("another version of the game."))
        assertTrue(h["half"]!!.note, h["half"]!!.note.endsWith("not complete."))
        val r = (h["right.zip"] as Setting.Task).go()
        assertTrue(r.message, r.ok)
        assertTrue(File(ownPack(one), "shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}/dmsh_vk.lib").isFile)
        assertTrue(File(right, "pack.tsv").isFile)
        assertFalse(File(ctx.cacheDir, "look").exists())
    }

    // ---- Controller buttons ----

    @Test fun everyChoiceTellsTheEngineWhatItsTextSays() {
        // what nx's own three did, they still do
        assertEquals(emptyList<String>(), PadButtons.env(0))
        assertEquals(listOf("DM_XBOX_LABELS=1"), PadButtons.env(1))
        assertEquals(listOf("DM_XBOX_LABELS=1", "DM_PAD_LABELLED=2"), PadButtons.env(2))
        assertEquals(listOf("DM_PAD_LABELLED=1"), PadButtons.env(PadButtons.LETTERS))
        assertEquals(listOf(0, 0, 2, 1), (0..3).map { PadButtons.labelled(it) })
        assertEquals("env DM_PAD_LABELLED=1\nenv DM_PAD_MAP=\n", PadButtons.live(PadButtons.LETTERS, ""))
        assertEquals("env DM_PAD_LABELLED=0\nenv DM_PAD_MAP=BUTTON_A=X\n", PadButtons.live(PadButtons.PLACES, "BUTTON_A=X"))

        // Android's names are an Xbox pad's letters: by letter each presses its own, by place the right one (B) is A
        val pressed = { v: Int -> PadMap.defaults(PadButtons.labelled(v)).target.take(4).joinToString("") { PadMap.SWITCH[it] } }
        assertEquals("ABXY", pressed(PadButtons.LETTERS))
        assertEquals("BAYX", pressed(PadButtons.PLACES))
        assertEquals("BAYX", pressed(PadButtons.PLACES_REDRAWN))
        assertEquals("ABYX", pressed(PadButtons.LETTERS_AB))
        assertEquals((0 until PadButtons.ORDER.size).toList(), PadButtons.ORDER.sorted())
        assertEquals(PadButtons.ORDER.size, Prefs.XBOX_NAMES.size)
        for (v in PadButtons.ORDER) assertTrue(Prefs.xboxLabel(v).isNotEmpty())
    }

    @Test fun controllerButtonsComeFirstAndAnOldChoiceStays() {
        val g = ready()
        val controls = { s: List<SettingsSection> -> s.first { it.topic == Topic.CONTROLS }.items.first() as Setting.Choice }
        Prefs.of(ctx).edit().putInt("xbox_buttons", 2).commit()
        val all = controls(NxBridge.settings(ctx))
        val own = controls(NxBridge.gameSettings(ctx, g))
        assertEquals(listOf("Controller buttons", "Controller buttons"), listOf(all.title, own.title))
        assertEquals(listOf("Nintendo places", "Xbox letters"), all.options.take(2).map { it.label })
        assertEquals("Xbox letters for A and B only", all.label)
        assertEquals("Same as Allulator's setting (Xbox letters for A and B only)", own.label)
        assertEquals(2, Prefs.xboxButtons(ctx, one))
        own.set.set(PadButtons.LETTERS.toString())
        assertEquals(PadButtons.LETTERS, Prefs.xboxButtons(ctx, one))
        assertEquals(2, Prefs.xboxButtons(ctx))
        controls(NxBridge.gameSettings(ctx, g)).set.set("")
        assertFalse(Prefs.ownXboxButtons(ctx, one))
    }

    @Test fun aButtonMapIsNamedAndCleared() {
        val g = ready()
        val game = { NxBridge.gameSettings(ctx, g) }
        assertTrue(rows(game() + NxBridge.settings(ctx)).none { it.key.startsWith("nx.padmap.clear") })
        Prefs.padMapDefault(ctx, "BUTTON_A=X")
        assertTrue(row<Setting.Choice>(game(), "nx.xbox").note.contains("Your own button map is in use"))
        assertTrue(row<Setting.Choice>(NxBridge.settings(ctx), "nx.xbox.all").note.contains("Your own button map is in use"))
        assertTrue(row<Setting.Task>(game(), "nx.padmap.clear").go().ok)
        assertEquals("", Prefs.padMap(ctx, one))
        assertEquals("BUTTON_A=X", Prefs.padMap(ctx))
        assertTrue(row<Setting.Task>(NxBridge.settings(ctx), "nx.padmap.clear.all").go().ok)
        Prefs.padMap(ctx, one, "BUTTON_A=Y")
        assertTrue(row<Setting.Task>(game(), "nx.padmap.clear").go().ok)
        assertFalse(Prefs.ownPadMap(ctx, one))
        assertFalse(row<Setting.Choice>(game(), "nx.xbox").note.contains("button map"))
    }

    @Test fun anXboxControllerIsKnownByItsMakerOrName() {
        assertTrue(PadButtons.xbox(0x045e, "Wireless Controller"))
        assertTrue(PadButtons.xbox(0, "Generic X-Box pad"))
        assertTrue(PadButtons.xbox(0x1234, "Xbox Wireless Controller"))
        assertFalse(PadButtons.xbox(0x057e, "Pro Controller"))
        assertFalse(PadButtons.xbox(0x054c, null))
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
