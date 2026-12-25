package com.allulator.retro

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * The cheats a person has written down: a line with the name, then its codes, each in a line of its own. Codes of one cheat can also be
 * joined with +, and a name is not needed.
 */
internal object Cheats {
    class Cheat(val name: String, val codes: List<String>)

    /** Numbers in the ways the consoles' cheat devices print them: "8011A5D0 0063", "00A-17B-C49", "9V2D-MKRQ-1TFE7". */
    private val CODE = Regex("(?i)[0-9A-F]{3,16}([ :-][0-9A-F]{1,8}){0,2}|[0-9A-Z]{4}-[0-9A-Z]{4}-[0-9A-Z]{5}")
    private fun isCode(line: String) = line.matches(CODE) && line.count(Char::isLetterOrDigit) >= 6 && line.any(Char::isDigit)

    fun read(text: String): List<Cheat> {
        val all = ArrayList<Cheat>()
        var name = ""
        var codes = ArrayList<String>()
        fun done() { if (codes.isNotEmpty()) all += Cheat(name.ifEmpty { "Cheat ${all.size + 1}" }, codes); codes = ArrayList() }
        for (line in text.lines().flatMap { it.split('+') }.map { it.trim() }) when {
            line.isEmpty() || line.startsWith("*") -> Unit
            isCode(line) -> codes += line.uppercase()
            else -> { done(); name = line.trimStart('$').substringBefore(" [").trim(' ', '[', ']') }
        }
        done()
        return all
    }

    /** For a core that takes them while the game runs: one text for each cheat. */
    fun joined(text: String): List<String> = read(text).map { it.codes.joinToString("+") }

    /** For the cores that read them from a file at the start. Without cheats there is none. */
    fun write(ctx: Context, game: Game, v: Values) {
        val file = when (game.console) {
            Console.GAMECUBE -> if (game.serial.length == 6) Dirs.gcCheats(ctx, game.serial) else return
            Console.N3DS -> Dirs.n3dsCheats(ctx, Cartridges.title(File(game.path)) ?: return)
            else -> return
        }
        val text = if (game.console == Console.GAMECUBE) gameCube(v[Values.CHEATS], v[Values.GECKO]) else n3ds(v[Values.CHEATS])
        try { if (text.isEmpty()) file.delete() else file.writeSafely(text.toByteArray()) } catch (e: IOException) { note("cheats of ${game.id}: $e") }
    }

    fun gameCube(replay: String, gecko: String): String = listOf("ActionReplay" to replay, "Gecko" to gecko).joinToString("") { (kind, text) ->
        val all = read(text)
        if (all.isEmpty()) "" else "[$kind]\n" + all.joinToString("") { "$${it.name}\n${it.codes.joinToString("\n")}\n" } + "[${kind}_Enabled]\n" + all.joinToString("") { "$${it.name}\n" }
    }

    fun n3ds(text: String): String = read(text).joinToString("") { "[${it.name}]\n*citra_enabled\n${it.codes.joinToString("\n")}\n" }
}
