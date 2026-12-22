package com.winlator.cmod

import com.allulator.core.GameRef
import com.winlator.cmod.core.ContainerSessionGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WineRemovalTest : WineTest() {
    private fun files(game: GameRef) = WineBridge.removableFiles(ctx, game)

    @Test fun aGamesOwnFolderIsDeleted() {
        val dir = File(storage, "Games/Celeste")
        val beside = File(storage, "Games/Other/save.dat").apply { parentFile!!.mkdirs(); writeText("x") }
        exe(File(dir, "Celeste.exe"), 1)
        File(dir, "Content/a/b.pak").apply { parentFile!!.mkdirs(); writeText("x") }
        val game = add(File(dir, "Celeste.exe"), "Celeste")
        assertTrue(files(game)!!, files(game)!!.startsWith("Games/Celeste ("))
        assertNull(WineBridge.remove(ctx, game, true))
        assertFalse(dir.exists())
        assertTrue(beside.isFile)
        assertTrue(WineBridge.games(ctx).isEmpty())
    }

    @Test fun theFolderIsTheOneAboveTheProgramsPlace() {
        val dir = File(storage, "Games/Big Game")
        val program = exe(File(dir, "Big/Binaries/Win64/Big-Win64-Shipping.exe"), 60)
        File(dir, "Engine/Binaries").mkdirs()
        assertTrue(files(add(program, "Big Game"))!!.startsWith("Games/Big Game ("))
    }

    @Test fun onlyTheEntryGoesWhenAsked() {
        val program = exe(File(storage, "Celeste/Celeste.exe"), 1)
        val game = add(program, "Celeste")
        files(game)
        assertNull(WineBridge.remove(ctx, game, false))
        assertTrue(program.isFile)
        assertTrue(WineBridge.games(ctx).isEmpty())
        assertNull(WineBridge.remove(ctx, game, false))   // gone already
    }

    /** The game is taken for deletable nowhere, and asking to delete its files anyway deletes nothing. */
    private fun kept(program: File, title: String = "Game") {
        val game = add(program, title)
        assertNull(program.path, files(game))
        assertNotNull(program.path, WineBridge.remove(ctx, game, true))
        assertTrue(program.path, program.isFile)
        assertEquals(1, WineBridge.games(ctx).count { it.key == game.key })
        assertNull(WineBridge.remove(ctx, game, false))
    }

    @Test fun sharedPlacesAreNeverDeleted() {
        kept(exe(File(storage, "game.exe"), 1))
        kept(exe(File(storage, "Download/game.exe"), 1))
        kept(exe(File(storage, "Games/game.exe"), 1))
        kept(exe(File(storage, "Download/bin/game.exe"), 1))
        kept(exe(File(storage, "Android/data/com.x/files/game.exe"), 1))
        val c = WineFiles.driveC(WineLibrary.containers(ctx).single())
        kept(exe(File(c, "windows/system32/notepad.exe"), 1))
        kept(exe(File(c, "game.exe"), 1))
        kept(exe(File(c, "Program Files/game.exe"), 1))
    }

    @Test fun placesOutsideTheStorageAreNeverDeleted() = kept(exe(File(tmp.newFolder("Somewhere"), "game.exe"), 1))

    @Test fun anInstalledGameCanGo() {
        val c = WineFiles.driveC(WineLibrary.containers(ctx).single())
        val program = exe(File(c, "Program Files/Foo/foo.exe"), 3)
        val game = add(program, "Foo")
        assertTrue(files(game)!!.startsWith("C:/Program Files/Foo ("))
        assertNull(WineBridge.remove(ctx, game, true))
        assertFalse(File(c, "Program Files/Foo").exists())
        assertTrue(File(c, "Program Files").isDirectory)
    }

    @Test fun aFolderWithAnotherGameStays() {
        val dir = File(storage, "Collection of mine")
        val a = exe(File(dir, "Celeste/Celeste.exe"), 8)
        exe(File(dir, "Dead Cells/Dead Cells.exe"), 8)
        assertTrue(files(add(a, "Celeste"))!!.startsWith("Collection of mine/Celeste ("))
        kept(exe(File(dir, "tool.exe"), 1), "Tool")
        // two games of the library in one folder
        val both = File(storage, "Both")
        val x = add(exe(File(both, "x.exe"), 1), "X")
        assertNotNull(files(x))
        add(exe(File(both, "y.exe"), 1), "Y")
        assertNull(files(x))
    }

    @Test fun personalFilesStay() {
        val dir = File(storage, "My things")
        dir.mkdirs()
        File(dir, "letter.docx").writeText("x")
        kept(exe(File(dir, "game.exe"), 1))
    }

    @Test fun onlyWhatWasNamedIsDeleted() {
        val program = exe(File(storage, "One/one.exe"), 1)
        val game = add(program, "One")
        assertNotNull(WineBridge.remove(ctx, game, true))   // the question was never asked
        assertTrue(program.isFile)
        assertNotNull(files(game))
        val other = exe(File(storage, "Two/one.exe"), 1)
        assertNull(WineLibrary.setProgram(ctx, game.key, other))
        assertNotNull(WineBridge.remove(ctx, game, true))
        assertTrue(program.isFile && other.isFile)
    }

    @Test fun notWhileItsEnvironmentIsInUse() {
        val program = exe(File(storage, "One/one.exe"), 1)
        val game = add(program, "One")
        files(game)
        ContainerSessionGate.start(1)
        assertEquals(WineLibrary.BUSY, WineBridge.remove(ctx, game, true))
        assertTrue(program.isFile)
        assertEquals(1, WineBridge.games(ctx).size)
    }
}
