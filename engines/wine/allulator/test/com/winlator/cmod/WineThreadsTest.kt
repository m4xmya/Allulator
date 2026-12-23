package com.winlator.cmod

import com.winlator.cmod.WineThreads.Cluster
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Six cores up to 3.6 GHz and two up to 4.6, a game with two threads, and one of Windows' own services. */
class WineThreadsTest {
    private companion object {
        const val ALL = 0xFF
        const val SLOW = 0x3F
        const val GAME = 100
        const val SERVICE = 200
    }

    private inner class Phone : WineThreads.Phone {
        var midAllowed = 3_628_800L
        var fastNow = 3_628_800L
        var seconds = 0L
        /** How much of a second each thread works. */
        var busy = mutableMapOf(101 to 0.6f, 102 to 0.3f)
        val used = HashMap<Int, Long>()
        val masks = hashMapOf(101 to ALL, 102 to ALL, 201 to ALL)

        override fun clusters() = listOf(Cluster(SLOW, 3_628_800, midAllowed, 2_000_000), Cluster(0xC0, 4_608_000, 4_608_000, fastNow))
        override fun times(process: Int) = if (process == GAME) busy.keys.associateWith { used[it] ?: 0L } else mapOf(201 to 0L)
        override fun mask(thread: Int) = masks[thread] ?: -1
        override fun mask(thread: Int, cores: Int) { masks[thread] = cores }
        override fun nanos() = seconds * 1_000_000_000L + 1
    }

    private val phone = Phone()
    private val threads = WineThreads(phone)
    private var frames = 0L

    private fun run(looks: Int, fps: Int, limit: Int, hold: Boolean? = null, all: Int = ALL) = repeat(looks) {
        phone.seconds += 2
        frames += fps * 2
        for ((t, b) in phone.busy) phone.used[t] = (phone.used[t] ?: 0L) + (b * 200).toLong()
        threads.look(listOf(GAME), listOf(SERVICE), all, limit, frames, hold)
    }

    @Test fun aGameThatHoldsItsLimitLeavesTheFastCores() {
        run(2, 30, 30)
        assertFalse(threads.calm)
        run(3, 30, 30)
        assertTrue(threads.calm)
        assertEquals(mapOf(101 to SLOW, 102 to SLOW, 201 to SLOW), phone.masks.toMap())
        phone.busy[103] = 0.1f
        phone.masks[103] = ALL
        run(1, 30, 30)
        assertEquals("a new thread too", SLOW, phone.masks[103])
    }

    @Test fun itGetsThemBackWhenItFallsBehind() {
        run(5, 30, 30)
        run(1, 25, 30)
        assertTrue("one slow moment is not enough", threads.calm)
        run(1, 25, 30)
        assertFalse(threads.calm)
        assertEquals(listOf(ALL, ALL, SLOW), listOf(101, 102, 201).map { phone.masks[it] })
        run(10, 30, 30)
        assertFalse("not again at once", threads.calm)
        run(10, 30, 30)
        assertTrue(threads.calm)
        run(2, 25, 30)
        run(20, 30, 30)
        assertFalse("the next time later", threads.calm)
    }

    @Test fun workThatWouldNotFitStaysOnTheFastCores() {
        phone.fastNow = 4_608_000
        phone.busy[101] = 0.8f
        run(20, 60, 60)
        assertFalse(threads.calm)
    }

    @Test fun whenThePhoneHoldsTheOtherCoresDownNothingIsMovedThere() {
        phone.midAllowed = 1_113_600
        run(20, 30, 30)
        assertFalse(threads.calm)
        phone.midAllowed = 3_628_800
        run(4, 30, 30)
        assertTrue(threads.calm)
        phone.midAllowed = 1_113_600
        run(2, 30, 30)
        assertFalse(threads.calm)
    }

    @Test fun aLimitOfTheGameItselfCountsToo() {
        for (fps in listOf(52, 58, 47, 41, 55, 60, 38, 49)) run(1, fps, 0)
        assertFalse(threads.calm)
        run(12, 30, 0)
        assertTrue(threads.calm)
        run(2, 24, 0)
        assertFalse(threads.calm)
    }

    @Test fun withoutALimitOnlyWindowsItselfMoves() {
        run(20, 90, 0)
        run(20, 90, 90)
        assertEquals(listOf(ALL, ALL, SLOW), listOf(101, 102, 201).map { phone.masks[it] })
    }

    @Test fun whatTheGameOrThePersonChoseStays() {
        phone.masks[102] = 0x80   // the game put it there
        run(10, 30, 30)
        assertEquals(0x80, phone.masks[102])
        val few = WineThreads(phone)
        phone.masks[101] = 0xC3
        repeat(10) { phone.seconds += 2; frames += 60; few.look(listOf(GAME), listOf(SERVICE), 0xC3, 30, frames) }
        assertEquals("two others are too few", 0xC3, phone.masks[101])
    }

    @Test fun aLineOfALinuxThread() = assertEquals(
        37L + 5, WineThreads.used("1234 (Game (x) Thread) S 1 1 0 0 -1 4194560 10 0 0 0 37 5 0 0 20 0 90 0 100 1 1"),
    )
}
