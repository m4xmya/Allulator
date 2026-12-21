package com.allulator.core

import android.app.Activity
import android.content.Context

/** What the + dialog lets you pick for an engine. */
class PickKind @JvmOverloads constructor(
    val id: String,
    val title: String,
    /** A folder, or a file with one of [extensions] (lower case, with the dot). */
    val folder: Boolean,
    val extensions: List<String> = emptyList(),
    val note: String = "",
)

/** A choice an import needs (Windows: which container). The first option is the default. */
class ImportOption(val key: String, val title: String, val options: List<Option>)

/** Told about an import's steps, on the import's own thread. */
interface ImportProgress {
    /** @param percent 0..100, or -1 when the step cannot say */
    fun step(text: String, percent: Int)
    /** True once the person cancelled: the engine stops at the next safe place and answers [ImportResult.cancelled]. */
    fun cancelled(): Boolean
}

class ImportResult private constructor(val game: GameRef?, val error: String?, val cancelled: Boolean, val next: ActivityAction?) {
    companion object {
        /** @param next a screen of the engine that carries on from here (a check that needs the person), or null */
        @JvmStatic @JvmOverloads fun added(game: GameRef?, next: ActivityAction? = null) = ImportResult(game, null, false, next)
        @JvmStatic fun failed(error: String) = ImportResult(null, error, false, null)
        @JvmStatic fun cancelled() = ImportResult(null, null, true, null)
        /** Nothing is in the library yet: the engine's own screen does the rest. */
        @JvmStatic fun handOver(next: ActivityAction) = ImportResult(null, null, false, next)
    }
}

/**
 * One engine as the app sees it. Each engine has one bridge in its own package (so it reaches package-private classes) that
 * implements this. Blocking methods say so: the app calls them on a worker thread.
 *
 * A method that can fail answers the reason as a sentence for the person, or null when it worked. It does not throw for a
 * problem the person can fix.
 */
interface GameEngine {
    val id: EngineId

    /** False when this phone or build cannot run the engine at all. [unavailable] says why. */
    fun unavailable(ctx: Context): String? = null

    /** Blocking. The engine's games, in any order. */
    fun games(ctx: Context): List<GameRef>

    /** Main thread. Starts the game after the engine's own checks. */
    fun launch(activity: Activity, game: GameRef): String?

    val pickKinds: List<PickKind>

    /** Blocking. The choices an import of [path] needs, if any. */
    fun importOptions(ctx: Context, path: String): List<ImportOption> = emptyList()

    /** Blocking, for as long as the import takes. [path] is a file or folder as a POSIX path. */
    fun import(ctx: Context, path: String, options: Map<String, String>, progress: ImportProgress): ImportResult

    /** Blocking. Takes the game out of the library. [deleteFiles] also deletes its files, where the engine can. */
    fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String?

    /** What [remove] with deleteFiles would delete, for the confirm dialog, or null when only the entry can go. */
    fun removableFiles(ctx: Context, game: GameRef): String? = null

    /** Blocking. The game's settings, with their current values. */
    fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection>

    /** Blocking. The engine's own settings. */
    fun globalSettings(ctx: Context): List<SettingsSection>
}
