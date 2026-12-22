package com.winlator.cmod

import android.app.Activity
import android.app.ApplicationExitInfo
import com.allulator.core.Launch
import com.winlator.cmod.xenvironment.ImageFs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WineNeedsTest : WineTest() {
    /** A program with an import table that names [libraries], in one section at address 0x1000. */
    private fun program(file: File, vararg libraries: String, wide: Boolean = true): File {
        val b = ByteBuffer.allocate(0x800).order(ByteOrder.LITTLE_ENDIAN)
        val optional = if (wide) 240 else 224
        b.putShort(0, 0x5a4d).putInt(0x3c, 128).putInt(128, 0x4550).putShort(132, (if (wide) 0x8664 else 0x14c).toShort()).putShort(134, 1).putShort(148, optional.toShort())
        b.putShort(152, (if (wide) 0x20b else 0x10b).toShort()).putInt(152 + (if (wide) 112 else 96) + 8, 0x1000)
        val section = 152 + optional
        b.putInt(section + 8, 0x400).putInt(section + 12, 0x1000).putInt(section + 16, 0x400).putInt(section + 20, 0x400)
        var name = 0x200
        libraries.forEachIndexed { i, l ->
            b.putInt(0x400 + i * 20 + 12, 0x1000 + name)
            l.forEachIndexed { k, c -> b.put(0x400 + name + k, c.code.toByte()) }
            name += l.length + 1
        }
        file.parentFile!!.mkdirs()
        file.writeBytes(b.array())
        return file
    }

    private fun windows() {
        val system = File(ImageFs.find(ctx).rootDir, "home/${ImageFs.USER}-1/.wine/drive_c/windows/system32")
        File(system, "kernel32.dll").writeText("x")
        File(ImageFs.find(ctx).rootDir, "opt/$runtime/lib/wine/x86_64-windows").apply { mkdirs() }.resolve("d3d11.dll").writeText("x")
    }

    private fun missing(program: File) = WineNeeds.missing(ctx, WineLibrary.containers(ctx).first(), program)

    @Test fun readsTheTable() {
        assertEquals(true to listOf("UnityPlayer.dll", "KERNEL32.dll"), WineNeeds.imports(program(File(storage, "A/a.exe"), "UnityPlayer.dll", "KERNEL32.dll")))
        assertEquals(false to listOf("a.dll"), WineNeeds.imports(program(File(storage, "A/b.exe"), "a.dll", wide = false)))
        assertEquals(true to emptyList<String>(), WineNeeds.imports(program(File(storage, "A/c.exe"))))
        assertNull(WineNeeds.imports(File(storage, "A/d.exe").apply { writeText("no program") }))
        val cut = program(File(storage, "A/e.exe"), "a.dll")
        cut.writeBytes(cut.readBytes().copyOf(0x410))
        assertNull(WineNeeds.imports(cut))
    }

    @Test fun saysWhatIsMissing() {
        val p = program(File(storage, "A/a.exe"), "UnityPlayer.dll", "KERNEL32.dll", "d3d11.dll", "api-ms-win-crt-heap-l1-1-0.dll")
        assertTrue(missing(p).isEmpty())   // Windows' own files are not where they are expected: nothing is certain
        windows()
        assertEquals(listOf("UnityPlayer.dll"), missing(p))
        File(storage, "A/unityplayer.DLL").writeText("x")
        assertTrue(missing(p).isEmpty())
    }

    @Test fun asksBeforeTheStart() {
        windows()
        val game = add(program(File(storage, "A/a.exe"), "UnityPlayer.dll", "KERNEL32.dll"), "A")
        val ask = WineBridge.play(ctx, game) as Launch.Ask
        assertTrue(ask.question, "UnityPlayer.dll" in ask.question)
        ask.run.run(Robolectric.buildActivity(Activity::class.java).get())
        assertTrue(WineBridge.play(ctx, game) is Launch.Start)   // the person knows
        File(storage, "A/a.exe").let { program(it, "UnityPlayer.dll", "KERNEL32.dll", "fmod.dll") }
        assertTrue(WineBridge.play(ctx, game) is Launch.Ask)
    }

    @Test fun whyAGameEnded() {
        assertTrue("memory" in WineEnded.words(ApplicationExitInfo.REASON_LOW_MEMORY, 0)!!)
        assertTrue("memory" in WineEnded.words(ApplicationExitInfo.REASON_SIGNALED, 9)!!)
        assertNotNull(WineEnded.words(ApplicationExitInfo.REASON_CRASH_NATIVE, 11))
        assertNull(WineEnded.words(ApplicationExitInfo.REASON_USER_REQUESTED, 0))
        assertNull(WineBridge.ended(ctx))
    }

    @Test fun aNewNameAndTheOldOneAgain() {
        val game = add(exe(File(storage, "A/a.exe")), "A")
        assertNull(WineBridge.rename(ctx, game, "  My game "))
        assertEquals("My game", game(game.key).title)
        assertNull(WineBridge.rename(ctx, game, ""))
        assertEquals("A", game(game.key).title)
    }
}
