package com.allulator.core

import android.content.Context
import android.os.Environment
import org.robolectric.RuntimeEnvironment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class GameFoldersTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()
    private val phone: File get() = Environment.getExternalStorageDirectory()
    private fun file(path: String, text: String = path) = File(phone, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun tree(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path.replace('\\', '/') }.sorted().toList()
    private lateinit var links: GameFolders.Links

    @Before fun pcLinks() { links = GameFolders.links; GameFolders.links = PlainLinks() }
    @After fun back() { GameFolders.links = links }

    /** Knows a game by its ending, and keeps its saves in the app until it is settled. */
    private inner class Engine(override val id: EngineId = EngineId.PS1, val fails: Boolean = false) : GameEngine {
        val all = LinkedHashMap<String, GameRef>()
        val inside = File(ctx.filesDir, "engine/${id.key}")
        override val hasFolders get() = true
        override fun games(ctx: Context) = all.values.toList()
        override fun find(ctx: Context, picked: File) = listOf(Found(id, picked.path, picked.nameWithoutExtension))
        override fun filesOf(ctx: Context, found: Found) = if (all.values.any { it.key == found.path }) emptyList() else File(found.path).let { f -> listOf(f, File(f.path.replace(".cue", ".bin"))).distinct().filter { it.exists() } }
        override fun filesOf(ctx: Context, game: GameRef) = File(game.key).let { f -> listOf(f, File(f.path.replace(".cue", ".bin"))).distinct().filter { it.exists() } }
        override fun add(ctx: Context, found: Found, progress: Progress): AddResult = if (fails) AddResult.failed("no") else AddResult.added(ref(found.path, found.title))
        private fun ref(path: String, title: String) = GameRef(id, path, title, "", 0, GameStatus.READY).also { all[path] = it }
        override fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef? { all.remove(game.key); return ref(moved.now(File(game.key)).path, game.title) }
        override fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? { GameFolders.link(File(inside, game.title), File(folder, GameFolders.SAVES), folder); return null }
        override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? { all.remove(game.key); return null }
        override fun play(ctx: Context, game: GameRef) = Launch.Blocked("")
        override fun gameSettings(ctx: Context, game: GameRef) = emptyList<SettingsSection>()
    }

    private fun Engine.add(f: File, title: String = "Night: Ferry") = GameFolders.add(ctx, this, Found(id, f.path, title), Progress.None)

    @Test fun aNewGameGetsAFolderWithEverythingInIt() {
        val e = Engine()
        file("Download/other.iso")
        val cue = file("Download/ferry.cue"); file("Download/ferry.bin")
        File(e.inside, "Night: Ferry".replace(":", "")).mkdirs()
        val game = e.add(cue, "Night Ferry").game!!
        val home = File(phone, "Games/Night Ferry")
        assertEquals(home, GameFolders.of(ctx, game.uid))
        assertEquals(File(home, "game/ferry.cue").path, game.key)
        assertEquals(listOf(".allulator", "game/ferry.bin", "game/ferry.cue"), tree(home))
        assertEquals(listOf("other.iso"), tree(File(phone, "Download")))
        // what the engine writes inside the app is in the folder, and the other way round
        File(e.inside, "Night Ferry/slot1.sav").writeText("one")
        assertEquals("one", File(home, "saves/slot1.sav").readText())
    }

    @Test fun aGameThatIsAddedAgainFindsItsSaves() {
        val e = Engine()
        val game = e.add(file("a.iso"), "Glass Garden").game!!
        val home = GameFolders.of(ctx, game.uid)!!
        File(e.inside, "Glass Garden/slot1.sav").writeText("one")
        // The app is installed anew: nothing of it is left, and the game is picked where it is
        GameFolders.forget(ctx, game.uid)
        GameFolders.links.remove(File(e.inside, "Glass Garden"))
        val again = Engine().add(File(game.key), "Glass Garden").game!!
        assertEquals(home, GameFolders.of(ctx, again.uid))
        assertEquals("one", File(e.inside, "Glass Garden/slot1.sav").readText())
        // Removed with its files: a new copy of it takes the folder again. Another engine's game of that name does not
        GameFolders.forget(ctx, again.uid)
        File(home, "game").deleteRecursively()
        GameFolders.links.remove(File(e.inside, "Glass Garden"))
        val mac = Engine(EngineId.MACOS).add(file("b.iso"), "Glass Garden").game!!
        assertEquals(File(phone, "Games/Glass Garden (Mac)"), GameFolders.of(ctx, mac.uid))
        val third = Engine().add(file("c.iso"), "Glass Garden").game!!
        assertEquals(home, GameFolders.of(ctx, third.uid))
        assertEquals("one", File(e.inside, "Glass Garden/slot1.sav").readText())
    }

    @Test fun whatCannotBeAddedIsWhereItWas() {
        val f = file("Download/a.iso")
        assertEquals("no", Engine(fails = true).add(f).error)
        assertTrue(f.isFile)
        assertFalse(File(phone, "Games/Night Ferry").exists())
        val d = file("Games/Moon/data/x.bin")
        assertEquals("no", Engine(fails = true).add(d.parentFile!!.parentFile!!, "Moon").error)
        assertEquals(listOf("data/x.bin"), tree(File(phone, "Games/Moon")))
    }

    @Test fun aFolderThatThePersonMadeIsTaken() {
        // the game is the folder
        file("Games/Moon/data/x.bin")
        val a = Engine().add(File(phone, "Games/Moon"), "Moon").game!!
        assertEquals(File(phone, "Games/Moon/game").path, a.key)
        assertEquals(listOf(".allulator", "game/data/x.bin"), tree(File(phone, "Games/Moon")))
        // the game is in a folder of its name; one with many games is no such folder
        file("Games/Sun/notes.txt")
        assertEquals(File(phone, "Games/Sun/game/sun.iso").path, Engine().add(file("Games/Sun/sun.iso"), "Sun").game!!.key)
        file("Games/All of them/other.iso")
        assertEquals(File(phone, "Games/Star/game/star.iso").path, Engine().add(file("Games/All of them/star.iso"), "Star").game!!.key)
    }

    @Test fun aGameOfTheLibraryMovesWhenAsked() {
        val e = Engine()
        val f = file("Roms/a.iso")
        val old = e.also { it.add(ctx, Found(e.id, f.path, "Old Town"), Progress.None) }.games(ctx).single()
        File(e.inside, "Old Town/slot.sav").apply { parentFile!!.mkdirs(); writeText("mine") }
        assertTrue(GameFolders.offers(ctx, e, old))
        // picked again it is only found, not moved
        assertEquals(old.key, e.add(f, "Old Town").game!!.key)
        assertTrue(f.isFile && GameFolders.of(ctx, old.uid) == null && !File(phone, "Games/Old Town").exists())
        val (now, wrong) = GameFolders.moveIn(ctx, e, old, Progress.None)
        assertNull(wrong)
        val home = File(phone, "Games/Old Town")
        assertEquals(File(home, "game/a.iso").path, now!!.key)
        assertEquals("mine", File(home, "saves/slot.sav").readText())
        assertEquals("mine", File(e.inside, "Old Town/slot.sav").readText())
        assertFalse(GameFolders.offers(ctx, e, now))
    }

    @Test fun nothingIsWrittenOver() {
        val home = File(phone, "Games/X")
        file("Games/X/saves/slot.sav", "from the folder")
        val inside = File(ctx.filesDir, "in/x").apply { mkdirs(); File(this, "slot.sav").writeText("from the app") }
        GameFolders.link(inside, File(home, "saves"), home)
        assertEquals("from the folder", File(inside, "slot.sav").readText())
        assertEquals("from the app", File(home, "older").walkTopDown().single { it.isFile }.readText())
        // the way of another game is turned, and its saves are not touched
        val other = File(phone, "Games/Y")
        GameFolders.link(inside, File(other, "saves"), other)
        assertEquals(0, inside.list()!!.size)
        assertEquals("from the folder", File(home, "saves/slot.sav").readText())
        // deleting what holds a way leaves what it leads to
        assertTrue(GameFolders.wipe(inside.parentFile!!))
        assertTrue(File(home, "saves/slot.sav").isFile && File(other, "saves").isDirectory)
    }

    @Test fun whatWasPickedDoesNotStayOutside() {
        val home = File(phone, "Games/X").apply { mkdirs() }
        GameFolders.set(ctx, "ps1:x", home)
        val a = file("Download/old/deep/a.sav"); val other = file("Download/old/other game.sav")
        GameFolders.putAway(ctx, "ps1:x", listOf(a))
        assertFalse(a.exists() || a.parentFile!!.exists())
        assertTrue(other.isFile)
        assertEquals(1, tree(File(home, "older")).size)
        // without a folder, and for what is in one, nothing moves
        GameFolders.putAway(ctx, "ps1:unknown", listOf(other))
        val own = file("Games/X/saves/b.sav")
        GameFolders.putAway(ctx, "ps1:x", listOf(own))
        assertTrue(other.isFile && own.isFile)
    }

    @Test fun anotherStorageIsCopiedAndCompared() {
        // Inside a folder that is a file no move works at once; the copy does not either, and the first one stays
        val from = file("Download/a.iso", "data")
        file("wall", "a file")
        assertNotNull(runCatching { GameFolders.move(from, File(phone, "wall/x/a.iso")) }.exceptionOrNull())
        assertEquals("data", from.readText())
        val there = file("b.iso", "other")
        assertNotNull(runCatching { GameFolders.move(from, there) }.exceptionOrNull())
        assertEquals("other", there.readText())
    }

    @Test fun names() {
        assertEquals("Zelda Tears of the Kingdom", GameFolders.safe("Zelda: Tears of the Kingdom"))
        assertEquals("Game", GameFolders.safe("..."))
        assertEquals("A B", GameFolders.safe(" A/\\B. "))
        assertNotEquals("", GameFolders.safe("x".repeat(300)))
        assertEquals(80, GameFolders.safe("x".repeat(300)).length)
        assertNull(GameFolders.around(File(phone, "Games/X/x.iso")))
        assertEquals(File(phone, "Games/X"), GameFolders.around(File(phone, "Games/X/game/sub/x.iso")))
    }
}
