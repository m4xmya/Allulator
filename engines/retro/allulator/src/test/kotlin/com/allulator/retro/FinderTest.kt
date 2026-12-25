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
        assertNull("another processor's", Identify.of(file("f.elf").with(elf(2, 0x20924001).also { it[18] = 40 })))
    }

    @Test fun bothKindsOfPbp() {
        Identify.of(file("A/EBOOT.PBP").with(Images.pbp(mapOf("DISC_ID" to "UCUS98632", "TITLE" to "Small"), "~PSP")))!!.let { assertEquals(Console.PSP to "Small", it.console to it.title) }
        Identify.of(file("B/EBOOT.PBP").with(Images.pbp(mapOf("DISC_ID" to "SLUS00594", "TITLE" to "Old"), "PSISOIMG0000")))!!.let { assertEquals(Console.PS1 to "SLUS-00594", it.console to it.serial) }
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
