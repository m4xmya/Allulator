package com.allulator.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalTest {
    private val rows = File("legal.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|").map(String::trim) }

    @Test fun everyTextIsThere() {
        for ((title, _, path) in rows) assertTrue("$title: $path", File("..", path).isFile)
        assertEquals("a title twice", rows.size, rows.map { it[0] }.toSet().size)
    }

    /** Allulator is GPL: the people whose work it is are named, the notices file first. */
    @Test fun everyEngineIsNamed() {
        assertEquals(listOf("LICENSE", "NOTICE.md"), rows.take(2).map { it[2] })
        for (engine in listOf("wine", "nx", "mac", "retro/swanstation", "retro/armsx2", "retro/ppsspp", "retro/vita3k",
            "retro/mgba", "retro/melonds-ds", "retro/mupen64plus-next", "retro/dolphin", "retro/azahar"))
            assertTrue(engine, rows.any { it[2].startsWith("engines/$engine/") && ("LICENSE" in it[2] || "COPYING" in it[2]) })
    }

    @Test fun theIndexIsRead() {
        val texts = Legal.rows("Allulator|GPL 3.0|legal/0.txt\nDXVK||legal/1.txt")
        assertEquals(listOf("Allulator", "DXVK"), texts.map { it.title })
        assertEquals("legal/1.txt", texts[1].asset)
        assertEquals("Steam commons lang3 3.20.0 NOTICE", Legal.title("Steam-commons-lang3-3.20.0-NOTICE.txt"))
    }
}
