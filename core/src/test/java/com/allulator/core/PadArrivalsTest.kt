package com.allulator.core

import org.junit.Assert.assertEquals
import org.junit.Test

class PadArrivalsTest {
    private val none = emptyList<String>()
    private val pads = PadArrivals(5000).apply { begin(none) }

    @Test fun severalDevicesAreOneController() {
        assertEquals(listOf("a"), pads.look(listOf("a", "a", "a"), 0))
        assertEquals(none, pads.look(listOf("a", "a", "a", "a"), 100))
    }

    @Test fun oneThatWasThereBeforeIsNotNew() {
        pads.begin(listOf("a"))
        assertEquals(none, pads.look(listOf("a"), 0))
        assertEquals(listOf("b"), pads.look(listOf("a", "b"), 50))
    }

    @Test fun awayForAMomentIsNotNew() {
        pads.look(listOf("a"), 0)
        assertEquals(none, pads.look(none, 10_000))
        assertEquals(none, pads.look(none, 12_000))   // another device came or went meanwhile
        assertEquals(none, pads.look(listOf("a"), 13_000))
        pads.look(none, 20_000)
        assertEquals(listOf("a"), pads.look(listOf("a"), 30_000))
    }

    @Test fun twoAfterEachOtherAreEachNewOnce() {
        assertEquals(listOf("a"), pads.look(listOf("a"), 0))
        assertEquals(listOf("b"), pads.look(listOf("a", "b"), 3000))
        assertEquals(none, pads.look(listOf("b", "a"), 4000))
    }

    /** Pulled out while a game was in front, and put in again there. */
    @Test fun whatHappenedBehindTheAppDoesNotCount() {
        pads.look(listOf("a"), 0)
        pads.look(none, 1000)
        pads.begin(listOf("a"))
        assertEquals(none, pads.look(listOf("a"), 60_000))
    }
}
