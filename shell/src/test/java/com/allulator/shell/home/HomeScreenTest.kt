package com.allulator.shell.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import com.allulator.shell.HomeView
import com.allulator.shell.PHONE_WIDE
import com.allulator.shell.Samples
import com.allulator.shell.ScreenTest
import com.allulator.shell.ui.Pictures
import com.allulator.ui.ThemeChoice
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class HomeScreenTest : ScreenTest() {
    private val log = mutableListOf<String>()
    private val actions = HomeActions(
        play = { log += "play ${it.ref.title}" }, more = { log += "more ${it.ref.title}" },
        add = { log += "add" }, settings = { log += "settings" }, focused = { log += "focus ${it.ref.title}" },
    )
    private val games = Samples.games()

    @Test fun grid() {
        show { HomeScreen(games, HomeView.GRID, "", actions) }
        compose.onNodeWithContentDescription("Elden Ring").performClick()
        compose.onNodeWithContentDescription("Hollow Harbor").performTouchInput { longClick() }
        compose.onNodeWithContentDescription("Add a game").performClick()
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.waitForIdle()
        picture("home_grid")
        assertEquals(listOf("focus Elden Ring", "play Elden Ring", "focus Hollow Harbor", "more Hollow Harbor", "add", "settings"), log)
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun gridWide() {
        show(ThemeChoice.LIGHT) { HomeScreen(games, HomeView.GRID, "", actions) }
        picture("home_grid_wide_light")
    }

    @Test fun carousel() {
        show { HomeScreen(games, HomeView.CAROUSEL, "", actions) }
        picture("home_carousel")
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun carouselWithAController() {
        show { HomeScreen(games, HomeView.CAROUSEL, games[1].ref.uid, actions) }
        compose.onNodeWithText("Hollow Harbor").assertIsDisplayed()   // starts at the last focused game
        compose.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onRoot().performKeyInput { pressKey(Key.ButtonA) }
        compose.onRoot().performKeyInput { pressKey(Key.ButtonY) }
        compose.waitForIdle()
        picture("home_carousel_wide")
        assertEquals(games[2].banner, games[2].banner?.takeIf { Pictures.cached(it, 480) != null })   // the banner behind is this game's
        assertEquals(listOf("focus Paper Lanterns", "play Paper Lanterns", "more Paper Lanterns"), log)
    }

    @Test fun platforms() {
        show { HomeScreen(games, HomeView.CAROUSEL, games[3].ref.uid, actions, byPlatform = true) }
        compose.onNodeWithText("Donkey Kong Bananza").assertIsDisplayed()   // starts at the last focused game
        picture("home_platforms")
    }

    @Test @Config(qualifiers = PHONE_WIDE) fun platformsWide() {
        show(ThemeChoice.LIGHT) { HomeScreen(games, HomeView.CAROUSEL, games[0].ref.uid, actions, byPlatform = true) }
        picture("home_platforms_wide_light")
    }

    @Test fun platformsInTheGrid() {
        show { HomeScreen(games, HomeView.GRID, "", actions, byPlatform = true) }
        picture("home_grid_platforms")
    }

    /** The way from one platform to the next, in the middle of it. */
    @Test fun platformsGlide() {
        show { HomeScreen(games, HomeView.CAROUSEL, games[1].ref.uid, actions, byPlatform = true) }
        compose.mainClock.autoAdvance = false
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        for (i in 1..3) { compose.mainClock.advanceTimeBy(80); picture("home_platforms_glide_$i") }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Elden Ring").assertIsDisplayed()
    }

    @Test fun empty() {
        show { HomeScreen(emptyList(), HomeView.GRID, "", actions) }
        compose.onNodeWithText("Add a game").performClick()
        picture("home_empty")
        assertEquals(listOf("add"), log)
    }

    @Test fun theViewChangesInPlace() {
        var view by mutableStateOf(HomeView.GRID)
        show { HomeScreen(games, view, games[2].ref.uid, actions) }
        compose.mainClock.autoAdvance = false
        view = HomeView.CAROUSEL
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(380)   // the wait of 260 ms, then part of the move
        picture("home_switching")
        compose.mainClock.advanceTimeBy(1500)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText("Paper Lanterns").assertIsDisplayed()
    }
}
