package com.allulator.core

import java.io.File

/** The engines a game can belong to. [key] is stored on disk (uids, artwork names, the index): never change one. */
enum class EngineId(val key: String, val badge: String, val title: String) {
    WINDOWS("win", "WIN", "Windows"),
    SWITCH2("ns2", "NS2", "Switch 2"),
    PS4("ps4", "PS4", "PS4"),
    MACOS("mac", "MAC", "macOS");

    companion object {
        @JvmStatic fun of(key: String): EngineId? = entries.firstOrNull { it.key == key }
    }
}

enum class GameStatus {
    /** Can be launched. */
    READY,
    /** In the library, but its engine has a step to finish first (Switch 2: Prepare). */
    NEEDS_SETUP,
    /** That step is running now. */
    BUSY,
    /** Its files are gone, or the engine cannot read them. */
    MISSING,
}

/**
 * One game of the merged library.
 *
 * @param key what the engine knows it by: the .desktop file's path (Windows), nx's order id (Switch 2), the game folder (PS4),
 *   the library id (macOS)
 * @param source where it comes from, for people: the container, the game folder
 * @param lastPlayed epoch milliseconds, 0 = never
 * @param icon the engine's own picture of it, shown until there is a cover
 * @param detail one line on the status ("Prepare it first", "Files not found"), or empty
 */
data class GameRef @JvmOverloads constructor(
    val engine: EngineId,
    val key: String,
    val title: String,
    val source: String,
    val lastPlayed: Long,
    val status: GameStatus,
    val icon: File? = null,
    val detail: String = "",
) {
    /** The same for the same game on every start. Artwork is stored under it. */
    val uid: String get() = "${engine.key}:$key"
}
