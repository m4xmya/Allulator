package com.allulator.core

import java.io.File

/**
 * The engines a game can belong to. [key] is stored on disk (uids, artwork names, the index): never change one. Nothing in the app
 * is sorted or listed by engine. [title] is for a game's own details, where it helps to know what kind of game it is.
 */
enum class EngineId(val key: String, val title: String) {
    WINDOWS("win", "Windows game"),
    SWITCH2("ns2", "Switch 2 game"),
    MACOS("mac", "Mac game"),
    ANDROID("android", "Android game"),
    PS1("ps1", "PlayStation game"),
    PS2("ps2", "PlayStation 2 game"),
    PSP("psp", "PSP game"),
    VITA("vita", "PS Vita game"),
    N64("n64", "Nintendo 64 game"),
    DS("ds", "Nintendo DS game"),
    N3DS("3ds", "Nintendo 3DS game"),
    GAMECUBE("gc", "GameCube game"),
    GBC("gbc", "Game Boy Color game"),
    GBA("gba", "Game Boy Advance game");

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
 * @param key what the engine knows it by: the .desktop file's path (Windows), title id and game folder (Switch 2), the game folder
 *   (Switch 2 folders), the library id (macOS), the package name (Android)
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
