package com.allulator.shell.home

import com.allulator.core.EngineId
import com.allulator.shell.ui.HomeGame
import com.allulator.ui.PlatformLook

/** The games that stand together on Home: one platform's, or all of them when [platform] is null. */
class Shelf(val platform: EngineId?, val games: List<HomeGame>) {
    val name: String get() = platform?.let { PlatformLook.of(it).label }.orEmpty()
}

/** Home's games in the order they stand there. The platforms keep their places, whichever game was played last. With a single platform there is nothing to part. */
fun shelves(games: List<HomeGame>, byPlatform: Boolean): List<Shelf> {
    val each = if (byPlatform) games.groupBy { it.ref.engine }.toSortedMap() else emptyMap()
    return if (each.size < 2) listOf(Shelf(null, games)) else each.map { (platform, its) -> Shelf(platform, its) }
}

/**
 * The place a row below or above another in the grid, where every shelf begins a row of its own. A shorter row has its last game there.
 * @param at the shelf, and the game on it
 * @return null after the last row and before the first
 */
fun nextRow(sizes: List<Int>, columns: Int, at: Pair<Int, Int>, down: Boolean): Pair<Int, Int>? {
    val (shelf, game) = at
    val row = game / columns
    val last = (sizes[shelf] - 1) / columns
    return when {
        down && row < last -> shelf to (game + columns).coerceAtMost(sizes[shelf] - 1)
        !down && row > 0 -> shelf to game - columns
        else -> {
            val next = if (down) shelf + 1 else shelf - 1
            if (next !in sizes.indices) return null
            val first = if (down) 0 else (sizes[next] - 1) / columns * columns
            next to (first + game % columns).coerceAtMost(sizes[next] - 1)
        }
    }
}
