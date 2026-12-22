package com.winlator.cmod

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WineFinderTest : WineTest() {
    private fun find(f: File) = WineBridge.find(ctx, f)
    private fun best(f: File) = find(f).filter { it.rank == 0 }

    @Test fun aProgramItself() {
        for (name in listOf("Game.exe", "GAME.EXE")) {
            val f = exe(File(tmp.newFolder(), "Sea of Stars/$name"), 5)
            val r = find(f).single()
            assertEquals("Sea of Stars", r.title)
            assertEquals(0, r.rank)
            assertNull(r.problem)
        }
        assertTrue(find(tmp.newFile("notes.txt")).isEmpty())
        assertTrue(find(File(tmp.root, "gone.exe")).isEmpty())
        assertTrue(find(File(tmp.root, "gone")).isEmpty())
    }

    @Test fun theGameComesBeforeItsHelpers() {
        val dir = tmp.newFolder("Hollow Knight")
        exe(File(dir, "hollow_knight.exe"), 1)
        File(dir, "hollow_knight_Data").mkdirs()
        exe(File(dir, "UnityCrashHandler64.exe"), 1)
        exe(File(dir, "unins000.exe"), 3)
        exe(File(dir, "config.exe"), 20)
        exe(File(dir, "_CommonRedist/vcredist_x64.exe"), 20)
        exe(File(dir, "redist/dxsetup.exe"))
        val all = find(dir)
        assertEquals("hollow_knight.exe", File(all.first().path).name)
        assertEquals("Hollow Knight", all.first().title)
        assertEquals(setOf("hollow_knight.exe", "config.exe"), all.map { File(it.path).name }.toSet())
        assertTrue(all[1].rank > 0)
    }

    @Test fun anUnrealGameIsItsBigProgram() {
        val dir = tmp.newFolder("Little Nightmares")
        exe(File(dir, "Atlas.exe"))
        exe(File(dir, "Atlas/Binaries/Win64/LittleNightmares-Win64-Shipping.exe"), 60)
        exe(File(dir, "Engine/Binaries/Win64/CrashReportClient.exe"), 20)
        exe(File(dir, "Engine/Extras/Redist/en-us/UE4PrereqSetup_x64.exe"), 40)
        val all = find(dir)
        assertEquals(1, all.count { it.rank == 0 })
        assertEquals("Little Nightmares", all.first().title)
        assertTrue(all.none { "Crash" in it.path || "Prereq" in it.path })
    }

    @Test fun aFolderOfGames() {
        val games = File(storage, "Games")
        exe(File(games, "Celeste/Celeste.exe"), 8)
        exe(File(games, "Dead Cells/deadcells.exe"), 3)
        exe(File(games, "Dead Cells/uninstall.exe"), 3)
        exe(File(games, "لعبة السيارات/game.exe"), 3)
        assertEquals(setOf("Celeste", "Dead Cells", "لعبة السيارات"), best(games).map { it.title }.toSet())
    }

    @Test fun otherEnginesGamesAreLeftAlone() {
        val switch = tmp.newFolder("Some Switch Game")
        File(switch, "exefs").mkdirs()
        exe(File(switch, "tool.exe"), 5)
        assertTrue(find(switch).isEmpty())
        val mac = tmp.newFolder("Some Mac Game")
        File(mac, "Game.app/Contents/MacOS").mkdirs()
        exe(File(mac, "extra.exe"), 5)
        assertTrue(find(mac).isEmpty())
    }

    @Test fun whatCannotRunSaysWhy() {
        assertNotNull(find(tmp.newFile("broken.exe").apply { writeText("this is no program") }).single().problem)
        assertNotNull(find(exe(File(tmp.newFolder(), "arm.exe"), machine = 0x1c4)).single().problem)
        assertNotNull(find(tmp.newFile("empty.msi")).single().problem)
        assertNull(find(tmp.newFile("start.bat")).single().problem)
    }

    @Test fun installersSaySo() {
        val r = find(exe(File(tmp.newFolder("Downloads here"), "setup_stardew_valley_1.5.6.exe"), 300)).single()
        assertEquals("Installer", r.note)
        assertTrue(r.title, r.title.startsWith("Stardew Valley"))
    }

    @Test fun names() {
        fun name(expected: String, raw: String) = assertEquals(expected, WineNames.clean(raw))
        name("Hollow Knight", "Hollow_Knight_v1.5.78")
        name("Hollow Knight", "Hollow.Knight.v1.5.78")
        name("Hollow Knight", "HollowKnight")
        name("Dead Cells", "dead-cells-win64")
        name("لعبة السيارات", "لعبة السيارات")
        name("Half-Life 2", "Half-Life 2")
        name("东方", "东方")
        assertEquals("Game", WineNames.fileName("???"))
        assertEquals("A - B C", WineNames.fileName("A: B/C"))
        assertEquals("لعبة", WineNames.fileName("لعبة"))
        assertTrue(WineNames.fileName("ل".repeat(400)).toByteArray().size <= 180)
        val taken = setOf("Game", "Game (2)")
        assertEquals("Game (3)", WineNames.unique("Game") { it in taken })
        assertEquals("Other", WineNames.unique("Other") { it in taken })
    }

    @Test fun drives() {
        val shared = "/storage/emulated/0"
        assertEquals("F:$shared", WineFiles.withDriveFor("F:$shared", "$shared/Games/a.exe", shared))
        assertEquals("E:$shared", WineFiles.withDriveFor("", "$shared/Games/a.exe", shared))
        val both = WineFiles.withDriveFor("F:$shared", "/storage/12AB-34CD/Games/a.exe", shared)!!
        assertEquals(listOf("F" to shared, "E" to "/storage/12AB-34CD"), WineFiles.drives(both))
        // the card's place in older versions of the engine
        assertEquals("H:/storage/12AB-34CD", WineFiles.withDriveFor("H:/mnt/media_rw/12AB-34CD", "/storage/12AB-34CD/a.exe", shared))
        val full = ('E'..'Y').joinToString("") { "$it:/x/$it" }
        assertNull(WineFiles.withDriveFor(full, "$shared/a.exe", shared))
        assertEquals("/storage/12AB-34CD", WineFiles.volumeRoot("/storage/12AB-34CD/x"))
        assertNull(WineFiles.volumeRoot("$shared/x"))
    }

    @Test fun placesThatHoldMoreThanAGame() {
        for (f in listOf(storage, File(storage, "Download"), File(storage, "Games"), File(storage, "Android/data/x"), storage.parentFile!!))
            assertTrue(f.path, WineFiles.isBroad(f))
        for (f in listOf(File(storage, "Celeste"), File(storage, "Games/Celeste"))) assertFalse(f.path, WineFiles.isBroad(f))
    }
}
