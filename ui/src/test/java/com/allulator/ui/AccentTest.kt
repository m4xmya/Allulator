package com.allulator.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccentTest {
    private fun contrast(a: Color, b: Color): Float {
        val (low, high) = listOf(a.luminance(), b.luminance()).sorted()
        return (high + 0.05f) / (low + 0.05f)
    }

    /** Everything that is read, on what it lies on, in all twelve. */
    @Test fun everyColourCanBeRead() {
        for (accent in Accent.entries) for (dark in listOf(true, false)) {
            val s = accent.scheme(dark)
            val pairs = mapOf(
                "text" to (s.onBackground to s.background), "text on a card" to (s.onSurface to s.surfaceContainer),
                "note" to (s.onSurfaceVariant to s.background), "note on a card" to (s.onSurfaceVariant to s.surfaceContainer),
                "accent" to (s.primary to s.background), "accent on a card" to (s.primary to s.surfaceContainer),
                "button" to (s.onPrimary to s.primary), "second button" to (s.onSecondaryContainer to s.secondaryContainer),
                "danger on a card" to (s.error to s.surfaceContainer), "danger button" to (s.onError to s.error),
                "message" to (s.inverseOnSurface to s.inverseSurface),
            )
            for ((what, p) in pairs) contrast(p.first, p.second).let { assertTrue("$accent ${if (dark) "dark" else "light"} $what: $it", it >= 4.5f) }
        }
    }

    /** The opening goes on where the icon was: its ground is written down twice. */
    @Test fun theGroundIsTheIcons() {
        for (accent in Accent.entries) {
            val icon = java.io.File("src/main/res/drawable/allulator_icon_${accent.name.lowercase()}_back.xml").readText()
            val colours = Regex("android:color=\"#(\\w{8})\"").findAll(icon).map { Color(it.groupValues[1].toLong(16)) }.toList()
            assertEquals(accent.name, colours, listOf(accent.ground, accent.groundEnd))
        }
    }

    @Test fun anUnknownNameIsTheDefault() {
        assertEquals(Accent.DEFAULT, Accent.named(null))
        assertEquals(Accent.DEFAULT, Accent.named("VIOLET"))
        assertEquals(Accent.ICE, Accent.named("ICE"))
    }

    @Test fun everySetHasEverySound() {
        val all = (SoundSet.entries - SoundSet.NONE).flatMap { set -> Cue.entries.map(set::of) }
        assertTrue(all.none { it == 0 })
        assertEquals(all.size, all.toSet().size)
    }
}
