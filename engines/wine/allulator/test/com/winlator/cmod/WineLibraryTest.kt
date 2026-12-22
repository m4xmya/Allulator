package com.winlator.cmod

import com.allulator.core.GameStatus
import com.allulator.core.Progress
import com.winlator.cmod.core.ContainerSessionGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WineLibraryTest : WineTest() {
    private fun desktop(id: Int = 1) = WineLibrary.containers(ctx).first { it.id == id }.desktopDir

    @Test fun addedGameIsInTheLibrary() {
        val program = exe(File(storage, "Games/Celeste/Celeste.exe"), 1)
        val made = add(program, "Celeste")
        val game = WineBridge.games(ctx).single()
        assertEquals(made.key, game.key)
        assertEquals("Celeste", game.title)
        assertEquals("Games/Celeste", game.source)
        assertEquals(GameStatus.READY, game.status)
        val text = File(desktop(), "Celeste.desktop").readText()
        assertTrue(text, "Exec=env WINEPREFIX=\"/home/xuser-1/.wine\" wine \"${WineFiles.unix(program)}\"" in text)
        assertTrue(text, "container_id:1" in text)
        assertEquals(WineFiles.canonical(program), WineFiles.canonical(WineFiles.program(WineLibrary.open(ctx, game.key)!!)!!))
    }

    @Test fun theSameProgramIsAddedOnce() {
        val program = exe(File(storage, "A/a.exe"))
        val first = add(program, "A")
        assertEquals(first.key, add(program, "Another name").key)
        assertEquals(1, WineBridge.games(ctx).size)
    }

    @Test fun sameNamesStayApart() {
        val a = add(exe(File(storage, "one/Game.exe")), "لعبة")
        val b = add(exe(File(storage, "two/Game.exe")), "لعبة")
        assertNotEquals(a.key, b.key)
        assertEquals("لعبة.desktop", File(a.key).name)
        assertEquals("لعبة (2)", b.title)
        assertEquals(setOf(a.key, b.key), WineBridge.games(ctx).map { it.key }.toSet())
    }

    @Test fun nothingIsLeftOfAGameThatCannotBeAdded() {
        val bad = File(storage, "Bad/bad.exe").apply { parentFile!!.mkdirs(); writeText("no program") }
        assertNotNull(WineBridge.add(ctx, found(bad, "Bad"), Progress.None).error)
        assertNotNull(WineBridge.add(ctx, found(File(storage, "gone.exe"), "Gone"), Progress.None).error)
        val stop = object : Progress {
            override fun step(text: String, percent: Int) = Unit
            override fun cancelled() = true
        }
        assertTrue(WineBridge.add(ctx, found(exe(File(storage, "C/c.exe")), "C"), stop).cancelled)
        assertTrue(WineBridge.games(ctx).isEmpty())
        assertTrue(desktop().listFiles().orEmpty().isEmpty())
    }

    @Test fun aNewNameKeepsTheKey() {
        val key = add(exe(File(storage, "A/a.exe")), "A").key
        WineLibrary.edit(ctx, key) { putExtra(WineLibrary.TITLE, "New name") }
        assertEquals("New name", game(key).title)
        assertTrue(File(key).isFile)
    }

    @Test fun movingKeepsTheKeyAndTheFiles() {
        environment(2, "Second")
        val program = exe(File(storage, "A/a.exe"))
        val key = add(program, "A").key
        WineLibrary.edit(ctx, key) { putExtra("execArgs", "-x") }
        assertNull(WineLibrary.move(ctx, key, 2))
        val moved = WineLibrary.open(ctx, key)!!
        assertEquals(2, moved.container.id)
        assertEquals("-x", moved.getExtra("execArgs"))
        assertEquals(GameStatus.READY, game(key).status)
        assertEquals("Second", game(key).source)
        assertTrue(program.isFile)
        assertTrue("container_id:2" in moved.file.readText())
        assertEquals(1, WineBridge.games(ctx).size)
        // its old place is free, but its old key is not
        val other = add(exe(File(storage, "B/b.exe")), "A")
        assertNotEquals(key, other.key)
        assertNull(WineLibrary.move(ctx, key, 1))
        assertEquals(1, WineLibrary.open(ctx, key)!!.container.id)
        assertEquals(2, WineBridge.games(ctx).size)
    }

    @Test fun whatIsOnAnEnvironmentsOwnDriveStaysInIt() {
        val dir = environment(2, "Second")
        val program = exe(File(dir, ".wine/drive_c/Program Files/Foo/foo.exe"), 3)
        val key = add(program, "Foo").key
        assertEquals(2, WineLibrary.open(ctx, key)!!.container.id)
        assertNotNull(WineLibrary.move(ctx, key, 1))
        assertEquals(2, WineLibrary.open(ctx, key)!!.container.id)
    }

    @Test fun lostFilesAreSeenAndFoundAgain() {
        val program = exe(File(storage, "A/a.exe"))
        val key = add(program, "A").key
        val to = File(storage, "B/a.exe").apply { parentFile!!.mkdirs() }
        assertTrue(program.renameTo(to))
        assertEquals(GameStatus.MISSING, game(key).status)
        assertTrue(game(key).detail.isNotEmpty())
        assertNotNull(WineLibrary.setProgram(ctx, key, File(storage, "nothing.exe")))
        assertNull(WineLibrary.setProgram(ctx, key, to))
        assertEquals(GameStatus.READY, game(key).status)
    }

    @Test fun oneBrokenEntryDoesNotHideTheOthers() {
        add(exe(File(storage, "A/a.exe")), "A")
        File(desktop(), "broken.desktop").writeText("[nonsense")
        File(desktop(), "empty.desktop").writeText("")
        assertEquals(listOf("A"), WineBridge.games(ctx).map { it.title })
    }

    @Test fun nothingIsAddedWithoutAnEnvironment() {
        File(ctx.filesDir, "imagefs/home").deleteRecursively()
        assertTrue(WineBridge.needsSetup(ctx))
        assertNotNull(WineBridge.add(ctx, found(exe(File(storage, "A/a.exe")), "A"), Progress.None).error)
        assertTrue(WineBridge.games(ctx).isEmpty())
    }

    @Test fun setupStartsAgainUntilItIsDone() {
        assertFalse(WineBridge.needsSetup(ctx))
        File(ctx.filesDir, "imagefs").deleteRecursively()
        assertTrue(WineBridge.needsSetup(ctx))
        // the files are not in the app of a test: it fails, says so, and is still to be done
        assertNotNull(WineBridge.setUp(ctx, Progress.None))
        assertTrue(WineBridge.needsSetup(ctx))
        assertFalse(ContainerSessionGate.anyBusy())
    }

    @Test fun environmentsAreCopiedWithoutTheirGames() {
        val key = add(exe(File(storage, "A/a.exe")), "A").key
        val program = exe(File(WineFiles.driveC(WineLibrary.containers(ctx).single()), "Foo/foo.exe"))
        val copy = page(WineSettings.read(ctx), "win_environments", "win_env_1").first { it.key == "win_env_copy" } as com.allulator.core.Setting.Task
        val r = copy.run.run(ctx, com.allulator.core.TaskInput("Copy", null), Progress.None)
        assertTrue(r.message, r.ok)
        val all = WineLibrary.containers(ctx)
        assertEquals(listOf("Environment 1", "Copy"), all.map { it.name })
        assertTrue(File(WineFiles.driveC(all[1]), "Foo/foo.exe").isFile)
        assertTrue(program.isFile)
        assertEquals(listOf(key), WineBridge.games(ctx).map { it.key })
    }

    @Test fun environmentsInUseAreNotDeleted() {
        environment(2, "Second")
        fun delete() = (page(WineSettings.read(ctx), "win_environments", "win_env_2").first { it.key == "win_env_delete" } as com.allulator.core.Setting.Task)
            .run.run(ctx, com.allulator.core.TaskInput("", null), Progress.None)
        ContainerSessionGate.start(2)
        assertFalse(delete().ok)
        ContainerSessionGate.stop(2)
        assertTrue(delete().ok)
        assertEquals(listOf(1), WineLibrary.containers(ctx).map { it.id })
        // the last one has no such row
        assertTrue(page(WineSettings.read(ctx), "win_environments", "win_env_1").none { it.key == "win_env_delete" })
    }

    private fun page(from: List<com.allulator.core.SettingsSection>, vararg keys: String): List<com.allulator.core.Setting> =
        keys.fold(from) { at, key -> (at.flatMap { it.items }.first { it.key == key } as com.allulator.core.Setting.Page).sections.read(ctx) }.flatMap { it.items }
}
