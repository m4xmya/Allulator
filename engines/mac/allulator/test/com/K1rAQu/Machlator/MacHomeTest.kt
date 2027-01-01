package com.K1rAQu.Machlator

import android.os.Environment
import com.allulator.core.Found
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.Launch
import com.allulator.core.PlainLinks
import com.allulator.core.Progress
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A Mac game in a folder of its own. */
class MacHomeTest : MacTest() {
    private val storage get() = Environment.getExternalStorageDirectory()
    private val moon get() = File(storage, "Games/Moon")
    private lateinit var before: GameFolders.Links

    @Before fun links() { before = GameFolders.links; GameFolders.links = PlainLinks() }
    @After fun back() { for (g in File(ctx.macFilesDir, "games").listFiles().orEmpty()) GameFolders.unlink(File(g, "data/shader_cache")); GameFolders.links = before }

    private fun file(at: File, text: String) = at.apply { parentFile!!.mkdirs(); writeText(text) }
    private fun save(g: GameRef, rel: String) = File(GameLibrary.savesDir(ctx, g.key), rel)
    private fun found(app: File): Found = MacBridge.find(ctx, app).single()
    private fun add(app: File) = GameFolders.add(ctx, MacBridge, found(app), Progress.None).also { assertNull(it.error) }.game!!
    private fun start(g: GameRef) = assertTrue(MacBridge.play(ctx, g) is Launch.Start)
    private fun bring(g: GameRef, from: File, folder: Boolean = false): TaskResult =
        MacBridge.importSave(ctx, g, folder)!!.run.run(ctx, TaskInput("", from.path), Progress.None)

    @Test fun aNewGameMovesIn() {
        val g = add(app(File(storage, "Download/x"), "Moon"))
        assertFalse(File(storage, "Download/x/Moon.app").exists())
        val e = GameLibrary.find(ctx, g.key)!!
        assertEquals(File(moon, "game/Moon.app"), File(e.appDir))
        assertEquals(File(moon, "logs"), MacBridge.withGame(ctx, g.key) { LogStorage.getLogsDir(ctx) })
        // What the runtime makes of shaders is in the folder
        file(File(GameLibrary.dataDir(ctx, g.key), "shader_cache/v3/pso_library"), "x")
        assertTrue(File(moon, "shaders/v3/pso_library").isFile)
        // Saves of the last game, at the next start at the latest
        val own = file(save(g, "Library/Application Support/Moon/1.sav"), "one")
        start(g)
        val out = File(moon, "saves/Library/Application Support/Moon/1.sav")
        assertEquals("one", out.readText())
        // The person puts another one there
        out.writeText("another"); out.setLastModified(own.lastModified() + 5_000)
        start(g)
        assertEquals("another", own.readText())
        // Out of the library and added again from its folder
        assertNull(MacBridge.remove(ctx, g, false))
        GameFolders.forget(ctx, g.uid)
        val again = add(File(moon, "game/Moon.app"))
        assertEquals(moon, GameFolders.of(ctx, again.uid))
    }

    @Test fun aGameOfTheLibraryMovesWhenAsked() {
        val g = MacBridge.add(ctx, found(app(File(storage, "Mac/Moon"), "Moon")), Progress.None).game!!
        file(save(g, "Documents/Moon/1.sav"), "one")
        MacPrefs.game(ctx, g.key).edit().putInt(LogStorage.KEY_RENDER_HEIGHT, 720).apply()
        assertTrue(GameFolders.offers(ctx, MacBridge, g))
        val (now, wrong) = GameFolders.moveIn(ctx, MacBridge, g, Progress.None)
        assertNull(wrong)
        assertEquals(g.uid, now!!.uid)
        assertFalse(GameFolders.offers(ctx, MacBridge, now))
        assertEquals("one", File(moon, "saves/Documents/Moon/1.sav").readText())
        assertTrue(File(GameLibrary.find(ctx, g.key)!!.exePath).isFile)
        assertEquals(720, MacPrefs.game(ctx, g.key).getInt(LogStorage.KEY_RENDER_HEIGHT, 0))
        start(now)
    }

    @Test fun aGameWithFurtherProgramsStaysTogether() {
        val dir = File(storage, "Mac/Dark")
        app(File(dir, "dlc"), "Episode")
        val g = add(app(dir, "Dark"))
        assertEquals(File(dir, "Dark.app"), File(GameLibrary.find(ctx, g.key)!!.appDir))
        assertNotNull(GameFolders.of(ctx, g.uid))
    }

    @Test fun savesAreBroughtIn() {
        val g = add(app(File(storage, "Download"), "Moon"))
        val pick = file(File(storage, "Download/2.sav"), "picked")
        assertTrue(bring(g, pick).message.contains("save in it once"))
        assertTrue(pick.isFile)
        val own = file(save(g, "Library/Application Support/Moon/1.sav"), "one")
        // One file of the kind the game has
        assertTrue(bring(g, pick).ok)
        assertEquals("picked", save(g, "Library/Application Support/Moon/2.sav").readText())
        assertEquals("one", own.readText())
        assertEquals("picked", File(moon, "saves/Library/Application Support/Moon/2.sav").readText())
        assertFalse("it does not stay outside", pick.exists())
        // A folder (scanned without moving it away), and a nested parent folder with unrelated files
        Thread.sleep(1100)   // older saves are named by the second
        val dir = file(File(storage, "Download/Moon/1.sav"), "folder").parentFile!!
        bring(g, dir, true).let { assertTrue(it.message, it.ok) }
        assertEquals("folder", own.readText())
        assertTrue("scanned folder stays where it is", dir.exists())
        Thread.sleep(1100)
        val parent = File(storage, "Download/MacBackup")
        file(File(parent, "deep/Moon/1.sav"), "nested")
        file(File(parent, "Other/junk.txt"), "junk")
        bring(g, parent, true).let { assertTrue(it.message, it.ok) }
        assertEquals("nested", own.readText())
        assertFalse(save(g, "Library/Application Support/Moon/junk.txt").exists())
        assertTrue(File(parent, "Other/junk.txt").isFile)
        val zip = File(storage, "Download/moon.zip")
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("Moon/1.sav")); it.write("zip".toByteArray()) }
        Thread.sleep(1100)
        bring(g, zip).let { assertTrue(it.message, it.ok) }
        assertEquals("zip", own.readText())
        assertTrue(File(moon, "older").walk().any { it.name == "moon.zip" })
        gameRuns(true)
        assertFalse(bring(g, dir, true).ok)
    }

    @Test fun aDiskImageIsUnpackedIntoTheFolder() {
        val r = GameFolders.add(ctx, MacBridge, imageOf("Moon"), Progress.None)
        assertNull(r.error)
        assertEquals(File(moon, "game/Moon.app"), File(GameLibrary.find(ctx, r.game!!.key)!!.appDir))
        assertEquals(moon, GameFolders.of(ctx, r.game!!.uid))
        // It goes without its saves, and takes its folder again
        file(File(moon, "saves/Documents/Moon/1.sav"), "kept")
        assertNull(MacBridge.remove(ctx, r.game!!, false))
        File(moon, "game").deleteRecursively()
        GameFolders.forget(ctx, r.game!!.uid)
        assertTrue(File(moon, "saves/Documents/Moon/1.sav").isFile)
        val again = GameFolders.add(ctx, MacBridge, imageOf("Moon"), Progress.None).game!!
        assertEquals(moon, GameFolders.of(ctx, again.uid))
        assertEquals("kept", save(again, "Documents/Moon/1.sav").readText())
    }

    private fun imageOf(name: String): Found {
        val f = dmg(File(tmp.root, "$name.dmg"), appFiles(name, "com.test.$name").mapKeys { "$name.app/${it.key}" })
        repeat(40) { if (MacInstall.read(ctx, f, 500) != null) return MacBridge.find(ctx, f).single() }
        error("not read")
    }
}
