package com.allulator.shell

import android.app.Application
import android.app.GameManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasScrollAction
import com.allulator.core.AiFiles
import com.allulator.core.EngineId
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Preparing
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SharedDefaults
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.shell.art.Http
import com.allulator.shell.settings.driverFolder
import com.allulator.shell.settings.losslessRow
import com.allulator.shell.settings.topicPage
import com.allulator.shell.start.AGREEMENT_VERSION
import com.allulator.shell.art.ArtKind
import com.allulator.shell.art.ArtStore
import com.allulator.shell.start.SetupState
import java.io.File
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The app as a person uses it, with engines that keep their games in memory. */
class AppTest : ScreenTest() {
    @get:Rule val tmp = TemporaryFolder()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val now = Executor { it.run() }
    private val win = FakeEngine(EngineId.WINDOWS, ".exe", "Hollow Harbor")
    private val mac = FakeEngine(EngineId.MACOS, ".dmg", "Glass Garden")
    private var access = true
    private var refused = false
    private val asked = mutableListOf<String>()

    private fun start(agreed: Boolean = true, http: Http = Http { url, _ -> asked += url; error("no network") }): Model {
        if (agreed) AppPrefs(app).agreement = AGREEMENT_VERSION
        val model = Model(app, listOf(win, mac), About("0.2.0", "https://example.com/source", listOf(LegalText("Wine", "LGPL 2.1", "wine.txt"))), Workers(now) { now }, http) { access }
        model.activity = compose.activity
        model.prepare()
        compose.setContent { AllulatorUi(model) { refused = true } }
        compose.waitForIdle()
        return model
    }

    private fun tap(text: String) { compose.onNodeWithText(text).performClick(); compose.waitForIdle() }

    @Test fun nothingRunsBeforeTheAgreement() {
        val model = start(agreed = false)
        compose.onNodeWithText("Your own games only").assertIsDisplayed()
        compose.onNodeWithText("Agree and continue").assertIsNotEnabled()
        picture("agreement")
        tap("I don't agree")
        assertTrue(refused)
        assertEquals(emptyList<String>(), win.log)
        tap("I have read this. I will only add original games that I own, from official sources.")
        tap("Agree and continue")
        assertEquals(AGREEMENT_VERSION, AppPrefs(app).agreement)
        assertEquals(SetupState.Done, model.setup)
        compose.onNodeWithContentDescription("Hollow Harbor").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "ar-w411dp-h914dp-xxhdpi") fun theAgreementIsInArabic() {
        start(agreed = false)
        compose.onNodeWithText("ألعابك أنت فقط").assertIsDisplayed()
        picture("agreement_ar")
    }

    @Test fun setupAsksForAccessThenPreparesOnce() {
        access = false
        win.ready = false
        win.setupError = "There is not enough free space. 4 GB are needed."
        val model = start()
        compose.onNodeWithText("Allow access").assertIsDisplayed()
        picture("setup_access")
        access = true
        model.prepare()
        compose.waitForIdle()
        compose.onNodeWithText("Try again").assertIsDisplayed()
        picture("setup_failed")
        win.setupError = null
        tap("Try again")
        assertEquals(listOf("setUp", "setUp", "started"), win.log)
        assertEquals(listOf("started"), mac.log)   // it needed no setup
        compose.onNodeWithContentDescription("Glass Garden").assertIsDisplayed()
    }

    @Test fun oneLibraryAndNoPlatforms() {
        start()
        compose.onNodeWithContentDescription("Hollow Harbor").performClick()
        compose.onNodeWithContentDescription("Glass Garden").performClick()
        compose.waitForIdle()
        assertEquals("start Hollow Harbor", win.log.last())
        assertEquals("start Glass Garden", mac.log.last())
        // each game says where it comes from, under its cover, and nothing sorts them by it
        compose.onNodeWithText("Windows").assertIsDisplayed()
        compose.onNodeWithText("Mac").assertIsDisplayed()
        for (word in listOf("Windows", "Mac", "Switch")) compose.onAllNodes(hasText(word, substring = true) and hasClickAction()).fetchSemanticsNodes().let { assertEquals(word, 0, it.size) }
        for (word in listOf("macOS", "Winlator", "Machlator")) compose.onAllNodesWithText(word, substring = true).fetchSemanticsNodes().let { assertEquals(word, 0, it.size) }
    }

    @Test fun addingFindsOutWhatItIs() {
        val storage = android.os.Environment.getExternalStorageDirectory()
        File(storage, "Games/Night Ferry").mkdirs()
        File(storage, "Games/Night Ferry/ferry.exe").writeText("x")
        File(storage, "Games/Night Ferry/tool.exe").writeText("x")
        File(storage, "Games/photo.jpg").writeText("x")
        File(storage, "Games/Orbit.dmg").writeText("x")
        val model = start()
        compose.onNodeWithContentDescription("Add a game").performClick()
        compose.waitForIdle()
        tap("Phone storage")
        waitFor("Games")
        tap("Games")
        waitFor("Orbit.dmg")
        compose.onAllNodesWithText("photo.jpg").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        picture("add_browse")
        tap("Orbit.dmg")
        picture("add_found")
        tap("Add to library")
        assertEquals("Orbit", mac.games.last().title)
        assertTrue(model.screens.isEmpty())
        compose.onNodeWithContentDescription("Orbit").assertIsDisplayed()

        // the next time it opens where the last game was: a folder with two programs asks which one
        compose.onNodeWithContentDescription("Add a game").performClick()
        waitFor("Night Ferry")
        tap("Night Ferry")
        waitFor("ferry.exe")
        tap("Add this folder")
        compose.onNodeWithText("Which ones do you want to add?").assertIsDisplayed()
        picture("add_which")
        val before = win.games.size
        tap("Select all")
        compose.onNodeWithText("Select none").assertIsDisplayed()
        tap("ferry")
        tap("Add to library")
        assertEquals("only what is ticked", listOf("tool"), win.games.drop(before).map { it.title })
    }

    /** A folder of games goes into the library in one step, and one that does not work does not stop the others. */
    @Test fun aFolderOfGamesIsAddedAtOnce() {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "Many").apply { mkdirs() }
        val files = listOf("Anvil", "Bell", "Cedar").map { File(dir, "$it.exe").apply { writeText("x") } }
        val model = start()
        val before = win.games.size
        model.add(files.map { Found(EngineId.WINDOWS, it.path, it.nameWithoutExtension) })
        compose.waitForIdle()
        assertEquals(listOf("Anvil", "Bell", "Cedar"), win.games.drop(before).map { it.title })
        assertEquals("3 games were added.", model.message)
        model.add(listOf(Found(EngineId.WINDOWS, files[0].path, "Anvil"), Found(EngineId.WINDOWS, File(dir, "gone.exe").path, "Gone")))
        compose.waitForIdle()
        compose.onNodeWithText("Gone").assertIsDisplayed()
        compose.onNodeWithText("It is in the same folder as Anvil", substring = true).assertIsDisplayed()
    }

    /** The whole phone is looked through: what is in the library already, and what is no game, stays out. */
    @Test fun gamesOnThePhoneAreFound() {
        val storage = android.os.Environment.getExternalStorageDirectory()
        fun put(path: String) = File(storage, path).apply { parentFile!!.mkdirs(); writeText("x") }
        put("Games/Dune Runner/Dune Runner.exe"); put("Download/Echo.exe"); put("Mine/Fable Hill.exe")
        put("DCIM/Photo.exe"); put("Android/data/Other.exe"); put("Games/Hollow Harbor/Hollow Harbor.exe")
        val model = start()
        compose.runOnUiThread { model.addGame() }
        compose.waitForIdle()
        picture("add_places")
        tap("Find games on this phone")
        waitFor("Dune Runner")
        picture("add_phone")
        val found = (model.over as Over.Pick).found.map { it.title }
        assertEquals(listOf("Dune Runner", "Echo", "Fable Hill"), found.filter { it in setOf("Dune Runner", "Echo", "Fable Hill", "Photo", "Other", "Hollow Harbor") })
        compose.onNodeWithText("Add to library").assertIsNotEnabled()
        val before = win.games.size
        tap("Echo")
        tap("Add to library")
        assertEquals(listOf("Echo"), win.games.drop(before).map { it.title })
    }

    @Test fun aFolderWithoutAGameSaysSo() {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "Photos").apply { mkdirs() }
        val model = start()
        compose.runOnUiThread { model.addGame() }
        compose.waitForIdle()
        tap("Phone storage")
        waitFor(dir.name)
        tap(dir.name)
        tap("Add this folder")
        compose.onNodeWithText("No game found").assertIsDisplayed()
    }

    @Test fun theGamesSheet() {
        val model = start()
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }
        compose.waitForIdle()
        picture("game_sheet")
        tap("Speed or stability")
        picture("game_speed")
        tap("Compatibility")
        assertEquals("careful", win.care)
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }
        compose.waitForIdle()
        tap("Remove from library")
        picture("game_remove")
        tap("Also delete its files. This cannot be undone.")
        tap("Remove and delete")
        assertEquals("remove Hollow Harbor true", win.log.last())
        assertNull(model.game("win:Hollow Harbor"))
    }

    /** Saves are brought in from the game's own sheet, not from its settings. */
    @Test fun savesAreBroughtInFromTheSheet() {
        val storage = android.os.Environment.getExternalStorageDirectory()
        File(storage, "My saves").mkdirs()
        File(storage, "slot1.sav").writeText("x")
        win.hasFolders = true
        val model = start()
        fun sheet() { compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }; compose.waitForIdle() }
        sheet()
        picture("game_sheet_saves")
        tap("Import save")
        tap("Phone storage")
        waitFor("slot1.sav")
        tap("slot1.sav")
        assertEquals("save slot1.sav", win.log.last())
        assertTrue(model.screens.isEmpty())
        sheet()
        tap("Find save in folder")
        waitFor("My saves")
        tap("My saves")
        tap("Use this folder")
        assertEquals("save My saves", win.log.last())
        // several saves in one folder open a list to choose from
        win.multiSave = true
        sheet()
        tap("Find save in folder")
        tap("Use this folder")
        compose.onNodeWithText("Backup 2").assertIsDisplayed()
        tap("Backup 2")
        assertEquals("pick Backup 2", win.log.last())
        compose.runOnUiThread { model.back() }
        compose.waitForIdle()
        // the Mac engine here has no folders: its games have neither button
        compose.onNodeWithContentDescription("Glass Garden").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodesWithText("Import save").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.onAllNodesWithText("Move to its own folder").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    /** A new game gets its folder by itself, one of the library only when it is asked for. */
    @Test fun aGameGetsAFolderOfItsOwn() {
        val storage = android.os.Environment.getExternalStorageDirectory()
        win.hasFolders = true
        win.byPlace = true
        val old = File(storage, "Download/Old Mill.exe").apply { parentFile!!.mkdirs(); writeText("old") }
        win.games += GameRef(EngineId.WINDOWS, old.path, "Old Mill", "Phone storage", 0, GameStatus.READY)
        val model = start()
        assertTrue("nothing moves by itself", old.isFile)
        val uid = "win:${old.path}"
        assertTrue(ArtStore(File(app.filesDir, "art")).keepOwn(uid, ArtKind.COVER, png()))
        val fresh = File(storage, "Download/New Mill.exe").apply { writeText("new") }
        model.add(listOf(Found(EngineId.WINDOWS, fresh.path, "New Mill")))
        compose.waitForIdle()
        val home = File(storage, "Games/New Mill")
        assertEquals("new", File(home, "game/New Mill.exe").readText())
        assertFalse(fresh.exists())
        assertEquals("settle New Mill", win.log.last())

        model.prefs.lastFocused = uid
        compose.onNodeWithContentDescription("Old Mill").performTouchInput { longClick() }
        compose.waitForIdle()
        tap("Move to its own folder")
        picture("game_move_question")
        assertTrue(old.isFile)
        tap("Move")
        val now = File(storage, "Games/Old Mill/game/Old Mill.exe")
        assertEquals("old", now.readText())
        assertEquals("settle Old Mill", win.log.last())
        val moved = "win:${now.path}"
        assertEquals(moved, model.prefs.lastFocused)
        assertTrue("its cover goes with it", model.hasOwnArt(moved))
        assertFalse(model.hasOwnArt(uid))
        assertEquals("Old Mill has its folder now: Games/Old Mill.", model.message)
        // It is not offered twice
        compose.onNodeWithContentDescription("Old Mill").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onAllNodesWithText("Move to its own folder").fetchSemanticsNodes().let { assertEquals(0, it.size) }
        compose.runOnUiThread { model.over = null }

        // Out of the library: the folder is forgotten, what is in it stays
        model.remove(model.game(moved)!!, false)
        compose.waitForIdle()
        assertNull(GameFolders.of(app, moved))
        assertTrue(now.isFile)
    }

    private fun png() = java.io.ByteArrayOutputStream().also { android.graphics.Bitmap.createBitmap(60, 90, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** One button in two halves on the game's sheet: make it here, or take it out of a folder. */
    @Test fun aGameIsPreparedFromItsSheet() {
        val done = mutableListOf<String>()
        fun make(title: String, confirm: String? = null) = Setting.Task("make", title, confirm = confirm) { _, _, _ -> done += title; TaskResult.done("Done.") }
        val find = Setting.Task("find", "Find in a folder", pick = FilePick("Pick the folder", true)) { _, input, _ -> done += "in ${File(input.path!!).name}"; TaskResult.done("Found.") }
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "Prepared").apply { mkdirs() }
        win.prepares = true
        win.halves = Preparing(make("Prepare"), find)
        val model = start()
        fun sheet(game: String = "Hollow Harbor") { compose.onNodeWithContentDescription(game).performTouchInput { longClick() }; compose.waitForIdle() }
        sheet()
        picture("game_sheet_prepare")
        tap("Prepare")
        assertEquals(listOf("Prepare"), done)   // nothing is lost by it: no question

        // a game that is ready is only made again after a yes
        win.halves = Preparing(make("Prepare again", "Hollow Harbor is ready to play. Preparing it again takes about 24 to 45 minutes."), find)
        sheet()
        picture("game_sheet_prepare_again")
        tap("Prepare again")
        compose.onNodeWithText("Hollow Harbor is ready to play. Preparing it again takes about 24 to 45 minutes.").assertIsDisplayed()
        picture("game_prepare_question")
        assertEquals(listOf("Prepare"), done)
        compose.runOnUiThread { model.back() }
        compose.waitForIdle()
        assertEquals(listOf("Prepare"), done)
        sheet()
        tap("Prepare again")
        compose.onAllNodes(hasText("Prepare again") and hasClickAction()).onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("Prepare", "Prepare again"), done)

        // the other half; a phone that cannot prepare has only that
        win.halves = Preparing(null, find)
        sheet()
        compose.onAllNodesWithText("Prepare", substring = true).fetchSemanticsNodes().let { assertEquals(0, it.size) }
        picture("game_sheet_find_only")
        tap("Find in a folder")
        tap("Phone storage")
        waitFor(dir.name)
        tap(dir.name)
        tap("Use this folder")
        compose.waitForIdle()
        assertEquals("in Prepared", done.last())
        compose.runOnUiThread { model.over = null }

        // games that need none of it have no such button
        sheet("Glass Garden")
        compose.onNodeWithText("Find in a folder").assertDoesNotExist()
    }

    @Test fun sideBarsAreSeenFromTheStart() = assertEquals(1, SharedDefaults.sideBars(app))   // black ones look like none

    @Test fun aGamesSettingsAreInTopics() {
        val model = start()
        compose.runOnUiThread { model.openGameSettings(model.game("win:Hollow Harbor")!!) }
        compose.waitForIdle()
        picture("game_settings")
        tap("Side bars")
        picture("game_settings_choice")
        tap("Pattern")
        assertEquals("1", win.bars)
        compose.onNodeWithText("Pattern").assertIsDisplayed()   // read back from the engine
        tap("Performance")
        compose.onNodeWithContentDescription("Keep the graphics chip fast, Off").performClick()
        compose.waitForIdle()
        assertTrue(win.turbo)
        compose.onNodeWithContentDescription("Keep the graphics chip fast, On").assertIsDisplayed()
        picture("game_settings_speed")
        tap("Advanced")
        tap("Switches")
        compose.onNodeWithText("here").assertIsDisplayed()
        compose.runOnUiThread { model.back() }
        compose.waitForIdle()
        tap("Reset")
        assertFalse("reset" in win.log)   // asks first
        compose.onNodeWithText("All settings of this game go back to the recommended ones.").assertIsDisplayed()
        compose.onAllNodesWithText("Reset")[1].performClick()
        compose.waitForIdle()
        assertTrue("reset" in win.log)
    }

    @Test fun settingsAreSortedByWhatTheyDo() {
        val model = start()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        picture("settings")
        tap("Picture")
        tap("Side bars")
        tap("Live numbers")
        assertEquals(3, SharedDefaults.sideBars(app))
        picture("settings_picture")
        compose.runOnUiThread { model.back() }
        compose.waitForIdle()
        tap("Performance")
        assertEquals(2, compose.onAllNodesWithText("Fast cores").fetchSemanticsNodes().size)   // both engines' rows on one page
        assertEquals(1, compose.onAllNodesWithText("Add Lossless.dll").fetchSemanticsNodes().size)   // one file for every engine
        tap("GPU drivers")
        tap("Driver for games")
        picture("settings_drivers")
        compose.onNodeWithText("26.1").performClick()
        compose.waitForIdle()
        assertEquals(listOf("t1", "t1"), listOf(win.drivers.current, mac.drivers.current))   // one choice, every engine
    }

    /** What was added on a page shows in the row that leads there. */
    @Test fun thePageBehindIsReadAgain() {
        win.ai = FakeAi()
        val model = start()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        tap("Performance")
        compose.onNodeWithText("None").assertIsDisplayed()
        tap("Files for the AI processor")
        tap("Download from Qualcomm")
        compose.runOnUiThread { model.back() }
        compose.waitForIdle()
        compose.onNodeWithText("Hexagon V81").assertIsDisplayed()
    }

    @Test fun aDownloadedDriverIsForEveryEngine() {
        win.drivers.online = true
        start()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        tap("Performance")
        tap("GPU drivers")
        picture("settings_drivers_add")
        tap("Download a driver")
        compose.onNodeWithText("Somebody's list").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Turnip").fetchSemanticsNodes().size)   // it is there already
        picture("settings_drivers_download")
        win.drivers.fails = true
        tap("Mesa")
        assertEquals(emptyList<String>(), win.drivers.installed)
        tap("OK")
        win.drivers.fails = false
        mac.drivers.refuses = "Not for this one."
        tap("Mesa")
        assertEquals(listOf("Mesa 27"), win.drivers.installed)
        assertEquals(emptyList<String>(), mac.drivers.installed)
        mac.drivers.refuses = null
        tap("Mesa")   // it stays in the list while one engine lacks it
        assertEquals(listOf("Mesa 27"), mac.drivers.installed)
        assertEquals(0, compose.onAllNodesWithText("Mesa").fetchSemanticsNodes().size)
    }

    @Test fun aFolderOfDriversIsForEveryEngine() {
        val stores = listOf(win.drivers, mac.drivers)
        val ai = FakeAi()
        fun add(dir: File, ai: List<AiFiles>) = driverFolder(app, dir, stores, ai, Progress.None)
        assertFalse(add(tmp.newFolder("empty"), listOf(ai)).ok)
        val dir = tmp.newFolder("mine")
        File(dir, "a.zip").writeText("A 1")
        File(dir, "drivers").apply { mkdirs() }.let { File(it, "b.zip").writeText("B 2") }
        File(dir, "npu").apply { mkdirs() }.let { File(it, "tools.zip").writeText("npu") }
        File(dir, "qnn-runtime.aar").writeText("npu")
        File(dir, "readme.txt").writeText("no")
        assertEquals("Added 4 of 4 files.", add(dir, listOf(ai)).message)
        assertEquals(listOf("A 1", "B 2"), win.drivers.installed)
        assertEquals(listOf("A 1", "B 2"), mac.drivers.installed)
        assertEquals(listOf("qnn-runtime.aar", "tools.zip"), ai.installed)
        stores.forEach { it.refuses = "Not a driver." }
        assertEquals("a.zip: Not a driver.\nb.zip: Not a driver.", add(dir, listOf(ai)).message.lines().drop(1).joinToString("\n"))
    }

    @Test fun losslessIsPickedOnceForEveryEngine() {
        fun row() = losslessRow(app, listOf(win.lossless, mac.lossless)) as Setting.Task
        fun run(path: String = "") = row().run.run(app, TaskInput("", path), Progress.None)
        assertNull(losslessRow(app, emptyList()))
        assertFalse(run("/sdcard/other.dll").ok)
        assertNull(win.lossless.file)
        mac.lossless.refuses = "Too old."
        assertTrue(run("/sdcard/Lossless.dll").let { it.ok && it.message.endsWith("Too old.") })
        assertEquals("lossless", row().key)   // one engine still lacks it
        mac.lossless.refuses = null
        assertTrue(run("/sdcard/lossless.dll").ok)
        assertEquals("lossless_delete", row().key)
        assertTrue(run().ok)
        assertEquals(listOf(null, null), listOf(win.lossless.file, mac.lossless.file))
    }

    @Test fun whatCannotStartSaysWhy() {
        win.launch = { Launch.Blocked("Its files are not where they were. Put the card back in.") }
        start()
        compose.onNodeWithContentDescription("Hollow Harbor").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Its files are not where they were. Put the card back in.").assertIsDisplayed()
        picture("play_blocked")
        tap("OK")
        win.launch = { Launch.Ask("This version has not been tested. It may not work.", "Play anyway") { win.log += "anyway" } }
        compose.onNodeWithContentDescription("Hollow Harbor").performClick()
        compose.waitForIdle()
        tap("Play anyway")
        assertEquals("anyway", win.log.last())
    }

    @Test fun aBusyGameIsNotStarted() {
        win.games[0] = win.games[0].copy(status = GameStatus.BUSY, detail = "Preparing 42%")
        val model = start()
        compose.mainClock.autoAdvance = false   // Home asks again every three seconds
        compose.onNodeWithContentDescription("Hollow Harbor, Preparing").performClick()
        assertEquals("Preparing 42%", model.message)
        assertFalse(win.log.any { it.startsWith("start ") })
    }

    @Test fun thePhonesPerformanceModeIsMentionedOnceWhileItIsOff() {
        AppPrefs(app).agreement = AGREEMENT_VERSION
        var mode = GameManager.GAME_MODE_STANDARD
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }, gameMode = { mode }) { access }
        model.activity = compose.activity
        model.prepare()
        compose.setContent { AllulatorUi(model) { refused = true } }
        compose.waitForIdle()
        fun started() = win.log.count { it.startsWith("start ") }
        fun play() { compose.runOnUiThread { model.left(); model.play(model.games!![0]) }; compose.waitForIdle() }
        fun row() = model.topicPage(app, Topic.PERFORMANCE).sources.flatMap { it.second() }.flatMap { it.items }.any { it.key == "performance_mode" }

        play()
        compose.onNodeWithText(PERFORMANCE_OFF).assertIsDisplayed()
        picture("performance_off")
        assertEquals("the game waits", 0, started())
        tap("Play")
        assertEquals(1, started())
        assertTrue(row())
        play()
        assertEquals("only once", 2, started())
        mode = GameManager.GAME_MODE_PERFORMANCE
        play()
        assertEquals(3, started())
        assertFalse(row())
        mode = GameManager.GAME_MODE_BATTERY
        play()
        assertEquals("it was on, and is off again", 3, started())
        tap("Cancel")
        assertEquals(3, started())
        mode = GameManager.GAME_MODE_UNSUPPORTED
        play()
        assertEquals("a phone without such a mode", 4, started())
        assertFalse(row())
    }

    @Test fun oneBrokenEngineLeavesTheOthersGames() {
        val broken = object : com.allulator.core.GameEngine by mac { override fun games(ctx: android.content.Context) = throw IllegalStateException("bad file") }
        AppPrefs(app).agreement = AGREEMENT_VERSION
        val model = Model(app, listOf(win, broken), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.prepare()
        assertEquals(listOf("Hollow Harbor"), model.games!!.map { it.ref.title })
        assertEquals("Some games could not be read: bad file", model.message)
    }

    @Test fun anotherName() {
        val model = start()
        val game = model.games!!.first { it.ref.title == "Hollow Harbor" }
        model.rename(game)
        (model.over as Over.Type).then("Harbour ")
        assertEquals(setOf("Glass Garden", "Harbour"), model.games!!.map { it.ref.title }.toSet())
        model.rename(game)
        (model.over as Over.Type).then("bad")
        assertEquals("That name does not work.", (model.over as Over.Note).text)
        model.rename(game)
        (model.over as Over.Type).then("")
        assertTrue(model.games!!.any { it.ref.title == "Hollow Harbor" })
    }

    @Test fun aGameThatStoppedIsToldOnce() {
        val model = start()
        var sent = 0
        mac.end = GameEnd("Glass Garden stopped", "The phone ran out of memory.") { sent++ }
        model.prepare()
        val note = model.over as Over.Note
        assertEquals("Glass Garden stopped" to "The phone ran out of memory.", note.title to note.text)
        note.then!!()
        assertEquals(1, sent)
        model.over = null
        model.prepare()
        assertNull(model.over)
    }

    @Test fun aShortcutStartsItsGame() {
        AppPrefs(app).agreement = AGREEMENT_VERSION
        val model = Model(app, listOf(win), About("1", "", emptyList()), Workers(now) { now }) { true }
        model.activity = compose.activity
        model.playFromOutside("win:Hollow Harbor")   // the app was closed: there is no library yet
        assertFalse(win.log.any { it.startsWith("start ") })
        model.prepare()
        assertEquals("start Hollow Harbor", win.log.last())
        model.playFromOutside("win:gone")
        assertEquals("That game is not in the library any more.", model.message)
    }

    private fun updating(answer: String): Model {
        AppPrefs(app).agreement = AGREEMENT_VERSION
        val http = Http { url, _ -> asked += url; answer.toByteArray() }
        return Model(app, listOf(win), About("0.2.0", "https://github.com/someone/Allulator", emptyList()), Workers(now) { now }, http) { true }
    }

    @Test fun aNewVersionIsToldOnceAndOnlyADay() {
        val answer = """{"tag_name":"v0.3.0","body":"Faster.","assets":[{"name":"a.apk","size":5242880,"browser_download_url":"https://github.com/someone/Allulator/releases/download/v0.3.0/a.apk"}]}"""
        val model = updating(answer)
        model.prepare()
        assertEquals(listOf("https://api.github.com/repos/someone/Allulator/releases/latest"), asked)
        val ask = model.over as Over.Ask
        assertTrue(ask.text, "You have 0.2.0" in ask.text && "5 MB" in ask.text && "Faster." in ask.text)
        model.over = null
        model.prepare()
        assertEquals(1, asked.size)
        model.prefs.updateDay = 0
        model.prepare()
        assertEquals(2, asked.size)
        assertNull(model.over)          // the person knows of this one
        model.lookForUpdate(asked = true)
        assertTrue(model.over is Over.Ask)
    }

    @Test fun noNewVersion() {
        val model = updating("""{"tag_name":"v0.2.0","assets":[]}""")
        model.prefs.updates = false
        model.prepare()
        assertEquals(emptyList<String>(), asked)
        model.lookForUpdate(asked = true)
        assertEquals("You have the newest version.", model.message)
    }

    @Test fun nothingIsSentWithoutAKey() {
        start()
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun artComesWithThePersonsKey() {
        val picture = java.io.ByteArrayOutputStream().also {
            android.graphics.Bitmap.createBitmap(60, 90, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val keys = mutableListOf<String?>()
        AppPrefs(app).steamGridDbKey = "mine"
        val model = start(http = { url, headers ->
            keys += headers["Authorization"]
            asked += url
            when {
                "/search/autocomplete/" in url -> """{"success":true,"data":[{"id":7,"name":"x"}]}""".toByteArray()
                "/grids/game/7" in url -> """{"success":true,"data":[{"url":"https://cdn.example.com/a.png"}]}""".toByteArray()
                else -> picture
            }
        })
        assertTrue(model.games!!.all { it.cover != null && it.banner != null })
        assertTrue(asked[0].endsWith("/search/autocomplete/Glass%20Garden"))
        assertEquals(setOf("Bearer mine", null), keys.toSet())
        assertTrue(asked.zip(keys).none { (url, key) -> "cdn.example.com" in url && key != null })   // the picture's server never sees the key
        val before = asked.size
        model.refresh()
        assertEquals(before, asked.size)
    }

    private fun png(color: Long, w: Int = 60, h: Int = 90) = java.io.ByteArrayOutputStream().also { out ->
        android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(color.toInt()) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()

    /** A site that knows two games by "harbor", nothing by "nothing", and has no network for "offline". */
    private val site = Http { url, _ ->
        asked += url
        fun covers(game: Int, count: Int) = (1..count).joinToString(",", """{"data":[""", "]}") { """{"url":"https://cdn.example.com/$game-$it.png","thumb":"https://cdn.example.com/small/$game-$it.png"}""" }
        when {
            "/search/autocomplete/nothing" in url -> """{"data":[]}""".toByteArray()
            "/search/autocomplete/offline" in url -> throw java.io.IOException("no network")
            "/search/autocomplete/" in url -> """{"data":[{"id":7,"name":"Harbor Lights"},{"id":8,"name":"The Old Harbor"}]}""".toByteArray()
            "dimensions=920x430" in url -> (if ("/8?" in url) covers(80, 1) else """{"data":[]}""").toByteArray()
            "dimensions=460x215" in url -> """{"data":[]}""".toByteArray()
            "/grids/game/7" in url -> covers(7, 5).toByteArray()
            "/grids/game/8" in url -> covers(8, 2).toByteArray()
            "/80-" in url -> png(0xFF204060, 92, 43)
            "/7-" in url -> png(0xFF3E7CB1 + 0x001800L * url.substringAfter("/7-")[0].digitToInt())
            else -> png(0xFFB05A2C)
        }
    }

    private fun openSearch(): Model {
        AppPrefs(app).run { steamGridDbKey = "mine"; fetchArt = false }
        val model = start(http = site)
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }; compose.waitForIdle()
        tap("Find a cover")
        return model
    }

    private fun game(model: Model) = model.games!!.first { it.ref.title == "Hollow Harbor" }

    @Test fun aCoverIsFoundUnderAnyText() {
        val model = openSearch()
        // the first search is for the game's own name
        assertTrue(asked[0].endsWith("/search/autocomplete/Hollow%20Harbor"))
        waitFor("Harbor Lights")
        compose.onNodeWithText("The Old Harbor").assertIsDisplayed()
        picture("art_found")
        compose.onNodeWithText("Hollow Harbor").performTextReplacement(" old harbor ")
        tap("Search")
        assertTrue(asked.any { it.endsWith("/search/autocomplete/old%20harbor") })
        // the picked cover and its game's banner are the game's now, and it can be undone
        compose.onAllNodesWithContentDescription("The Old Harbor")[1].performClick(); compose.waitForIdle()
        assertTrue(model.screens.isEmpty())
        assertTrue("https://cdn.example.com/8-2.png" in asked)
        assertTrue(game(model).cover!!.readBytes().contentEquals(png(0xFFB05A2C)))
        assertTrue(game(model).banner!!.readBytes().contentEquals(png(0xFF204060, 92, 43)))
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }; compose.waitForIdle()
        tap("Go back to the original cover")
        assertEquals(null, game(model).cover)
        assertEquals(null, game(model).banner)
    }

    /** The site has no banner of that game: the cover stands in for it, and not the banner of the game that was wrong. */
    @Test fun aCoverWithoutABanner() {
        val model = openSearch()
        compose.onAllNodesWithContentDescription("Harbor Lights")[0].performClick(); compose.waitForIdle()
        assertTrue(game(model).banner!!.readBytes().contentEquals(game(model).cover!!.readBytes()))
    }

    @Test fun aSearchThatFindsNothingSaysSo() {
        openSearch()
        compose.onNodeWithText("Hollow Harbor").performTextReplacement("nothing"); tap("Search")
        compose.onNodeWithText("No covers for \u201cnothing\u201d.").assertIsDisplayed()
        compose.onNodeWithText("nothing").performTextReplacement("offline"); tap("Search")
        compose.onNodeWithText("SteamGridDB cannot be reached now.").assertIsDisplayed()
        compose.onNodeWithText("offline").performTextReplacement("harbor"); tap("Search")
        compose.onNodeWithText("Harbor Lights").assertIsDisplayed()
    }

    @Test fun theSearchNeedsAKey() {
        val model = start(http = site)
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }; compose.waitForIdle()
        tap("Find a cover")
        assertEquals(emptyList<String>(), asked)
        picture("art_no_key")
        tap("Set the key")
        assertEquals("Game art", (model.screens.last() as Screen.Page).page.title)
        model.prefs.fetchArt = false
        model.prefs.steamGridDbKey = "mine"
        compose.runOnUiThread { model.back() }; compose.waitForIdle()
        compose.onNodeWithText("Harbor Lights").assertIsDisplayed()   // it looks at once
    }

    private fun waitFor(text: String) = compose.waitUntil(5000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
}
