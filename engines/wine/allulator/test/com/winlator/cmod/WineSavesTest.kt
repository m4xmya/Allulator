package com.winlator.cmod

import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import com.allulator.core.Progress
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.xenvironment.ImageFs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WineSavesTest : WineTest() {
    @Before fun fresh() = WineSaves.forget()

    private fun user(key: String) = File(WineFiles.driveC(WineLibrary.open(ctx, key)!!.container), "users/${ImageFs.USER}")
    private fun write(file: File, text: String): File { file.parentFile!!.mkdirs(); file.writeText(text); return file }
    private fun page(key: String, name: String): List<SettingsSection> =
        (WineBridge.gameSettings(ctx, game(key))!!.flatMap { it.items }.first { it.key == name } as Setting.Page).sections.read(ctx)
    private fun titles(sections: List<SettingsSection>) = sections.associate { s -> s.title to s.items.map { it.title } }
    private fun task(key: String, page: String, title: String, section: String): TaskResult {
        val t = page(key, page).first { it.title == section }.items.first { it.title == title } as Setting.Task
        return t.run.run(ctx, TaskInput("", null), Progress.None)
    }

    @Test fun findsThemEverywhere() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        write(File(user(key), "AppData/Local/NightFerry/slot1.sav"), "now")
        write(File(user(key), "Documents/Strange Studio/a.sav"), "?")
        write(File(storage, "Games/Night Ferry/Data/SaveGames/b.sav"), "beside")
        write(File(storage, "Old phone/AppData/Local/NightFerry/slot1.sav"), "old")
        write(File(storage, "Old phone/Night Ferry.txt"), "not a save")
        val found = titles(page(key, "saveSearch"))
        assertEquals(listOf("NightFerry"), found["This game's saves"])
        assertEquals(listOf("SaveGames"), found["Beside the game"])
        assertEquals(listOf("NightFerry"), found["Copies on this phone"])   // not the game's own folder
        assertEquals(listOf("Strange Studio"), found["Other folders in this Windows"])
    }

    @Test fun aFolderTakesThePlaceAndTheOldSavesStay() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        val save = write(File(user(key), "AppData/Local/NightFerry/slot1.sav"), "now")
        write(File(storage, "Old phone/AppData/Local/NightFerry/slot1.sav"), "old")
        val r = task(key, "saveSearch", "NightFerry", "Copies on this phone")
        assertTrue(r.message, r.ok && "1 file was" in r.message && "kept" in r.message)
        assertEquals("old", save.readText())
        val restore = WineBridge.gameSettings(ctx, game(key))!!.flatMap { it.items }.first { it.key == "saveRestore" } as Setting.Task
        assertTrue(restore.run.run(ctx, TaskInput("", null), Progress.None).ok)
        assertEquals("now", save.readText())
    }

    @Test fun aCopyMadeHereWorksInAFreshWindows() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        val save = write(File(user(key), "Saved Games/Night Ferry/slot1.sav"), "one")
        val backup = WineBridge.gameSettings(ctx, game(key))!!.flatMap { it.items }.first { it.key == "saveBackup" } as Setting.Task
        assertTrue(backup.run.run(ctx, TaskInput("", null), Progress.None).ok)
        save.parentFile!!.deleteRecursively()
        WineSaves.forget()
        val zip = page(key, "saveSearch").first { it.title == "Copies on this phone" }.items.single()
        assertTrue(zip.title.endsWith(".zip"))
        assertTrue(task(key, "saveSearch", zip.title, "Copies on this phone").ok)
        assertEquals("one", save.readText())
    }

    @Test fun theAutomaticCopyCanBeUsed() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        val save = write(File(user(key), "Saved Games/Night Ferry/slot1.sav"), "one")
        assertTrue(GameSaveManager.backup(WineLibrary.open(ctx, key)!!, true).ok)
        save.writeText("two")
        assertTrue(task(key, "saveSearch", "auto-latest.zip", "Copies on this phone").ok)
        assertEquals("one", save.readText())
    }

    @Test fun onlyCopiesThatCanBePutBack() {
        fun zip(name: String, entry: String): File {
            val f = File(storage, name).apply { parentFile!!.mkdirs() }
            java.util.zip.ZipOutputStream(f.outputStream()).use { it.putNextEntry(java.util.zip.ZipEntry(entry)); it.write(1); it.closeEntry() }
            return f
        }
        assertTrue(WineSaves.isCopy(zip("a.zip", "AppData/Local/X/1.sav")))
        assertTrue(WineSaves.isCopy(zip("b.zip", "drive_c/users/someone/Documents/X/1.sav")))
        assertFalse(WineSaves.isCopy(zip("c.zip", "backup/AppData/Local/X/1.sav")))
        assertFalse(WineSaves.isCopy(zip("d.zip", "readme.txt")))
        assertFalse(WineSaves.isCopy(write(File(storage, "e.zip"), "not a zip")))
    }

    @Test fun aFolderWithoutAKnownPlaceIsNotGuessed() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        write(File(storage, "Download/Night Ferry/slot1.sav"), "x")
        val r = task(key, "saveSearch", "Night Ferry", "Copies on this phone")
        assertFalse(r.ok)
        assertTrue(r.message, "Start the game once" in r.message)
    }

    @Test fun choosingAFolder() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        write(File(user(key), "Documents/Strange Studio/a.sav"), "?")
        assertTrue(task(key, "saveSearch", "Strange Studio", "Other folders in this Windows").ok)
        assertEquals(listOf("Strange Studio"), titles(page(key, "saveSearch"))["This game's saves"])
    }

    @Test fun placesInAPath() {
        assertEquals("AppData/Local/X", WineSaves.place("/sdcard/Backup/AppData/Local/X"))
        assertEquals("Documents/My Games/X", WineSaves.place("My Games\\X"))
        assertNull(WineSaves.place("/sdcard/Download/X"))
        assertNull(WineSaves.place("Documents/X"))                                    // the phone's own folder
        assertEquals("AppData/Local/X", WineSaves.place("Documents/Backup/AppData/Local/X"))
        assertEquals("AppData/Local/X/Saved Games/1", WineSaves.place("Old/AppData/Local/X/Saved Games/1"))
        assertEquals("Saved Games/X", WineSaves.place("Old/Saved Games/X"))
    }

    private fun list(file: File, format: Int): File {
        file.parentFile!!.mkdirs()
        file.writeBytes(ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).put("DXVK".toByteArray()).putInt(format).array())
        return file
    }

    @Test fun shaderLists() {
        val key = add(exe(File(storage, "Games/Night Ferry/NightFerry.exe")), "Night Ferry").key
        list(File(storage, "Shaders/NightFerry.dxvk-cache"), 17)
        list(File(storage, "Shaders/Other.dxvk-cache"), 17)
        write(File(storage, "Shaders/Night Ferry/bad.dxvk-cache"), "no list at all")
        assertEquals(listOf("NightFerry.dxvk-cache"), titles(page(key, "shaders"))["Found on this phone"])
        assertTrue(task(key, "shaders", "NightFerry.dxvk-cache", "Found on this phone").ok)
        val mine = File(WineLibrary.open(ctx, key)!!.container.rootDir, ".cache/NightFerry.dxvk-cache")
        assertEquals(17, WineShaders.format(mine))
        val other = list(File(storage, "a.dxvk-cache"), 8)
        assertTrue("another version" in WineShaders.problem(WineLibrary.open(ctx, key)!!, other)!!)
        assertTrue(task(key, "shaders", "Save this game's list", "This game").ok)
        assertTrue(File(storage, "Winlator/Shaders/Night Ferry/NightFerry.dxvk-cache").isFile)
    }
}
