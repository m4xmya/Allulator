package dev.nxnative.android

import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Progress
import com.allulator.core.TaskInput
import com.allulator.core.TaskResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A Switch 2 game in a folder of its own. */
class NxHomeTest : NxTest() {
    private val down get() = File(storage, "Download").apply { mkdirs() }
    private fun home(id: String = one) = File(folder, GameFolders.safe(title(id)))
    private fun addOwn(f: File): GameRef = GameFolders.add(ctx, NxBridge, find(f).single(), Progress.None).also { assertNull(it.error) }.game!!
    private fun card() = Game.load(ctx).single()
    private fun write(f: File, text: String) = f.apply { parentFile!!.mkdirs(); writeText(text) }
    private fun bring(g: GameRef, from: File, dir: Boolean): TaskResult = NxBridge.importSave(ctx, g, dir)!!.run.run(ctx, TaskInput("", from.path), Progress.None)

    @Test fun aNewGameMovesInAndIsPreparedThere() {
        val d = dump("Dump of it", one, at = down)
        val g = addOwn(d)
        assertFalse(d.exists())
        assertEquals(File(home(), "game").path, card().gameDir)
        assertEquals("one preparation is started", 1, asked().size)
        assertEquals("and writes into the folder", File(home(), "shaders").path, AppStorage.pack(ctx, one).path)
        assertEquals(File(home(), "saves/$one"), Folders.save(ctx, card()))
        assertEquals(home(), GameFolders.of(ctx, g.uid))
        assertEquals(File(home(), "save-backups/$one"), SaveUi.backups(card()))
    }

    @Test fun whatWasPreparedBesideItComesAlong() {
        val d = dump("Dump of it", one, at = down)
        pack(File(down, "$one-work/android-pack"), d, one, shaders = true)
        val g = addOwn(d)
        assertTrue(File(home(), "shaders/pack.tsv").isFile)
        assertEquals(now(g.key).detail + " " + card().packDir, GameStatus.READY, now(g.key).status)
        assertTrue(asked().isEmpty())
        // Taken out and added again from its folder: all is there
        write(File(home(), "saves/$one/slot"), "mine")
        assertNull(NxBridge.remove(ctx, now(g.key), false))
        GameFolders.forget(ctx, g.uid)
        val again = addOwn(File(home(), "game"))
        assertEquals(GameStatus.READY, now(again.key).status)
        assertEquals("mine", File(Folders.save(ctx, card()), "slot").readText())
    }

    @Test fun aGameOfTheLibraryMovesWhenAsked() {
        val d = dump("Dump of it", one, at = down)
        pack(ownPack(one), d, one, shaders = true)
        val g = add(d).also { asked() }
        NxBridge.rename(ctx, g, "My name")
        write(File(AppStorage.save(ctx, one), "slot"), "one")
        write(File(SaveStore.device(AppStorage.save(ctx, one)), "machine"), "device")
        write(File(SaveUi.backups(card()), "20260101-000000/x"), "backup")
        assertTrue(GameFolders.offers(ctx, NxBridge, now(g.key)))
        val (moved, wrong) = GameFolders.moveIn(ctx, NxBridge, now(g.key), Progress.None)
        assertNull(wrong)
        assertNotEquals("the place is part of its name in the list", g.key, moved!!.key)
        val dir = GameFolders.of(ctx, moved.uid)!!
        val c = card()
        assertEquals(File(dir, "game").path, c.gameDir)
        assertEquals(File(dir, "shaders").path, c.packDir)
        assertEquals("one", File(dir, "saves/$one/slot").readText())
        assertEquals("device", File(dir, "saves/${one}_device/machine").readText())
        assertTrue(File(dir, "save-backups/$one/20260101-000000/x").isFile)
        assertFalse(AppStorage.packs(ctx).listFiles().orEmpty().any { it.name == one })
        assertEquals("My name", now(moved.key).title)
        assertEquals(GameStatus.READY, now(moved.key).status)
        assertFalse(GameFolders.offers(ctx, NxBridge, moved))
    }

    @Test fun aGameThatIsBeingPreparedStays() {
        val g = add(dump("Dump of it", one, at = down))
        asked(); preparing(true)
        val (moved, wrong) = GameFolders.moveIn(ctx, NxBridge, g, Progress.None)
        assertNull(moved)
        assertTrue(wrong!!.contains("being prepared"))
        assertEquals(File(down, "Dump of it").path, card().gameDir)
        assertFalse(File(folder, GameFolders.safe(title(one))).exists())
    }

    @Test fun savesAndShadersThatArePickedMoveIn() {
        val d = dump("Dump of it", one, at = down)
        pack(File(down, "$one-work/android-pack"), d, one, shaders = true)
        val g = addOwn(d)
        write(File(Folders.save(ctx, card()), "slot"), "old")
        val from = write(File(down, "from another/slot"), "new").parentFile!!
        bring(g, from, true).let { assertTrue(it.message, it.ok) }
        assertEquals("new", File(home(), "saves/$one/slot").readText())
        assertFalse("it does not stay outside", from.exists())
        assertTrue(File(home(), "older").walk().any { it.name == "slot" })
        // Shaders, as a folder of prepared data
        val other = pack(File(down, "pack"), File(home(), "game"), one, shaders = true)
        write(File(other, "shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}/mark"), "x")
        NxPacks.importData(ctx, g.key, other) {}.let { assertTrue(it.message, it.ok) }
        assertEquals(File(home(), "shaders").path, card().packDir)
        assertFalse(other.exists())
        assertEquals(emptyList<String>(), home().list()!!.filter { it.contains("partial") || it.contains("replaced") })
        // It goes with the game; the saves do not
        assertTrue(NxBridge.removableFiles(ctx, now(g.key))!!.contains("Its prepared data"))
        assertNull(NxBridge.remove(ctx, now(g.key), true))
        assertFalse(File(home(), "shaders").exists())
        assertTrue(File(home(), "game").isDirectory)
        assertEquals("new", File(home(), "saves/$one/slot").readText())
    }
}
