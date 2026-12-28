package com.winlator.cmod

import com.winlator.cmod.GameWatch.End
import com.winlator.cmod.core.GameProcess
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/** Holds the lock in a process of its own until its input closes. */
object LockHolder {
    @JvmStatic fun main(args: Array<String>) {
        GameProcess.use(File(args[0]))
        println(if (GameProcess.hold(0)) "held" else "refused")
        System.`in`.read()
    }
}

class GameWatchTest {
    @get:Rule val tmp = TemporaryFolder()

    private val windows: List<Set<String>> = listOf(setOf("winhandler.exe"), setOf("explorer.exe"), setOf("services.exe"), setOf("wineserver"), setOf("winedevice.exe"), emptySet())
    private fun GameWatch.looks(n: Int, programs: List<Set<String>>) = (1..n).map { look(programs) }.last()

    @Test fun aGameThatRunsIsLeftAlone() = assertNull(GameWatch().looks(100, windows + listOf(setOf("Stray-Win64-Shi"))))

    @Test fun aGameThatEndedIsTold() {
        val w = GameWatch()
        assertNull(w.looks(5, windows + listOf(setOf("launcher.exe"))))
        assertNull(w.looks(GameWatch.CLOSED_AFTER - 1, windows))
        assertNull(w.look(windows + listOf(setOf("game.exe"))))   // the launcher's game came after all
        assertEquals(End.CLOSED, w.looks(GameWatch.CLOSED_AFTER, windows))
    }

    @Test fun aGameThatNeverCameIsTold() {
        val w = GameWatch()
        assertNull(w.looks(200, listOf(setOf("wineserver"), setOf("explorer.exe"))))   // Windows is still starting
        assertNull(w.looks(200, windows + listOf(setOf("wineboot.exe"))))                      // or preparing itself
        assertNull(w.looks(GameWatch.NEVER_AFTER - 1, windows))
        assertEquals(End.NEVER_STARTED, w.look(windows))
    }

    /** While the game is there one small file is read, and all processes once in a minute. */
    @Test fun aRunningGameCostsLittle() {
        val w = GameWatch()
        var read = 0
        val there = { pid: Int -> read++; if (pid == 7) "GameThread" else null }
        assertFalse("nothing is known yet", w.stillThere(there))
        w.found(mapOf(7 to "GameThread"))
        repeat(GameWatch.WHOLE_EVERY) { assertTrue(w.stillThere(there)) }
        assertEquals(GameWatch.WHOLE_EVERY, read)
        assertFalse("a whole look", w.stillThere(there))
        w.found(mapOf(7 to "GameThread", 8 to "helper.exe"))
        assertTrue(w.stillThere { if (it == 8) "helper.exe" else null })
        assertFalse("its number has another process now", w.stillThere { "sh" })
        w.found(emptyMap())
        assertFalse(w.stillThere(there))
    }

    @Test fun namesOfProcesses() {
        fun names(own: String, command: String, state: String = "S") = GameWatch.names("12 ($own) $state 1 1", command)
        assertEquals(setOf("winhandler.exe"), names("winhandler.exe", "winhandler.exe\u0000/dir\u0000/storage/emulated/0/Games/A\u0000\"Game.exe\""))
        assertEquals(setOf("services.exe"), names("services.exe", "C:\\windows\\system32\\services.exe\u0000"))
        assertEquals(setOf("GameThread", "Stray-Win64-Shipping.exe"), names("GameThread", "F:\\Games\\Stray\\Stray-Win64-Shipping.exe\u0000"))
        assertEquals(emptySet<String>(), names("game.exe", "", "Z"))
        assertNull(GameWatch().looks(100, windows + listOf(names("start (1)", "F:\\start (1)\\my game.exe"))))
        assertEquals(End.NEVER_STARTED, GameWatch().looks(GameWatch.NEVER_AFTER, windows + listOf(setOf("winemenubuilder"))))   // 15 letters of its name
    }

    @Test fun anotherProcessHoldsTheLock() {
        GameProcess.use(tmp.root)
        try {
            assertFalse(GameProcess.heldElsewhere())
            val java = File(System.getProperty("java.home")!!, "bin/java").path
            val arguments = File(tmp.root, "arguments").apply {   // too long for a command on Windows
                writeText("-cp\n\"" + System.getProperty("java.class.path")!!.replace("\\", "\\\\") + "\"\n" + LockHolder::class.java.name + "\n\"" + tmp.root.path.replace("\\", "\\\\") + "\"\n")
            }
            val other = ProcessBuilder(java, "@" + arguments.path).redirectErrorStream(true).start()
            try {
                assertEquals("held", other.inputStream.bufferedReader().readLine())
                assertTrue(GameProcess.heldElsewhere())
                assertFalse(GameProcess.hold(50))
                assertTrue(GameProcess.isEnding())   // no note: the game was left, its process is still busy
                File(tmp.root, "wine_session.running").writeText("77")
                assertFalse(GameProcess.isEnding())
                assertNull(GameProcess.takeCutOff())
            } finally {
                other.destroyForcibly().waitFor()   // cut off: nothing of it could tidy up
            }
            assertEquals(77, GameProcess.takeCutOff())
            assertNull(GameProcess.takeCutOff())
            assertFalse(GameProcess.heldElsewhere())
            assertTrue(GameProcess.hold(0) && GameProcess.hold(0))
            assertFalse(GameProcess.heldElsewhere())
            GameProcess.release(); GameProcess.release()
        } finally {
            GameProcess.javaClass.getDeclaredField("file").apply { isAccessible = true }.set(null, null)
        }
    }

    /** Another Crab's Treasure on 29 December 2026: all its threads slept, and only the sound went on. */
    @Test fun aGameWhosePartsWaitForEachOtherIsStuck() {
        val stuck = GameWatch.Stuck()
        assertFalse(stuck.look(0, 500, 40_000))
        for (t in 2..58 step 2) assertFalse(stuck.look(t * 1000L, 500, 40_000 + t * 70L))
        assertTrue(stuck.look(60_000, 500, 44_200))
        assertTrue(stuck.look(62_000, 500, 44_300))
        assertFalse("it goes on", stuck.look(64_000, 501, 44_400))
    }

    @Test fun aGameThatLoadsOrIsNotInFrontIsNotStuck() {
        val loading = GameWatch.Stuck()
        for (t in 0..300 step 2) assertFalse(loading.look(t * 1000L, 500, t * 900L))
        val away = GameWatch.Stuck()
        for (t in 0..300 step 2) assertFalse(away.look(t * 1000L, 500, null))
        assertFalse(away.look(302_000, 500, 10))
        assertFalse("the minute begins when it is in front again", away.look(340_000, 500, 20))
        val first = GameWatch.Stuck()
        for (t in 0..300 step 2) assertFalse("before its first picture", first.look(t * 1000L, 0, 10))
    }

    /** "Pause" stops every program of the game while it stays in front. */
    @Test fun aPausedGameIsNotStuck() {
        fun stat(state: String) = "31151 (Another (x) Crab) $state 1 2 3 4 5 6 7 8 9 10 400 123 0 0 20 0"
        assertEquals(5_230L, GameWatch.worked(listOf(stat("S"))))
        assertEquals(10_460L, GameWatch.worked(listOf(stat("S"), stat("R"))))
        assertEquals(null, GameWatch.worked(listOf(stat("S"), stat("T"))))
        assertEquals(null, GameWatch.worked(emptyList()))
        val stuck = GameWatch.Stuck()
        for (t in 0..300 step 2) assertFalse(stuck.look(t * 1000L, 500, GameWatch.worked(listOf(stat("T")))))
        for (t in 302..360 step 2) assertFalse("a minute from when it goes on", stuck.look(t * 1000L, 500, GameWatch.worked(listOf(stat("S")))))
        assertTrue(stuck.look(362_000, 500, GameWatch.worked(listOf(stat("S")))))
    }
}
