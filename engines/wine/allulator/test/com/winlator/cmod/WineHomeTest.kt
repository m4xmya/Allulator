package com.winlator.cmod

import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.xenvironment.ImageFs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A Windows game in a folder of its own. */
class WineHomeTest : WineTest() {
    private val home get() = File(storage, "Games/Night Ferry")
    private fun shortcut(g: GameRef) = WineLibrary.open(ctx, g.key)!!
    private fun user(g: GameRef) = File(WineFiles.driveC(shortcut(g).container), "users/${ImageFs.USER}")
    private fun write(file: File, text: String): File { file.parentFile!!.mkdirs(); file.writeText(text); return file }
    private fun program(at: String) = exe(File(storage, "$at/NightFerry.exe")).also { write(File(it.parentFile, "data/a.pak"), "a") }
    private fun addOwn(p: File): GameRef = GameFolders.add(ctx, WineBridge, WineBridge.find(ctx, p.parentFile!!).single().let { Found(EngineId.WINDOWS, it.path, "Night Ferry") }, Progress.None).also { assertNull(it.error) }.game!!
    private fun bring(g: GameRef, from: File, folder: Boolean = false): TaskResult = WineBridge.importSave(ctx, g, folder)!!.run.run(ctx, TaskInput("", from.path), Progress.None)
    private fun turn(g: GameRef) = WineHome.turn(ctx, shortcut(g))
    private fun list(at: File, format: Int = 16, text: String = "x") = at.apply {
        parentFile!!.mkdirs()
        writeBytes(ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put("DXVK".toByteArray()).putInt(format).array() + text.toByteArray())
    }

    @Test fun aNewGameMovesIn() {
        val p = program("Download/Night Ferry")
        val g = addOwn(p)
        assertFalse(p.parentFile!!.exists())
        assertEquals(File(home, "game/NightFerry.exe").canonicalFile, WineFiles.program(shortcut(g))!!.canonicalFile)
        assertTrue(File(home, "game/data/a.pak").isFile)
        assertEquals(home, GameFolders.of(ctx, g.uid))
        // What it saves on its C: drive comes into the folder, and back when the person changes it there
        val save = write(File(user(g), "AppData/Local/NightFerry/slot1.sav"), "one")
        turn(g)
        val out = File(home, "saves/AppData/Local/NightFerry/slot1.sav")
        assertEquals("one", out.readText())
        out.writeText("another"); out.setLastModified(save.lastModified() + 5_000)
        turn(g)
        assertEquals("another", save.readText())
        assertNotNull("those of before were copied", GameSaveManager.getLatestBackup(shortcut(g)))
        // Out of the library, a new Windows, and added again from its folder
        assertNull(WineBridge.remove(ctx, g, false))
        GameFolders.forget(ctx, g.uid)
        save.parentFile!!.deleteRecursively()
        val again = addOwn(File(home, "game/NightFerry.exe"))
        assertEquals("another", File(user(again), "AppData/Local/NightFerry/slot1.sav").readText())
    }

    @Test fun aGameOfTheLibraryMovesWhenAsked() {
        val g = add(program("PC/Night Ferry"), "Night Ferry")
        write(File(user(g), "Saved Games/Night Ferry/slot1.sav"), "one")
        list(File(shortcut(g).container.rootDir, ".cache/NightFerry.dxvk-cache"))
        assertTrue(GameSaveManager.backup(shortcut(g), false).ok)
        val copies = GameSaveManager.getGameDir(shortcut(g))
        assertTrue(GameFolders.offers(ctx, WineBridge, g))
        val (moved, wrong) = GameFolders.moveIn(ctx, WineBridge, g, Progress.None)
        assertNull(wrong)
        assertEquals(g.key, moved!!.key)
        assertTrue(File(home, "game/NightFerry.exe").isFile)
        assertFalse(File(storage, "PC/Night Ferry").exists())
        assertEquals("one", File(home, "saves/Saved Games/Night Ferry/slot1.sav").readText())
        assertTrue(File(home, "shaders/NightFerry.dxvk-cache").isFile)
        assertFalse("the copies go with it", copies.exists())
        assertTrue(File(home, "save copies").walk().any { it.extension == "zip" })
        assertNotNull(GameSaveManager.getLatestBackup(shortcut(g)))
        assertFalse(GameFolders.offers(ctx, WineBridge, moved))
    }

    @Test fun whatIsOnTheCDriveStays() {
        val p = exe(File(ImageFs.find(ctx).rootDir, "home/${ImageFs.USER}-1/.wine/drive_c/Night Ferry/NightFerry.exe"))
        val g = add(p, "Night Ferry")
        write(File(user(g), "Saved Games/Night Ferry/slot1.sav"), "one")
        val (now, wrong) = GameFolders.moveIn(ctx, WineBridge, g, Progress.None)
        assertNull(wrong)
        assertTrue("it only runs there", p.isFile)
        assertEquals(g.key, now!!.key)
        assertFalse(File(home, "game").exists())
        assertEquals("its saves are in the folder all the same", "one", File(home, "saves/Saved Games/Night Ferry/slot1.sav").readText())
    }

    @Test fun savesThatArePickedMoveIn() {
        val g = addOwn(program("Download/Night Ferry"))
        // Nothing is known yet
        val early = bring(g, write(File(storage, "Download/slot1.sav"), "new"))
        assertFalse(early.ok)
        assertTrue(early.message, "Start the game" in early.message)
        assertTrue(File(storage, "Download/slot1.sav").isFile)
        val save = write(File(user(g), "AppData/Local/NightFerry/Saves/slot1.sav"), "one")
        turn(g)
        // One file
        bring(g, File(storage, "Download/slot1.sav")).let { assertTrue(it.message, it.ok) }
        assertEquals("new", save.readText())
        assertEquals("new", File(home, "saves/AppData/Local/NightFerry/Saves/slot1.sav").readText())
        assertFalse("it does not stay outside", File(storage, "Download/slot1.sav").exists())
        assertNotNull("those of before were copied", GameSaveManager.getLatestBackup(shortcut(g)))
        // A folder (scanned without moving it away)
        val folder = write(File(storage, "Download/Saves/slot2.sav"), "two").parentFile!!
        bring(g, folder, true).let { assertTrue(it.message, it.ok) }
        assertEquals("two", File(save.parentFile, "slot2.sav").readText())
        assertTrue("scanned folder stays where it is", folder.exists())
        // A parent folder containing nested saves, unrelated files, and another game's folder
        val mixed = File(storage, "Download/OldPc")
        write(File(mixed, "AppData/Local/NightFerry/Saves/slot1.sav"), "nested")
        write(File(mixed, "OtherGame/secret.sav"), "other")
        write(File(mixed, "notes.txt"), "junk")
        bring(g, mixed, true).let { assertTrue(it.message, it.ok) }
        assertEquals("nested", save.readText())
        assertFalse("unrelated files are not copied", File(user(g), "AppData/Local/NightFerry/notes.txt").exists())
        assertFalse(File(user(g), "AppData/Local/NightFerry/OtherGame").exists())
        assertTrue(File(mixed, "OtherGame/secret.sav").isFile)
        // An unrelated folder is never blindly copied into the save folder
        val junk = File(storage, "Download/EmptyJunk").apply { mkdirs() }
        write(File(junk, "photo.jpg"), "pic")
        assertFalse(bring(g, junk, true).ok)
        assertFalse(File(user(g), "AppData/Local/NightFerry/photo.jpg").exists())
        // A zip with the whole path, as other programs make them
        val zip = File(storage, "Download/copy.zip")
        ZipOutputStream(zip.outputStream()).use { it.putNextEntry(ZipEntry("AppData/Local/NightFerry/Saves/slot1.sav")); it.write("three".toByteArray()); it.closeEntry() }
        bring(g, zip).let { assertTrue(it.message, it.ok) }
        assertEquals("three", save.readText())
        assertFalse(zip.exists())
        // Something else
        val wrong = write(File(storage, "Download/holiday.jpg"), "x")
        assertFalse(bring(g, wrong).ok)
        assertTrue(wrong.isFile)
    }

    @Test fun savesBesideTheProgram() {
        val g = addOwn(program("Download/Night Ferry"))
        val save = write(File(home, "game/save/slot1.sav"), "one")
        bring(g, write(File(storage, "Download/slot1.sav"), "new")).let { assertTrue(it.message, it.ok) }
        assertEquals("new", save.readText())
        // With no folder of its own the file that was picked stays where it is
        val other = add(exe(File(storage, "PC/Day Train/DayTrain.exe")), "Day Train")
        write(File(storage, "PC/Day Train/save/a.sav"), "one")
        val picked = write(File(storage, "Download/a.sav"), "new")
        assertTrue(bring(other, picked).ok)
        assertEquals("new", File(storage, "PC/Day Train/save/a.sav").readText())
        assertTrue(picked.isFile)
    }

    @Test fun startingBringsWhatIsNew() {
        val g = addOwn(program("Download/Night Ferry"))
        val save = write(File(user(g), "AppData/Local/NightFerry/slot1.sav"), "one")
        val r = WineBridge.play(ctx, g)
        assertTrue("$r", r is Launch.Start || r is Launch.Ask)
        assertEquals("one", File(home, "saves/AppData/Local/NightFerry/slot1.sav").readText())
        save.writeText("two"); save.setLastModified(save.lastModified() + 5_000)
        WineLaunch.afterGame(ctx)   // nothing was played: nothing to do
        assertEquals("one", File(home, "saves/AppData/Local/NightFerry/slot1.sav").readText())
    }
}
