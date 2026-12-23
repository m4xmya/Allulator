package com.allulator.app

import androidx.compose.ui.graphics.Color
import com.allulator.ui.Accent
import com.allulator.ui.scheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** What Android draws before the app is there has the colour the app then starts with. */
class StartWindowTest {
    private val themes = File("src/main/res/values/themes.xml").readText()

    private fun ground(style: String): Color = Regex("<style name=\"$style\"[^>]*>(.*?)</style>", RegexOption.DOT_MATCHES_ALL).find(themes)!!.groupValues[1]
        .let { Regex("windowSplashScreenBackground\">#(\\w{8})<").find(it)!!.groupValues[1] }.let { Color(it.toLong(16)) }

    @Test fun theOpeningGoesOnInTheSameColour() {
        for (accent in Accent.entries) assertEquals(accent.name, accent.ground, ground("Theme.Allulator.Start." + accent.name.lowercase().replaceFirstChar(Char::uppercase)))
        assertEquals(Accent.DEFAULT.ground, ground("Theme.Allulator"))   // the first start of all
    }

    @Test fun withNoOpeningItIsTheAppsBackground() {
        assertEquals(Accent.DEFAULT.scheme(true).background, ground("Theme.Allulator.Start.Dark"))
        assertEquals(Accent.DEFAULT.scheme(false).background, ground("Theme.Allulator.Start.Light"))
    }

    @Test fun eachHasAStyleOfItsOwn() {
        val all = Accent.entries.map { StartWindow.theme(it, opens = true, dark = true) } + listOf(true, false).map { StartWindow.theme(Accent.ICE, opens = false, dark = it) }
        assertEquals(all.size, all.toSet().size)
    }
}
