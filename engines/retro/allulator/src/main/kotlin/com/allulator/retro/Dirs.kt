package com.allulator.retro

import android.content.Context
import android.util.Log
import com.allulator.core.GameFolders
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val TAG = "AL_RETRO"

/** Where everything of the console games is, below the app's own files. */
internal object Dirs {
    fun root(ctx: Context) = File(ctx.filesDir, "retro")
    /** The core's own files: what comes with the app, a BIOS, its caches. */
    fun system(ctx: Context, c: Console) = File(root(ctx), "${c.key}/system")
    /** What the core saves for the games. */
    fun saves(ctx: Context, c: Console) = File(root(ctx), "${c.key}/saves")
    fun states(ctx: Context, game: String) = GameFolders.of(ctx, Home.uid(game), GameFolders.STATES) ?: File(root(ctx), "states/$game")
    fun icon(ctx: Context, game: String) = File(root(ctx), "icons/$game.png")
    /** The playlist made for a game of several discs. */
    fun playlist(ctx: Context, game: String) = File(root(ctx), "discs/$game.m3u")
    /** The disc made for a program without one. */
    fun packed(ctx: Context, game: String) = File(root(ctx), "discs/$game.iso")
    /** All that was made from the game's own files for its start. */
    fun made(ctx: Context, game: String): List<File> = File(root(ctx), "discs").listFiles().orEmpty().filter { it.name.startsWith("$game.") }
    fun drivers(ctx: Context) = File(root(ctx), "drivers")
    fun older(ctx: Context) = File(root(ctx), "older_saves")
    fun library(ctx: Context) = File(root(ctx), "library.json")
    /** Written when the person leaves a game: its process ends then because it was asked to. */
    fun left(ctx: Context) = File(root(ctx), "left")
    /** What the last game's core wrote down. */
    fun log(ctx: Context, console: Console? = null) = if (console == Console.VITA) File(vita(ctx), "vita3k.log") else File(root(ctx), "log.txt")

    /** Everything of the PS Vita's core: its caches, cheats, textures and log, and below it the console's own drives. */
    fun vita(ctx: Context) = File(root(ctx), "vita")
    fun vitaDrives(ctx: Context) = File(vita(ctx), "vita")
    /** Games that a new version is taking the place of. @param done it did, they can go */
    fun vitaReplaced(ctx: Context, done: Boolean = false) = File(vita(ctx), if (done) "replaced-done" else "replaced")
    fun vitaApps(ctx: Context) = File(vitaDrives(ctx), "ux0/app")
    fun vitaCheats(ctx: Context, serial: String) = File(vita(ctx), "cheats/$serial.psv")
    /** @param way "import" for the person's own, "export" for the game's */
    fun vitaTextures(ctx: Context, way: String, serial: String) = File(vita(ctx), "textures/$way/$serial")
    fun vitaCache(ctx: Context, serial: String) = File(vita(ctx), "cache/shaders/$serial")
    fun vitaCamera(ctx: Context, side: String) = File(vita(ctx), "camera_$side.png")

    /** The folder the PlayStation 2's core keeps everything in. */
    private fun pcsx2(ctx: Context) = File(system(ctx, Console.PS2), "pcsx2")
    fun ps2Bios(ctx: Context) = File(pcsx2(ctx), "bios")
    fun ps2CardsAt(ctx: Context) = File(pcsx2(ctx), "memcards")
    fun ps2Cards(ctx: Context) = now(ps2CardsAt(ctx))
    fun ps2Cache(ctx: Context) = File(pcsx2(ctx), "cache")
    fun ps2Cheats(ctx: Context) = File(pcsx2(ctx), "cheats")

    /** The folders of all games on the memory stick of the PSP. */
    fun pspSavesAt(ctx: Context) = File(saves(ctx, Console.PSP), "PSP/SAVEDATA")
    fun pspSaves(ctx: Context) = now(pspSavesAt(ctx))
    fun pspCache(ctx: Context) = File(saves(ctx, Console.PSP), "PSP/SYSTEM/CACHE")

    /** Where the things that all games share wait while [place] leads to one game's folder. */
    fun rest(place: File) = File("${place.path} of all games")
    private fun now(place: File) = rest(place).takeIf { it.isDirectory } ?: place

    /** The GameCube's core keeps everything of the player's there. */
    private fun gc(ctx: Context) = File(saves(ctx, Console.GAMECUBE), "User")
    /** The files on the first memory card, each one beside the other. */
    fun gcCardAt(ctx: Context, region: String) = File(gc(ctx), "GC/$region/Card A")
    fun gcCard(ctx: Context, region: String) = now(gcCardAt(ctx, region))
    fun gcCache(ctx: Context) = File(gc(ctx), "Cache/Shaders")
    fun gcCheats(ctx: Context, number: String) = File(gc(ctx), "GameSettings/$number.ini")

    /** The same for the Nintendo 3DS, with the console's memory card below it. */
    private fun n3ds(ctx: Context) = File(saves(ctx, Console.N3DS), "Azahar")
    fun n3dsTitles(ctx: Context) = File(n3ds(ctx), "sdmc/Nintendo 3DS/${"0".repeat(32)}/${"0".repeat(32)}/title")
    fun n3dsCache(ctx: Context) = File(n3ds(ctx), "shaders")
    fun n3dsCheats(ctx: Context, title: Long) = File(n3ds(ctx), "cheats/%016X.txt".format(java.util.Locale.US, title))
}

/** A half-written file never takes the place of a whole one. */
internal fun File.writeSafely(data: ByteArray) {
    parentFile?.mkdirs()
    val part = File("$path.part")
    part.outputStream().use { it.write(data); it.fd.sync() }
    part.takePlaceOf(this)
}

/** Moves this over [old], in one step. */
internal fun File.takePlaceOf(old: File) {
    try { Files.move(toPath(), old.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE) }
    catch (e: IOException) { delete(); throw IOException("${old.name} could not be written", e) }
}

internal fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "${bytes shr 20} MB"
    else -> "${(bytes + 1023) shr 10} KB"
}

internal fun note(text: String) { Log.i(TAG, text) }
