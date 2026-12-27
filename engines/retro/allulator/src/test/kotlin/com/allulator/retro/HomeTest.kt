package com.allulator.retro

import com.allulator.core.Found
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.PlainLinks
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.retro.Images.with
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** Each game's own folder on the phone, and the saves the person brings along. */
class HomeTest : ConsoleTest() {
    private lateinit var links: GameFolders.Links
    private val phone: File get() = android.os.Environment.getExternalStorageDirectory()

    @Before fun pcLinks() { links = GameFolders.links; GameFolders.links = PlainLinks() }
    @After fun systemLinks() { GameFolders.links = links }

    private fun picked(c: Console, dir: String = "Download", name: String = "Night Ferry (USA).${ending(c)}") = File(phone, "$dir/$name").apply { parentFile!!.mkdirs() }.with(image(c))
    private fun addIn(c: Console, f: File = picked(c)): GameRef = GameFolders.add(ctx, bridge(c), bridge(c).find(ctx, f).single(), Progress.None).let { it.game ?: throw AssertionError(it.error) }
    private fun names(dir: File) = dir.walkTopDown().filter { it.isFile && it.name != ".allulator" }.map { it.relativeTo(dir).path.replace('\\', '/') }.sorted().toList()

    @Test fun everyConsoleKeepsItsGameInOneFolder() {
        for (c in Console.entries.filter { it != Console.VITA }) {
            val f = picked(c)
            val ref = addIn(c, f)
            val home = GameFolders.of(ctx, ref.uid)!!
            assertFalse("$c", f.exists())
            assertEquals("$c", File(home, "game"), File(game(ref).path).parentFile)
            assertEquals("$c", ref.uid, Home(ctx, game(ref)).uid)
            Home(ctx, game(ref)).turn()
            // What the core saves where it always did is in the folder
            val g = game(ref); val saves = Saves(ctx, g)
            val core = when (c) {
                Console.PS2 -> File(Dirs.ps2CardsAt(ctx), "Mcd001.ps2")
                Console.PSP -> File(Dirs.pspSavesAt(ctx), "${g.serial.replace("-", "")}S0/DATA.BIN")
                Console.GAMECUBE -> File(Dirs.gcCardAt(ctx, GameCube.region(g.serial)), "${g.serial.drop(4)}-${g.serial.take(4)}-night.gci")
                Console.N3DS -> File(Dirs.n3dsTitles(ctx), "${saves.title}/data/00000001/main")
                else -> saves.card
            }.with("mine")
            assertEquals("$c", 1, names(File(home, "saves")).size)
            assertEquals("$c", "mine", saves.files().single().readText())
            States(ctx, g.id).new().with("moment")
            assertEquals("$c", 1, names(File(home, "saved moments")).size)
            core.delete()
        }
    }

    @Test fun whatAllGamesShareComesBackForTheOthers() {
        val old = add(Console.PS2, file("Old Game.iso").with(image(Console.PS2)))
        File(Dirs.ps2Cards(ctx), "Mcd001.ps2").with("everything")
        Home(ctx, game(old)).turn()
        assertEquals("everything", File(Dirs.ps2CardsAt(ctx), "Mcd001.ps2").readText())
        // Another game with a folder has a copy of the card, and writes only to that
        Library.remove(ctx, old.key)
        val new = addIn(Console.PS2)
        val home = GameFolders.of(ctx, new.uid)!!
        Home(ctx, game(new)).turn()
        File(Dirs.ps2CardsAt(ctx), "Mcd001.ps2").let { assertEquals("everything", it.readText()); it.writeText("new") }
        assertEquals("new", File(home, "saves/Mcd001.ps2").readText())
        assertEquals("everything", File(Dirs.ps2Cards(ctx), "Mcd001.ps2").readText())
        // And the old one finds its own again
        Home(ctx, game(new).copy(id = "ps2-other")).turn()
        assertNull(GameFolders.links.read(Dirs.ps2CardsAt(ctx)))
        assertEquals("everything", File(Dirs.ps2CardsAt(ctx), "Mcd001.ps2").readText())
        assertEquals("new", File(home, "saves/Mcd001.ps2").readText())
    }

    @Test fun aGameOfTheLibraryMovesWithItsSaves() {
        val f = picked(Console.GBA)
        val ref = add(Console.GBA, f)
        Saves(ctx, game(ref)).card.with(ByteArray(65536) { 3 })
        States(ctx, ref.key).place.with("left")
        assertTrue(Saves(ctx, game(ref)).bring(file("x.sav").with(ByteArray(65536) { 4 })).ok)   // now there is an older one
        val (now, wrong) = GameFolders.moveIn(ctx, bridge(Console.GBA), ref, Progress.None)
        assertNull(wrong)
        assertEquals("its settings and picture are known by this", ref.uid, now!!.uid)
        val home = GameFolders.of(ctx, ref.uid)!!
        assertEquals(listOf("game/${f.name}", "saved moments/left.state", "saves/card.srm"), names(home).filter { !it.startsWith("older/") })
        assertEquals(4, Saves(ctx, game(now)).card.readBytes()[9].toInt())
        assertEquals(1, Saves(ctx, game(now)).older().size)
        assertTrue(States(ctx, now.key).place.isFile)
        assertTrue(bridge(Console.GBA).play(ctx, now) !is com.allulator.core.Launch.Blocked)
    }

    @Test fun tracksComeAlongAndOtherGamesStay() {
        val dir = File(phone, "Roms").apply { mkdirs() }
        File(dir, "Night Ferry.bin").with(image(Console.PS1))
        val cue = File(dir, "Night Ferry.cue").with("FILE \"Night Ferry.bin\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n")
        File(dir, "Other.gba").with(image(Console.GBA))
        val ref = addIn(Console.PS1, cue)
        assertEquals(listOf("Night Ferry.bin", "Night Ferry.cue"), names(File(GameFolders.of(ctx, ref.uid)!!, "game")))
        assertEquals(listOf("Other.gba"), names(dir))
    }

    private fun GameRef.import(folder: Boolean, from: File) = (bridge(Console.entries.first { it.id == engine }).importSave(ctx, this, folder) as Setting.Task).let { t ->
        assertEquals(if (folder) "Import save folder" else "Import save", t.title)
        assertEquals(folder, t.pick!!.folder)
        t.run(from)
    }

    @Test fun aSaveFolderOfAnotherEmulatorIsBroughtIn() {
        val ref = addIn(Console.GBA)
        val from = File(phone, "RetroArch/saves").apply { mkdirs() }
        File(from, "Other Game.srm").with(ByteArray(32768) { 1 })
        val own = File(from, "Night Ferry (USA).srm").with(ByteArray(32768) { 7 })
        assertTrue(ref.import(true, from).ok)
        val home = GameFolders.of(ctx, ref.uid)!!
        assertEquals(7, File(home, "saves/card.srm").readBytes()[5].toInt())
        // It does not stay outside, and the other game's does
        assertFalse(own.exists())
        assertEquals(listOf("Other Game.srm"), names(from))
        assertEquals(1, names(File(home, "older")).size)
        // A single file, over the one that is there: that one can be had again
        val single = File(phone, "Download/b.sav").with(ByteArray(32768) { 9 })
        assertTrue(ref.import(false, single).ok)
        assertFalse(single.exists())
        assertEquals(9, File(home, "saves/card.srm").readBytes()[5].toInt())
        assertTrue(Saves(ctx, game(ref)).bring(Saves(ctx, game(ref)).older().single()).ok)
        assertEquals(7, File(home, "saves/card.srm").readBytes()[5].toInt())
    }

    @Test fun savesOfManyGamesAreNotGuessed() {
        val g = Saves(ctx, game(add(Console.GBC)))
        val from = File(phone, "saves").apply { mkdirs() }
        for (n in listOf("A", "B")) File(from, "$n.sav").with(ByteArray(8192) { 2 })
        assertTrue("several games" in g.bring(from).message)
        assertTrue(g.files().isEmpty())
        assertTrue("no saves for this game" in g.bring(File(phone, "none").apply { mkdirs() }).message)
        // without a folder of its own the picked file stays where it is
        assertTrue(g.bring(File(from, "A.sav")).ok)
        assertTrue(File(from, "A.sav").isFile)
    }

    @Test fun foldersOfTheConsolesThemselves() {
        val psp = addIn(Console.PSP)
        val id = game(psp).serial.replace("-", "")
        File(phone, "PSP/SAVEDATA/${id}S1/DATA.BIN").with("psp"); File(phone, "PSP/SAVEDATA/ULES99999/DATA.BIN").with("other")
        assertTrue(psp.import(true, File(phone, "PSP/SAVEDATA/${id}S1")).ok)
        assertEquals("psp", File(GameFolders.of(ctx, psp.uid)!!, "saves/${id}S1/DATA.BIN").readText())
        assertTrue(File(phone, "PSP/SAVEDATA/ULES99999/DATA.BIN").isFile)

        // the 3DS' own save manager names its folders by a part of the game's number
        val n3ds = addIn(Console.N3DS)
        val low = Saves(ctx, game(n3ds)).title!!.substringAfter('/')
        File(phone, "Checkpoint/saves/0x%05X Night Ferry/20260101/main".format(low.toLong(16) shr 8)).with("3ds")
        assertTrue(n3ds.import(true, File(phone, "Checkpoint")).ok)
        assertEquals("3ds", File(GameFolders.of(ctx, n3ds.uid)!!, "saves/00000001/main").readText())
    }

    @Test fun oneCartridgesMemoriesAreBroughtInTogether() {
        val g = Saves(ctx, game(add(Console.N64)))
        g.card.with(ByteArray(0x48800) { 1 })
        val from = File(phone, "n64").apply { mkdirs() }
        File(from, "Night Ferry.eep").with(ByteArray(512) { 5 }); File(from, "Night Ferry.fla").with(ByteArray(0x20000) { 6 })
        assertTrue(g.bring(from).ok)
        assertEquals(listOf(5, 6), listOf(0, 0x28800).map { g.card.readBytes()[it].toInt() })
    }
}
