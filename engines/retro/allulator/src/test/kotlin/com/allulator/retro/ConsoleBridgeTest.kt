package com.allulator.retro

import android.app.ApplicationExitInfo
import com.allulator.core.GameStatus
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.Setting
import com.allulator.retro.Images.with
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConsoleBridgeTest : ConsoleTest() {
    @Test fun aGameGoesToItsOwnConsoleOnly() {
        for (c in Console.entries) {
            val f = file("$c.${ending(c)}").with(image(c))
            assertEquals(listOf(c.id), ConsoleBridge.all.flatMap { it.find(ctx, f) }.map { it.engine })
        }
        assertEquals(Console.entries.size, ConsoleBridge.all.sumOf { it.find(ctx, tmp.root.also { Thread.sleep(1) }).size })
    }

    @Test fun addedRenamedAndRemoved() {
        for (c in Console.entries) {
            val b = bridge(c)
            val g = add(c, file("$c/Night Ferry (USA).${ending(c)}").with(image(c)))
            assertEquals(c.id, g.engine)
            assertEquals("Night Ferry", g.title)
            assertEquals(GameStatus.READY, g.status)
            assertEquals("the handheld ones' games have a picture", c.small, g.icon != null)
            assertNull(b.rename(ctx, g, "  My   game "))
            assertEquals("My game", b.games(ctx).single().title)
            b.rename(ctx, g, "")
            assertEquals("Night Ferry", b.games(ctx).single().title)
            assertNull(b.remove(ctx, g, false))
            assertTrue(b.games(ctx).isEmpty())
            assertTrue("only the entry went", File(game(add(c, file("$c").listFiles()!!.single())).path).isFile)
        }
        assertEquals(Console.entries.size, Library.all(ctx).size)
    }

    @Test fun deletingAGameTakesAllItsFiles() {
        val cue = file("Ridge.cue").with("FILE \"Ridge.bin\" BINARY\n")
        val bin = file("Ridge.bin").with(Images.ps1())
        val other = file("other.txt").with("x")
        val g = add(Console.PS1, cue)
        assertEquals("2 files in ${tmp.root.path}", bridge(Console.PS1).removableFiles(ctx, g))
        val save = Saves(ctx, game(g)).card.with(ByteArray(128 * 1024))
        assertNull(bridge(Console.PS1).remove(ctx, g, true))
        assertEquals(listOf(false, false, true), listOf(cue, bin, other).map { it.exists() })
        assertTrue("what the person played stays", save.exists())
    }

    @Test fun missingFilesAreTold() {
        val g = add(Console.PS1)
        File(game(g).path).delete()
        val now = bridge(Console.PS1).games(ctx).single()
        assertEquals(GameStatus.MISSING, now.status)
        assertTrue(now.detail, "is not there any more" in now.detail)
        assertEquals(now.detail, (bridge(Console.PS1).play(ctx, g) as Launch.Blocked).reason)
        ShadowFiles.allowed = false
        assertEquals("without the permission nothing is known", GameStatus.READY, bridge(Console.PS1).games(ctx).single().status)
        assertEquals("retro_files", (bridge(Console.PS1).play(ctx, g) as Launch.Blocked).fix!!.key)
    }

    @Test fun ps2AsksForItsBios() {
        val g = add(Console.PS2)
        val b = bridge(Console.PS2)
        val fix = (b.play(ctx, g) as Launch.Blocked).fix!!
        assertFalse("a game is no BIOS", fix.run(file("Night Ferry (USA).iso")).ok)
        val old = file("scph1001.bin").with(ByteArray(512 * 1024).also { "Sony Computer Entertainment Inc.".toByteArray().copyInto(it, 0x108) })
        assertTrue(fix.run(old).message, "first PlayStation" in fix.run(old).message)
        file("scph.nvm").with("n")
        assertTrue(fix.run(ps2Bios()).ok)
        assertTrue(b.play(ctx, g) is Launch.Start)
        assertTrue("what belongs to it came along", File(Dirs.ps2Bios(ctx), "scph.nvm").isFile)
        // It can be chosen, and deleted again
        assertEquals(listOf("auto", "scph.bin"), (b.gameSettings(ctx, g).row("armsx2_bios") as Setting.Choice).options.map { it.value })
        assertTrue(b.settings(ctx).row("bios_delete ps2 scph.bin").run().ok)
        assertTrue(b.play(ctx, g) is Launch.Blocked)
    }

    @Test fun thePlaceThatWasLeftIsOffered() {
        val g = add(Console.PSP)
        val b = bridge(Console.PSP)
        assertTrue(b.play(ctx, g) is Launch.Start)
        States(ctx, g.key).place.with("x")
        assertEquals(listOf("Go on from where you left", "Start the game"), (b.play(ctx, g) as Launch.Choose).options.map { it.label })
        gameRuns(true)
        Starts.note(ctx, "ps1-other")
        assertTrue((b.play(ctx, g) as Launch.Blocked).reason.startsWith("Another game is still running"))
    }

    @Test fun whyAGameEnded() {
        for (quiet in listOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_PACKAGE_UPDATED)) assertNull(RetroEnd.why(quiet, 0, false))
        assertTrue("GPU driver" in RetroEnd.why(ApplicationExitInfo.REASON_CRASH_NATIVE, 11, false)!!)
        assertTrue("memory" in RetroEnd.why(ApplicationExitInfo.REASON_SIGNALED, 9, false)!!)
        assertTrue("another app" in RetroEnd.why(ApplicationExitInfo.REASON_LOW_MEMORY, 0, true)!!)
        assertNull("nothing was played", bridge(Console.PS1).ended(ctx))
    }

    // ---- saves ----

    @Test fun savesGoOutAndComeBack() {
        val want = mapOf(Console.PS1 to mapOf("%id%.srm" to 128 * 1024), Console.PS2 to mapOf("Mcd001.ps2" to (8 shl 20), "Mcd002.ps2" to (8 shl 20)),
            Console.PSP to mapOf("PSP/SAVEDATA/ULUS10041S0/PARAM.SFO" to 900, "PSP/SAVEDATA/ULUS10041S0/DATA.BIN" to 5000),
            Console.VITA to mapOf("ux0/user/00/savedata/ALLU00001/data/slot0.bin" to 900, "ux0/user/00/savedata/ALLU00001/sce_sys/param.sfo" to 5000))
        for ((c, all) in want) {
            val g = game(add(c, file("$c/a.${ending(c)}").with(image(c))))
            val saves = Saves(ctx, g)
            val base = if (c == Console.PS2) Dirs.ps2Cards(ctx) else if (c == Console.VITA) Dirs.vitaDrives(ctx) else Dirs.saves(ctx, c)
            val files = all.map { (n, size) -> File(base, n.replace("%id%", g.id)).with(ByteArray(size) { 7 }) }
            if (c == Console.PSP) File(base, "PSP/SAVEDATA/ULES99999/DATA.BIN").with("another game's")
            assertEquals(files.toSet(), saves.files().toSet())

            val out = File(tmp.root, "out$c").apply { mkdirs() }
            assertTrue(rowsOf(saves).first { it.key == "saves_export" }.run(out).ok)
            val zip = out.listFiles()!!.single()
            assertEquals(all.size, ZipFile(zip).use { it.size() })
            files.forEach { it.with(ByteArray(it.length().toInt()) { 9 }) }
            assertEquals("The saves are there", rowsOf(saves).first { it.key == "saves_import" }.run(zip).message)
            for (f in files) assertEquals("$f", 7, f.readBytes()[100].toInt())
            // and the ones of before can be had again
            val older = (rowsOf(saves).first { it.key == "saves_older" }).open().flatMap { it.items }.single()
            assertTrue(older.run().ok)
            for (f in files) assertEquals("$f", 9, f.readBytes()[100].toInt())
        }
    }

    private fun rowsOf(s: Saves) = s.rows()

    @Test fun savesOfOtherEmulatorsAreTaken() {
        val ps1 = Saves(ctx, game(add(Console.PS1)))
        assertTrue(ps1.bring(file("epsxe.mcr").with(ByteArray(128 * 1024) { 3 })).ok)
        assertArrayEquals(ByteArray(128 * 1024) { 3 }, ps1.card.readBytes())
        for (bad in listOf(file("a.mcd").with("short"), file("a.zip").with("no zip"), zip("b.zip", "../../../evil.mcd" to ByteArray(128 * 1024)))) assertFalse(bad.name, ps1.bring(bad).ok)
        assertArrayEquals("nothing was changed", ByteArray(128 * 1024) { 3 }, ps1.card.readBytes())

        val psp = Saves(ctx, game(add(Console.PSP)))
        assertTrue(psp.bring(zip("p.zip", "Some folder/ULUS10041DATA00/SAVE.BIN" to ByteArray(10), "ULES1/SAVE.BIN" to ByteArray(10))).ok)
        assertEquals(listOf("SAVE.BIN"), psp.files().map { it.name })
        gameRuns(true)
        assertFalse("not under a running game", psp.bring(file("p.zip")).ok)
    }

    private fun zip(name: String, vararg files: Pair<String, ByteArray>): File = file(name).also { f ->
        ZipOutputStream(f.outputStream()).use { z -> for ((n, d) in files) { z.putNextEntry(ZipEntry(n)); z.write(d) } }
    }

    // ---- drivers ----

    @Test fun driversAreInstalledOnceForAllConsoles() {
        assertEquals("the app asks one of them", 1, ConsoleBridge.all.count { it.drivers != null })
        val d: GpuDrivers = Drivers
        val meta = """{"schemaVersion":1,"name":"Turnip","driverVersion":"v9","minApi":28,"libraryName":"vulkan.x.so"}""".toByteArray()
        assertNull(d.install(ctx, zip("t.zip", "x/meta.json" to meta, "x/vulkan.x.so" to ByteArray(10), "../bad.so" to ByteArray(10))))
        val one = d.list(ctx).single()
        assertEquals("Turnip" to "v9", one.name to one.version)
        assertNull("the phone's own until one is chosen", Drivers.of(ctx, "*"))
        d.setDefault(ctx, one.id)
        assertEquals("vulkan.x.so", Drivers.of(ctx, "*")!!.second)
        assertNull(Drivers.of(ctx, GpuDrivers.SYSTEM))
        for (bad in listOf(zip("n.zip", "a.txt" to ByteArray(1)), zip("l.zip", "meta.json" to meta), file("z.zip").with("no"))) assertNotNull(bad.name, d.install(ctx, bad))
        assertNull(d.delete(ctx, one.id))
        assertEquals(GpuDrivers.SYSTEM, d.default(ctx))
        assertNotNull(d.delete(ctx, "../icons"))
    }

    @Test fun `a bare program gets a disc, as the free BIOS starts nothing else`() {
        val program = "PS-X EXE".toByteArray() + ByteArray(5000) { it.toByte() }
        val own = file("Moving Square.exe").with(program)
        val g = game(add(Console.PS1, own))
        val disc = StartFile.of(ctx, g)
        assertEquals("iso", disc.extension)
        assertEquals(Console.PS1, Identify.of(disc)!!.console)
        val files = DiscFiles(Discs.open(disc)!!)
        assertArrayEquals(program, files.read(files.find("MAIN.EXE")!!))
        assertTrue("BOOT = cdrom:\\MAIN.EXE;1" in files.read(files.find("SYSTEM.CNF")!!)!!.toString(Charsets.ISO_8859_1))
        Dirs.system(ctx, Console.PS1).apply { mkdirs() }.resolve("own.bin").with("Sony Computer Entertainment".toByteArray().copyOf(512 * 1024))
        assertEquals("a real BIOS takes the program itself", own.path, StartFile.of(ctx, g).path)
    }
}
