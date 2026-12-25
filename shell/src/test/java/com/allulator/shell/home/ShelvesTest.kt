package com.allulator.shell.home

import com.allulator.core.EngineId
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.shell.ui.HomeGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelvesTest {
    private fun game(engine: EngineId, title: String) = HomeGame(GameRef(engine, title, title, "", 0, GameStatus.READY), null, null)
    private fun List<Shelf>.titles() = map { s -> s.platform to s.games.map { it.ref.title } }

    @Test fun eachPlatformHasItsShelf() {
        val games = listOf(game(EngineId.PSP, "c"), game(EngineId.WINDOWS, "b"), game(EngineId.PSP, "a"))
        // in the platforms' own order, and on a shelf in the order the games came in
        assertEquals(listOf(EngineId.WINDOWS to listOf("b"), EngineId.PSP to listOf("c", "a")), shelves(games, true).titles())
        assertEquals(listOf(null to listOf("c", "b", "a")), shelves(games, false).titles())
    }

    @Test fun onePlatformIsNotNamed() = assertEquals(listOf(null to listOf("a")), shelves(listOf(game(EngineId.PSP, "a")), true).titles())

    @Test fun rowsOfTheGrid() {
        val sizes = listOf(4, 2, 1)
        fun down(at: Pair<Int, Int>) = nextRow(sizes, 3, at, true)
        fun up(at: Pair<Int, Int>) = nextRow(sizes, 3, at, false)
        assertEquals(0 to 3, down(0 to 1))   // the short row's last game
        assertEquals(1 to 0, down(0 to 3))
        assertEquals(2 to 0, down(1 to 1))
        assertNull(down(2 to 0))
        assertEquals(1 to 0, up(2 to 0))
        assertEquals(0 to 3, up(1 to 1))
        assertEquals(0 to 0, up(0 to 3))
        assertNull(up(0 to 2))
        assertEquals(0 to 3, nextRow(listOf(7), 3, 0 to 0, true))
        assertEquals(0 to 6, nextRow(listOf(7), 3, 0 to 5, true))
    }
}
