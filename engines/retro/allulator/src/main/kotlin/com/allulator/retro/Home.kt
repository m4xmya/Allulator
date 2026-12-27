package com.allulator.retro

import android.content.Context
import com.allulator.core.GameFolders
import java.io.File
import java.io.IOException

/**
 * A game's own folder on the phone ([GameFolders]), and the places in its core that lead there. The cores know one place for all games of
 * a console: [turn] points it at the folder of the game that is about to start, and what all games share waits beside it meanwhile.
 */
internal class Home(private val ctx: Context, private val g: Game) {
    val uid = uid(g.id)
    val folder: File? get() = GameFolders.of(ctx, uid)
    fun at(name: String): File? = GameFolders.of(ctx, uid, name)

    /** The places that all games of the console share: which one is which folder of the game. */
    private fun shared(): Map<File, String> = when (g.console) {
        Console.PS2 -> mapOf(Dirs.ps2CardsAt(ctx) to GameFolders.SAVES, Dirs.ps2Cache(ctx) to GameFolders.SHADERS)
        Console.PSP -> mapOf(Dirs.pspSavesAt(ctx) to GameFolders.SAVES, Dirs.pspCache(ctx) to GameFolders.SHADERS)
        Console.GAMECUBE -> mapOf(Dirs.gcCardAt(ctx, GameCube.region(g.serial)) to GameFolders.SAVES, Dirs.gcCache(ctx) to GameFolders.SHADERS)
        Console.N3DS -> mapOf(Dirs.n3dsCache(ctx) to GameFolders.SHADERS)
        else -> emptyMap()
    }

    /** The places that are this game's alone. */
    private fun own(): Map<File, String> = when (g.console) {
        Console.VITA -> mapOf(File(Dirs.vitaDrives(ctx), "${Saves.VITA}/${Saves(ctx, g).vita}") to GameFolders.SAVES, Dirs.vitaCache(ctx, g.serial) to GameFolders.SHADERS, Dirs.vitaTextures(ctx, "import", g.serial) to GameFolders.TEXTURES)
        Console.N3DS -> Saves(ctx, g).title?.let { mapOf(File(Dirs.n3dsTitles(ctx), "$it/data") to GameFolders.SAVES) }.orEmpty()
        else -> emptyMap()
    }

    /** Before every start. An [IOException] says that the folder cannot be used: a start would then save somewhere else. */
    fun turn() {
        val home = folder
        for ((place, name) in shared()) {
            val rest = Dirs.rest(place)
            if (home == null && GameFolders.links.read(place) == null) continue   // never turned
            if (GameFolders.links.read(place) == null && place.isDirectory && !rest.exists()) GameFolders.move(place, rest)
            if (home != null) GameFolders.link(place, File(home, name), home)
            else { GameFolders.unlink(place); if (rest.exists()) GameFolders.move(rest, place) }
        }
        if (home != null) for ((place, name) in own()) GameFolders.link(place, File(home, name), home)
    }

    /** What the game has inside the app moves into its folder. The PlayStation 2's memory cards hold the saves of all games: the folder gets a copy. */
    fun settle() {
        val home = folder ?: return
        val saves = File(home, GameFolders.SAVES)
        val had = !GameFolders.empty(saves)
        val aside by lazy { GameFolders.older(home, GameFolders.SAVES) }
        fun into(f: File, name: String) = GameFolders.move(f, File(if (had) aside else saves, name))
        val outside = Saves(ctx, g, null)
        when (g.console) {
            Console.PS2 -> if (!had) for (f in outside.files()) f.copyTo(File(saves, f.name))
            Console.PSP -> for (d in outside.folders()) into(d, d.name)
            Console.GAMECUBE -> for (f in outside.files()) into(f, f.name)
            Console.VITA, Console.N3DS -> Unit
            else -> for ((f, name) in listOf(outside.card to Saves.CARD, outside.clock to Saves.CLOCK)) if (f.isFile) into(f, name)
        }
        for ((place, name) in own()) GameFolders.link(place, File(home, name), home)
        GameFolders.bring(File(Dirs.root(ctx), "states/${g.id}"), File(home, GameFolders.STATES), home)
        for (f in outside.older()) GameFolders.move(f, File(home, "${GameFolders.OLDER}/${f.name.replaceFirst(outside.owner, Saves.OWNER)}"))
        for (name in listOf(GameFolders.SAVES, GameFolders.SHADERS, GameFolders.LOGS)) File(home, name).mkdirs()
    }

    /** What the core wrote down goes there too, for the person to find. @return the file, or null when there is none */
    fun keepLog(): File? {
        val log = Dirs.log(ctx, g.console).takeIf { it.length() > 0 } ?: return null
        at(GameFolders.LOGS)?.let { dir -> runCatching { log.copyTo(File(dir, log.name), overwrite = true) }.onFailure { note("the log of ${g.id}: $it") } }
        return log
    }

    companion object {
        fun uid(id: String) = "${id.substringBefore('-')}:$id"
    }
}
