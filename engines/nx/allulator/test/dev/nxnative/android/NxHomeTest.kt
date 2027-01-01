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
        assertTrue("scanned folder stays where it is", from.exists())
        // Single .zip import still moves the picked file to older
        val zipped = zip(File(down, "$one-copy.zip"), from)
        bring(g, zipped, false).let { assertTrue(it.message, it.ok) }
        assertFalse("picked zip does not stay outside", zipped.exists())
        assertTrue(File(home(), "older").walk().any { it.name == zipped.name })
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

    private fun leU64(hex: String): ByteArray {
        val v = java.lang.Long.parseUnsignedLong(hex, 16)
        return ByteArray(8) { i -> ((v ushr (i * 8)) and 0xffL).toByte() }
    }

    private fun ryujinxExtra(titleId: String, type: Int = 1): ByteArray = ByteArray(0x200).also { b ->
        leU64(titleId).copyInto(b, 0x00)
        b[0x20] = type.toByte()
    }

    private fun jksvMeta(titleId: String, type: Int = 1): ByteArray = ByteArray(86).also { b ->
        "JKSV".toByteArray().copyInto(b, 0x00)
        b[0x04] = 1
        leU64(titleId).copyInto(b, 0x05)
        b[0x25] = type.toByte()
    }

    @Test fun scanningAFolderFindsNestedSavesAndNeverCopiesUnrelatedFiles() {
        val d = dump("Dump of it", one, at = down)
        pack(File(down, "$one-work/android-pack"), d, one, shaders = true)
        val g = addOwn(d)

        // 1. An unrelated folder (with another game's save, mods and media) is refused and nothing is copied
        val junk = File(down, "Junk").apply { mkdirs() }
        write(File(junk, "notes.txt"), "not a save")
        write(File(junk, "clip.mp4"), "video")
        write(File(junk, "saves/$two/slot0"), "other game")
        write(File(junk, "Mods/$one/romfs/mod.bin"), "mod")
        val no = bring(g, junk, true)
        assertFalse(no.message, no.ok)
        assertFalse(NxSaves.hasSave(File(home(), "saves/$one")))
        assertTrue("junk folder stays untouched", File(junk, "notes.txt").isFile)

        // 2. Emulator NAND tree with both account save and paired device save + other game + keys
        val nand = File(down, "EmulatorBackup")
        val uid = "11223344556677889900aabbccddeeff"
        write(File(nand, "nand/user/save/0000000000000000/$uid/$one/0/game.sav"), "nand-main")
        write(File(nand, "nand/user/save/0000000000000000/${NxSaveSearch.ZERO_UID}/$one/common.dat"), "nand-dev")
        write(File(nand, "nand/user/save/0000000000000000/$uid/$two/0/other.sav"), "other")
        write(File(nand, "keys/prod.keys"), "secret")
        val fromNand = bring(g, nand, true)
        assertTrue(fromNand.message, fromNand.ok)
        assertNull(fromNand.open)
        assertEquals("nand-main", File(home(), "saves/$one/0/game.sav").readText())
        assertEquals("nand-dev", File(home(), "saves/${one}_device/common.dat").readText())
        assertFalse(File(home(), "saves/$one/keys").exists())
        assertTrue("source NAND stays intact", File(nand, "nand/user/save/0000000000000000/$uid/$one/0/game.sav").isFile)

        // Remove device save so subsequent single-part imports can be tested cleanly
        SaveStore.deleteTree(File(home(), "saves/${one}_device"))

        // 3. Ryujinx ExtraData0 + 0/ layout in subfolders
        val ryu = File(down, "RyuBackup")
        File(ryu, "bis/user/save/0000000000000001").apply { mkdirs(); File(this, "ExtraData0").writeBytes(ryujinxExtra(one, 1)) }
        write(File(ryu, "bis/user/save/0000000000000001/0/progress.bin"), "ryu-save")
        File(ryu, "bis/user/save/0000000000000002").apply { mkdirs(); File(this, "ExtraData0").writeBytes(ryujinxExtra(two, 1)) }
        write(File(ryu, "bis/user/save/0000000000000002/0/other.bin"), "other")
        val fromRyu = bring(g, ryu, true)
        assertTrue(fromRyu.message, fromRyu.ok)
        assertEquals("ryu-save", File(home(), "saves/$one/progress.bin").readText())
        assertFalse("ExtraData0 is not copied into the game's save", File(home(), "saves/$one/ExtraData0").exists())

        // 4. JKSV .nx_save_meta.bin in an arbitrarily named subfolder
        val meta = File(down, "ArbitraryRoot")
        File(meta, "sub/mystery").apply { mkdirs(); File(this, NxSaveSearch.META).writeBytes(jksvMeta(one, 1)) }
        write(File(meta, "sub/mystery/slot.sav"), "jksv-save")
        val fromMeta = bring(g, meta, true)
        assertTrue(fromMeta.message, fromMeta.ok)
        assertEquals("jksv-save", File(home(), "saves/$one/slot.sav").readText())
        assertFalse(File(home(), "saves/$one/${NxSaveSearch.META}").exists())

        // 5. A .zip hidden inside a subfolder of the picked folder
        val zipTree = File(down, "ZippedRoot")
        val src = write(File(down, "tmp-src/$one/deep.sav"), "from-zip").parentFile!!.parentFile!!
        zip(File(zipTree, "nested/archive.zip"), src)
        SaveStore.deleteTree(src)
        val fromZip = bring(g, zipTree, true)
        assertTrue(fromZip.message, fromZip.ok)
        assertEquals("from-zip", File(home(), "saves/$one/deep.sav").readText())

        // 6. An old Allulator Games/<name> backup folder (must skip game/ and shaders/ and find saves/<id>)
        val oldPhone = File(down, "OldPhone")
        val oldGame = File(oldPhone, "Games/${title(one)}")
        write(File(oldGame, ".allulator"), "nx")
        write(File(oldGame, "game/base/exefs/main"), "code")
        write(File(oldGame, "shaders/pack.tsv"), "pack")
        write(File(oldGame, "saves/$one/old-phone.sav"), "migrated")
        val fromOld = bring(g, oldPhone, true)
        assertTrue(fromOld.message, fromOld.ok)
        assertEquals("migrated", File(home(), "saves/$one/old-phone.sav").readText())
        assertFalse(File(home(), "saves/$one/game").exists())
        assertFalse(File(home(), "saves/$one/shaders").exists())

        // 7. Multiple saves in one folder open a chooser page so the user picks which one
        val multi = File(down, "JKSV")
        write(File(multi, "${title(one)}/2026-01-01/slot.sav"), "older-copy")
        write(File(multi, "${title(one)}/2026-02-01/slot.sav"), "newer-copy")
        val choose = bring(g, multi, true)
        assertTrue(choose.message, choose.ok)
        assertTrue("opens a page to pick among the found saves", choose.open != null)
        val choices = choose.open!!.sections.read(ctx).flatMap { it.items }.filterIsInstance<com.allulator.core.Setting.Task>()
        assertEquals(2, choices.size)
        val picked = choices.first { "2026-02-01" in it.title }.run.run(ctx, TaskInput("", null), Progress.None)
        assertTrue(picked.message, picked.ok)
        assertEquals("newer-copy", File(home(), "saves/$one/slot.sav").readText())
    }
}
