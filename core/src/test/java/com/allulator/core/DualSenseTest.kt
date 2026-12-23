package com.allulator.core

import kotlin.math.abs
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What goes down the cable, byte for byte, and the waves that move the handles. */
class DualSenseTest {
    private fun hex(b: ByteArray) = b.joinToString(" ") { "%02x".format(it) }

    /** Worked out by hand from Nielk1's description: ten zones of a bit each, then ten strengths of three bits each. */
    @Test fun theEffectsOfATrigger() {
        assertEquals("05 00 00 00 00 00 00 00 00 00 00", hex(DualSenseReport.off()))
        // all ten zones, 8 of 8: thirty bits that are set
        assertEquals("21 ff 03 ff ff ff 3f 00 00 00 00", hex(DualSenseReport.resistance(0, 8)))
        // the last zone alone, 2 of 8: a one in the bits 27 to 29
        assertEquals("21 00 02 00 00 00 08 00 00 00 00", hex(DualSenseReport.resistance(9, 2)))
        // the weakest is a zero in every zone, and the zones say that it is on
        assertEquals("21 fc 03 00 00 00 00 00 00 00 00", hex(DualSenseReport.resistance(2, 1)))
        assertEquals("25 28 00 06 00 00 00 00 00 00 00", hex(DualSenseReport.click(3, 5, 7)))
        assertEquals("25 80 01 07 00 00 00 00 00 00 00", hex(DualSenseReport.click(7, 8, 8)))
        assertEquals("26 00 02 00 00 00 38 00 00 1e 00", hex(DualSenseReport.shake(9, 8, 30)))
    }

    @Test fun aReportNamesTheTriggersAndNothingElse() {
        val left = DualSenseReport.click(3, 5, 7)
        val right = DualSenseReport.resistance(1, 7)
        val r = DualSenseReport.triggers(left, right)
        assertEquals(63, r.size)
        assertEquals("02 0c 00", hex(r.copyOfRange(0, 3)))
        assertArrayEquals(right, r.copyOfRange(11, 22))
        assertArrayEquals(left, r.copyOfRange(22, 33))
        // no motor, no light, no lamp: they stay what Android made them
        assertTrue((r.slice(3..10) + r.slice(33..62)).all { it.toInt() == 0 })
    }

    @Test fun everyFeelIsOneOfThem() {
        assertArrayEquals(DualSenseReport.off(), TriggerFeel.OFF.effect(1f))
        assertEquals(listOf(0x05, 0x21, 0x21, 0x25, 0x26), TriggerFeel.entries.map { it.effect()[0].toInt() })
        assertArrayEquals(DualSenseReport.off(), TriggerFeel.SHAKE.effect(0f))
        assertArrayEquals(DualSenseReport.shake(1, 8, 30), TriggerFeel.SHAKE.effect(1f))
        assertEquals(TriggerFeel.FIRM, TriggerFeel.of("FIRM"))
        assertEquals(TriggerFeel.OFF, TriggerFeel.of("what an older version had"))
    }

    @Test fun thePersonIsAskedOnlyWhenItIsNeeded() {
        val off = TriggerStep.wanted(TriggerFeel.OFF, TriggerFeel.OFF)
        val firm = TriggerStep.wanted(TriggerFeel.OFF, TriggerFeel.FIRM)
        assertEquals(TriggerStep.NOTHING, TriggerStep.next(off, null, allowed = false, asked = false))
        assertEquals(TriggerStep.ASK, TriggerStep.next(firm, null, allowed = false, asked = false))
        assertEquals(TriggerStep.NOTHING, TriggerStep.next(firm, null, allowed = false, asked = true))   // they said no
        assertEquals(TriggerStep.SEND, TriggerStep.next(firm, null, allowed = true, asked = true))
        // the driver comes back as a new controller, and that must not lead to another report
        assertEquals(TriggerStep.NOTHING, TriggerStep.next(firm, firm, allowed = true, asked = true))
        assertEquals(TriggerStep.SEND, TriggerStep.next(off, firm, allowed = true, asked = true))
    }

    @Test fun whichControllers() {
        assertTrue(PlayStation.isOne(0x054C, 0x0CE6) && PlayStation.feels(0x054C, 0x0CE6))
        assertTrue(PlayStation.isOne(0x054C, 0x0DF2) && PlayStation.feels(0x054C, 0x0DF2))
        for (old in listOf(0x05C4, 0x09CC)) assertTrue(PlayStation.isOne(0x054C, old) && !PlayStation.feels(0x054C, old))
        assertFalse(PlayStation.isOne(0x045E, 0x0CE6))
        assertFalse(PlayStation.isOne(0x054C, 0x0001))
        // of 255, 107 and 94 each loses 75, four fifths of the lowest, and the 180 that are left of the highest are 255 again
        assertEquals("ffff2d1a", "%08x".format(PlayStation.light(0xFFFF6B5E.toInt())))
    }

    // ---- the handles ----

    private val rate = 48_000
    /** The strongest of each of the four channels. */
    private fun HapticWave.loud(ms: Int, gain: Float = 1f): List<Float> {
        val part = ShortArray(rate / 1000 * ms * 4)
        fill(part, gain)
        return (0..3).map { ch -> part.filterIndexed { i, _ -> i % 4 == ch }.maxOf { abs(it.toInt()) } / 32767f }
    }
    private fun HapticWave.hertz(channel: Int): Int {
        val part = ShortArray(rate * 4)
        fill(part, 1f)
        val one = part.filterIndexed { i, _ -> i % 4 == channel }
        return one.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }
    }

    @Test fun nothingComesOutOfTheSpeaker() {
        val w = HapticWave(rate)
        w.motors(1f, 1f, 0)
        val (a, b, left, right) = w.loud(100)
        assertEquals(0f, a + b, 0f)
        assertTrue(left > 0.98f && right > 0.98f)
    }

    @Test fun eachMotorHasItsHandle() {
        val w = HapticWave(rate)
        w.motors(0.8f, 0f, 0)
        w.loud(50)
        val heavy = w.loud(100)
        assertEquals(0.8f, heavy[2], 0.01f)
        assertEquals(0.8f * HapticWave.SHARED, heavy[3], 0.01f)
        assertEquals(HapticWave.LOW.toDouble(), w.hertz(2).toDouble(), 1.0)
        w.motors(0f, 0.6f, 0)
        w.loud(50)
        assertEquals(0.6f, w.loud(100)[3], 0.01f)
        assertEquals(HapticWave.HIGH.toDouble(), w.hertz(3).toDouble(), 1.0)
        assertEquals(0.3f, w.loud(100, gain = 0.5f)[3], 0.01f)
    }

    @Test fun aSharpTouchIsHigher() {
        val w = HapticWave(rate)
        for ((sharp, hertz) in listOf(0f to HapticWave.DULL, 1f to HapticWave.SHARP)) {
            w.touch(1f, sharp, 0)
            w.loud(50)
            assertEquals(hertz.toDouble(), w.hertz(2).toDouble(), 1.0)
        }
    }

    @Test fun itEndsByItselfAndWithoutACrack() {
        val w = HapticWave(rate)
        w.motors(1f, 0f, 100)
        val part = ShortArray(rate / 1000 * 200 * 4)
        w.fill(part, 1f)
        val left = part.filterIndexed { i, _ -> i % 4 == 2 }.map { it.toInt() }
        assertEquals(0.0, left.first().toDouble(), 5.0)
        // no step is bigger than the tone itself makes one
        assertTrue(left.zipWithNext().maxOf { (a, b) -> abs(a - b) } < 2 * Math.PI * HapticWave.LOW / rate * 32767 * 1.5)
        assertTrue(w.still)
        assertEquals(0f, w.loud(20)[2], 0.001f)
        w.motors(0.5f, 0f, 0)
        assertFalse(w.still)
        w.motors(0f, 0f, 0)
        w.loud(100)
        assertTrue(w.still)
    }
}
