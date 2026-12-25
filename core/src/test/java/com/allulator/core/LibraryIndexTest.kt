package com.allulator.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryIndexTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun game(engine: EngineId, key: String, title: String = key, played: Long = 0) =
        GameRef(engine, key, title, "somewhere", played, GameStatus.READY)

    @Test fun lastPlayedFirstThenByTitle() {
        val index = LibraryIndex(File(tmp.root, "library"))
        index.refresh(mapOf(
            EngineId.WINDOWS to { listOf(game(EngineId.WINDOWS, "b", "beta"), game(EngineId.WINDOWS, "a", "Alpha")) },
            EngineId.SWITCH2 to { listOf(game(EngineId.SWITCH2, "z", "Zed", played = 5)) },
            EngineId.MACOS to { listOf(game(EngineId.MACOS, "g", "Gamma", played = 9)) },
        ))
        assertEquals(listOf("Gamma", "Zed", "Alpha", "beta"), index.games.map { it.title })
    }

    @Test fun cacheGivesTheSameGamesBack() {
        val file = File(tmp.root, "deep/library")
        val games = listOf(
            GameRef(EngineId.WINDOWS, "/data/a\tb\\n.desktop", "Tabs\tand\nlines \\ إلدن رينج", "Container 1", 7, GameStatus.READY, File("/x/icon.png")),
            GameRef(EngineId.SWITCH2, "0400F5802371E000", "Elden Ring", "", 0, GameStatus.NEEDS_SETUP, null, "Prepare it first"),
        )
        LibraryIndex(file).refresh(mapOf(EngineId.WINDOWS to { games }))
        val again = LibraryIndex(file).apply { loadCached() }
        assertEquals(games, again.games)
    }

    @Test fun anEngineThatFailsKeepsItsOldGames() {
        val index = LibraryIndex(File(tmp.root, "library"))
        val win = game(EngineId.WINDOWS, "w")
        val mac = game(EngineId.MACOS, "m")
        index.refresh(mapOf(EngineId.WINDOWS to { listOf(win) }, EngineId.MACOS to { listOf(mac) }))
        index.refresh(mapOf(EngineId.WINDOWS to { throw IllegalStateException("no imagefs") }, EngineId.MACOS to { emptyList() }))
        assertEquals(listOf(win), index.games)
        assertEquals(mapOf(EngineId.WINDOWS to "no imagefs"), index.errors)
        index.refresh(mapOf(EngineId.WINDOWS to { throw UnsatisfiedLinkError("libwinlator.so") }, EngineId.MACOS to { listOf(mac) }))
        assertEquals(setOf(win, mac), index.games.toSet())
    }

    @Test fun aGameIsListedOnce() {
        val index = LibraryIndex(File(tmp.root, "library"))
        index.refresh(mapOf(EngineId.MACOS to { listOf(game(EngineId.MACOS, "m", "One"), game(EngineId.MACOS, "m", "Two")) }))
        assertEquals(1, index.games.size)
    }

    @Test fun aBrokenCacheIsIgnored() {
        val file = File(tmp.root, "library")
        for (text in listOf("", "other 1\nwin\ta", "allulator-library 1\nwin\tonly\tthree", "allulator-library 1\nxbox\tk\tt\ts\t0\tREADY\t\t")) {
            file.writeText(text)
            assertTrue(text, LibraryIndex(file).apply { loadCached() }.games.isEmpty())
        }
        assertTrue(LibraryIndex(File(tmp.root, "none")).apply { loadCached() }.games.isEmpty())
    }

    /** Uids and engine keys are on disk (artwork, the index): this fails if one changes. */
    @Test fun uidsAreStable() {
        assertEquals("win:/a/b.desktop", game(EngineId.WINDOWS, "/a/b.desktop").uid)
        assertEquals(listOf("win", "ns2", "mac", "android", "ps1", "ps2", "psp", "vita", "n64", "ds", "3ds", "gc", "gbc", "gba"), EngineId.entries.map { it.key })
    }
}
