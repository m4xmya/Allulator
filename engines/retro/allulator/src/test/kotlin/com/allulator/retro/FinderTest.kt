package com.allulator.retro

import com.allulator.retro.Images.with
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FinderTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun file(name: String) = File(tmp.root, name)
    private fun search(f: File = tmp.root) = Finder.search(f, System.currentTimeMillis() + 20_000)

    @Test fun eachDiscTellsItsConsole() {
        for (size in listOf(2352, 2448)) Identify.of(file("a$size.bin").with(Images.raw(Images.iso(mapOf("SYSTEM.CNF" to "BOOT=cdrom:\\SCES_123.45;1".toByteArray())), size)))!!.let {
            assertEquals(Console.PS1 to "SCES-12345", it.console to it.serial)
        }
        Identify.of(file("b.iso").with(Images.ps2()))!!.let { assertEquals(Console.PS2 to "SLUS-20963", it.console to it.serial) }
        Identify.of(file("c.iso").with(Images.psp()))!!.let {
            assertEquals(listOf(Console.PSP, "ULUS10041", "Night Ferry"), listOf(it.console, it.serial, it.title))
            assertArrayEquals(Images.PNG, it.icon)
        }
        assertEquals(Console.PS1, Identify.of(file("d.img").with(Images.raw(Images.iso(mapOf("PSX.EXE" to ByteArray(100))))))!!.console)
    }

    @Test fun packedImagesAreRead() {
        for (zso in listOf(false, true)) {
            val it = Identify.of(file(if (zso) "a.zso" else "a.cso").with(Images.cso(if (zso) Images.ps2() else Images.psp(), zso)))!!
            assertEquals(if (zso) Console.PS2 else Console.PSP, it.console)
            assertEquals(if (zso) "SLUS-20963" else "ULUS10041", it.serial)
        }
    }

    @Test fun lz4RepeatsWhatWasBefore() =
        // "ab", then six more from two back, then "c"
        assertEquals("ababababc", String(Lz4.unpack(byteArrayOf(0x22, 'a'.code.toByte(), 'b'.code.toByte(), 2, 0, 0x10, 'c'.code.toByte()), 9)))

    @Test fun programsTellTheirConsole() {
        val exe = "PS-X EXE".toByteArray().copyOf(4096)
        assertEquals(Console.PS1, Identify.of(file("a.exe").with(exe))!!.console)
        assertNull("a Windows program is none of ours", Identify.of(file("b.exe").with("MZ".toByteArray().copyOf(4096))))
        fun elf(type: Int, flags: Int) = ByteArray(4096).also { b ->
            byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 1, 1).copyInto(b)
            b[16] = type.toByte(); b[17] = (type shr 8).toByte(); b[18] = 8
            for (i in 0..3) b[36 + i] = (flags shr (8 * i)).toByte()
        }
        assertEquals(Console.PS2, Identify.of(file("c.elf").with(elf(2, 0x20924001)))!!.console)
        assertEquals(Console.PSP, Identify.of(file("d.elf").with(elf(2, 0x10A23001)))!!.console)
        assertEquals(Console.PSP, Identify.of(file("e.prx").with(elf(0xFFA0, 0)))!!.console)
        assertNull("another processor's", Identify.of(file("f.elf").with(elf(2, 0x20924001).also { it[18] = 62 })))
        assertEquals(Console.N3DS, Identify.of(file("g.elf").with(elf(2, 0).also { it[18] = 40 }))!!.console)
        assertEquals(Console.GAMECUBE, Identify.of(file("h.elf").with(elf(2, 0).also { it[5] = 2; it[18] = 0; it[19] = 20 }))!!.console)
    }

    @Test fun bothKindsOfPbp() {
        Identify.of(file("A/EBOOT.PBP").with(Images.pbp(mapOf("DISC_ID" to "UCUS98632", "TITLE" to "Small"), "~PSP")))!!.let { assertEquals(Console.PSP to "Small", it.console to it.title) }
        Identify.of(file("B/EBOOT.PBP").with(Images.pbp(mapOf("DISC_ID" to "SLUS00594", "TITLE" to "Old"), "PSISOIMG0000")))!!.let { assertEquals(Console.PS1 to "SLUS-00594", it.console to it.serial) }
    }

    // ---- cartridges ----

    @Test fun eachCartridgeTellsItsConsole() {
        for ((order, ending) in listOf(0 to "z64", 1 to "v64", 3 to "n64", 0 to "bin")) Identify.of(file("a.$ending").with(Images.n64(order = order)))!!.let { assertEquals(ending, Console.N64 to "NTEE", it.console to it.serial) }
        assertEquals(Console.GBC, Identify.of(file("a.gb").with(Images.gb()))!!.console)
        Identify.of(file("a.gba").with(Images.gba()))!!.let { assertEquals(Console.GBA to "ANFE", it.console to it.serial) }
        Identify.of(file("a.nds").with(Images.ds()))!!.let {
            assertEquals(listOf(Console.DS, "ANFE", "Night Ferry"), listOf(it.console, it.serial, it.title))
            val p = android.graphics.BitmapFactory.decodeByteArray(it.icon, 0, it.icon!!.size)
            assertEquals(192, p.width)
            assertEquals(listOf(0xFFFF0000.toInt(), 0), listOf(p.getPixel(5, 5), p.getPixel(6, 5)))
        }
        Identify.of(file("a.3ds").with(Images.n3ds()))!!.let {
            assertEquals(listOf(Console.N3DS, "CTR-P-ANFE", "Night Ferry", null), listOf(it.console, it.serial, it.title, it.problem))
            val p = android.graphics.BitmapFactory.decodeByteArray(it.icon, 0, it.icon!!.size)
            assertEquals(listOf(192, 0xFF0000FF.toInt(), 0xFF000000.toInt()), listOf(p.width, p.getPixel(4, 0), p.getPixel(0, 4)))
        }
        assertEquals(0x0004000000ABCD00, Cartridges.title(file("a.3ds")))
        for (e in listOf("z64", "nds", "3ds", "gb", "gba", "gcm", "dol")) assertNull(e, Identify.of(file("noise.$e").with(ByteArray(70_000) { (it * 7).toByte() })))
    }

    @Test fun whatCannotBePlayedSaysWhy() {
        assertTrue("encrypted" in Identify.of(file("a.3ds").with(Images.n3ds(open = false)))!!.problem!!)
        assertTrue(".cia" in Identify.of(file("a.cia").with(byteArrayOf(0x20, 0x20, 0, 0, 0, 0, 0, 0).copyOf(4096)))!!.problem!!)
        assertTrue("Wii" in Identify.of(file("a.iso").with(Images.gc(wii = true)))!!.problem!!)
        assertTrue("Wii" in Identify.of(file("a.wbfs").with("WBFS".toByteArray().copyOf(4096)))!!.problem!!)
        assertTrue("2 games" in Identify.of(file("two.zip").with(Images.zip(mapOf("a.gb" to Images.gb(), "b.gba" to Images.gba()))))!!.problem!!)
    }

    @Test fun gameCubeDiscsInAllTheirForms() {
        for ((name, data) in mapOf("a.iso" to Images.gc(), "a.gcm" to Images.gc(), "a.rvz" to Images.rvz(), "a.gcz" to Images.gcz(), "a.ciso" to Images.ciso(), "a.tgc" to Images.tgc()))
            Identify.of(file(name).with(data))!!.let { assertEquals(name, listOf(Console.GAMECUBE, "GNFE01", null), listOf(it.console, it.serial, it.problem)) }
        assertEquals(Console.GAMECUBE, Identify.of(file("a.dol").with(Images.dol()))!!.console)
        assertEquals("a PSP disc has the same ending", Console.PSP, Identify.of(file("b.ciso").with(Images.cso(Images.psp())))!!.console)
    }

    @Test fun packedCartridgesAreUnpackedOnce() {
        val zip = file("Night Ferry.zip").with(Images.zip(mapOf("readme.txt" to "x".toByteArray(), "Night Ferry.gba" to Images.gba())))
        assertEquals(Console.GBA, Identify.of(zip)!!.console)
        assertNull(Identify.of(file("holiday.zip").with(Images.zip(mapOf("photo.jpg" to ByteArray(99))))))
        val out = Packed.unpack(zip, file("out"), "id")
        assertEquals("id.gba", out.name)
        assertArrayEquals(Images.gba(), out.readBytes())
        out.setLastModified(System.currentTimeMillis() + 60_000)
        val then = out.lastModified()
        Packed.unpack(zip, file("out"), "id")
        assertEquals("not again", then, out.lastModified())
    }

    @Test fun cheatsAreReadAsPeopleWriteThem() {
        val text = "Many lives\n8011A5D0 0063\n8011A5D2 0063\n\nNo name before the next one\n01FF16D0+010138CD\n"
        assertEquals(listOf("8011A5D0 0063+8011A5D2 0063", "01FF16D0+010138CD"), Cheats.joined(text))
        assertEquals(listOf("00A-17B-C49"), Cheats.joined("00a-17b-c49"))
        assertEquals("[ActionReplay]\n\$One\n04003E90 38600001\n[ActionReplay_Enabled]\n\$One\n[Gecko]\n\$Two\n04003E94 4E800020\n[Gecko_Enabled]\n\$Two\n",
            Cheats.gameCube("\$One [Somebody]\n04003E90 38600001", "Two\n*a note\n04003E94 4E800020"))
        assertEquals("[Two]\n*citra_enabled\n00000000 00000001\n", Cheats.n3ds("[Two]\n00000000 00000001"))
        assertEquals("", Cheats.gameCube("only words", ""))
    }

    @Test fun whatIsNoGameIsLeft() {
        file("notes.txt").with("hello")
        file("holiday.iso").with(Images.iso(mapOf("PHOTO.JPG" to ByteArray(9))))
        file("broken.cso").with("CISO")
        file("empty.bin").with("")
        file("noise.bin").with(ByteArray(100_000) { (it * 7).toByte() })
        assertEquals(emptyList<Any>(), search())
    }

    /** A disc of several files is one game, and so is a game on several discs. */
    @Test fun oneGameIsOneHit() {
        file("Ridge/Ridge (Track 1).bin").with(Images.ps1())
        file("Ridge/Ridge (Track 2).bin").with(ByteArray(9000))
        file("Ridge/Ridge.cue").with("FILE \"Ridge (Track 1).bin\" BINARY\n  TRACK 01 MODE2/2352\nFILE \"Ridge (Track 2).bin\" BINARY\n  TRACK 02 AUDIO\n")
        for (i in 1..3) file("Long Tale, The (USA) (Disc $i).bin").with(Images.ps1("SLUS_010.0$i"))
        val hits = search()
        assertEquals(listOf("Ridge", "The Long Tale"), hits.map { it.title }.sorted())
        val tale = hits.first { it.discs.isNotEmpty() }
        assertEquals((1..3).map { "Long Tale, The (USA) (Disc $it).bin" }, tale.discs.map { it.name })
        assertEquals("Ridge.cue", hits.first { it.discs.isEmpty() }.file.name)
        // The same from one of its files
        assertEquals("Ridge.cue", search(file("Ridge/Ridge (Track 1).bin")).single().file.name)
        assertEquals(3, search(file("Long Tale, The (USA) (Disc 2).bin")).single().discs.size)
    }

    @Test fun aPlaylistStandsForItsDiscs() {
        for (i in 1..2) file("D$i.bin").with(Images.ps1())
        file("Tale.m3u").with("#EXTM3U\nD1.bin\nD2.bin\n")
        assertEquals(listOf("Tale.m3u"), search().map { it.file.name })
    }

    /** The PSP's core reads no playlists. */
    @Test fun discsOfAPspGameAreGamesOfTheirOwn() {
        for (i in 1..2) file("Two (Disc $i).iso").with(Images.psp("Two $i"))
        assertEquals(listOf(0, 0), search().map { it.discs.size })
    }

    @Test fun titlesAreForPeople() {
        val want = mapOf("Legend of Dragoon, The (USA) (Disc 1).chd" to "The Legend of Dragoon", "Crash_Bandicoot_[SCUS-94900].bin" to "Crash Bandicoot", "Ape Escape.iso" to "Ape Escape",
            "Final Fantasy IX (Europe) (Disc 2 of 4).cue" to "Final Fantasy IX", "R-Type Delta.bin" to "R-Type Delta", "(2001).iso" to "(2001)", "CD Player.bin" to "CD Player")
        for ((from, title) in want) assertEquals(title, Finder.title(from))
    }

    @Test fun ps2NamesComeFromTheList() {
        val list = "SLUS-20962:\n  name: \"Other\"\nSLUS-20963:\n  name: \"Zone of Night\"  # a note\n  region: \"NTSC-U\"\nSLPS-1:\n  name: \"夜\"\n  name-sort: \"よる\"\n  name-en: \"Night [Disc 1 of 2]\"\nSLPS-2:\n  region: \"NTSC-J\"\n".lines()
        fun of(serial: String) = Ps2Names.of(list.asSequence(), serial)
        assertEquals("Zone of Night", of("SLUS-20963"))
        assertEquals("Night", of("SLPS-1"))
        assertNull(of("SLPS-2"))
        assertNull(of("SLES-9"))
    }

    @Test fun theLibraryKeepsWhatItIsGiven() {
        val g = Game("ps1-1", Console.PS1, "/a/b.cue", "Tüte \"x\"", "SLUS-1", "Mine", listOf("/a/1.bin", "/a/2.bin"))
        assertEquals(listOf(g), Library.parse(Library.text(listOf(g))))
        assertEquals("Mine", g.shown)
        assertEquals(emptyList<Game>(), Library.parse("""[{"id":"x","console":"later","path":"/p","title":"t"}]"""))
    }

    /** A game that was moved and added again keeps its entry, and with it its settings and saves. */
    @Test fun aMovedGameIsTheSameGame() {
        val here = file("here.bin").with("x").path
        val gone = Game("ps1-1", Console.PS1, file("gone.bin").path, "One", "SLUS-1")
        val there = Game("ps1-2", Console.PS1, here, "Two", "SLUS-2")
        fun same(g: Game) = Library.same(listOf(gone, there), g)?.id
        assertEquals("ps1-1", same(Game("n", Console.PS1, "/new", "One!", "SLUS-1")))
        assertEquals("ps1-2", same(Game("n", Console.PS1, here, "Other", "SLUS-9")))
        assertNull("its files are still there: this is another copy", same(Game("n", Console.PS1, "/new", "Two", "SLUS-2")))
        assertNull(same(Game("n", Console.PS2, "/new", "One", "SLUS-1")))
    }

    @Test fun everyEndingIsShownInTheFileList() {
        val shell = File("../../../shell/src/main/java/com/allulator/shell/add/Files.kt").readText()
        for (e in Identify.endings) assertTrue(".$e", "\".$e\"" in shell)
        assertNotNull(Identify.endings)
    }
}
