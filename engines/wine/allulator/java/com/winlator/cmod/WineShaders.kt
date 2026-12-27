package com.winlator.cmod

import android.content.Context
import android.os.Environment
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.PhoneSearch
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.ui.library.formatBinarySize
import java.io.DataInputStream
import java.io.File
import java.io.IOException

/**
 * "Ready-made shaders": DXVK's list of the shader combinations a game used ("Game.dxvk-cache"). DXVK prepares them at the start of the
 * game, not in the middle of it. The list says what to prepare, not how: it holds for every graphics chip, but only for DXVK versions
 * that know its format. The shaders a driver has prepared are for that driver alone, so those are not offered.
 */
internal object WineShaders {
    private const val ENDING = ".dxvk-cache"

    /** The format's number, or null when it is no such list. */
    fun format(file: File): Int? = try {
        DataInputStream(file.inputStream()).use { i ->
            val head = ByteArray(8).also(i::readFully)
            if (String(head, 0, 4, Charsets.US_ASCII) != "DXVK") null else Integer.reverseBytes(java.nio.ByteBuffer.wrap(head, 4, 4).int).takeIf { it in 1..99 }
        }
    } catch (_: IOException) { null }

    fun mine(game: Shortcut): File? = WineFiles.program(game)?.let { File(game.container.rootDir, ".cache/${it.nameWithoutExtension}$ENDING") }

    /** @return why the list can't be used, or null */
    fun problem(game: Shortcut, file: File): String? {
        val format = format(file) ?: return "This is not a list of shaders for Windows games. Its name ends in $ENDING."
        val now = mine(game)?.takeIf { it.isFile }?.let(::format)
        return if (now != null && now != format) "This list is for another version of DXVK than the one this game uses." else null
    }

    private fun use(ctx: Context, game: Shortcut, file: File): TaskResult = take(game, file).also {
        if (!it.ok) return@also
        WineHome.turn(ctx, game)
        GameFolders.putAway(ctx, WineHome.uid(WineLibrary.key(game)), listOf(file), "shaders brought in")
    }

    private fun take(game: Shortcut, file: File): TaskResult {
        problem(game, file)?.let { return TaskResult.failed(it) }
        val to = mine(game) ?: return TaskResult.failed("The game's program was not found.")
        val part = File(to.path + ".part")
        return try {
            to.parentFile!!.mkdirs()
            file.copyTo(part, overwrite = true)
            if (to.isFile && !to.renameTo(File(to.path + ".before"))) throw IOException("keep")
            if (!part.renameTo(to)) throw IOException("rename")
            TaskResult.done("The game prepares these shaders the next time it starts. That start can take longer.")
        } catch (_: IOException) {
            part.delete()
            TaskResult.failed("The file could not be copied. Check the free space.")
        }
    }

    fun page(key: String, work: (Context, (Shortcut) -> TaskResult) -> TaskResult) =
        Setting.Page("shaders", "Ready-made shaders", "Less stutter in new places") { c -> WineLibrary.open(c, key)?.let { rows(it, work) }.orEmpty() }

    private fun rows(game: Shortcut, work: (Context, (Shortcut) -> TaskResult) -> TaskResult): List<SettingsSection> {
        val mine = mine(game)
        val found = PhoneSearch.find(limit = 20) { f ->
            f.takeIf { it.isFile && it.name.endsWith(ENDING, true) && format(it) != null && mine != null &&
                (it.name.equals(mine.name, true) || PhoneSearch.sameGame(it.parentFile?.name.orEmpty(), WineLibrary.title(game))) }
        }.hits
        fun size(f: File) = formatBinarySize(f.length())
        return listOf(
            SettingsSection(Topic.PERFORMANCE, "This game", listOfNotNull(
                if (mine?.isFile == true) Setting.Info("shaders_now", "Shaders it knows", size(mine)) else Setting.Info("shaders_now", "None yet", "The list grows while you play, if the game's DXVK version keeps one."),
                Setting.Task("shaders_pick", "Use a file", "One that ends in $ENDING, from this phone", pick = FilePick("Pick a shader list", false, listOf(ENDING))) { c, input, _ -> work(c) { use(c, it, File(input.path!!)) } },
                if (mine?.isFile == true) Setting.Task("shaders_save", "Save this game's list", "To use it on another phone") { c, _, _ ->
                    work(c) { g ->
                        val to = File(Environment.getExternalStorageDirectory(), "Winlator/Shaders/${g.name.replace(Regex("[/\\\\:*?\"<>|]"), "_")}/${mine.name}")
                        try { to.parentFile!!.mkdirs(); mine.copyTo(to, overwrite = true); TaskResult.done("Saved in Winlator/Shaders.") } catch (_: IOException) { TaskResult.failed("The file could not be copied. Check the free space.") }
                    }
                } else null,
            ), "Works for games with DirectX 8 to 11 drawn by DXVK. A list from another phone is fine too. DXVK leaves out what does not fit. On newer GPU drivers DXVK 2 needs no list, so it may make no difference there."),
            SettingsSection(Topic.PERFORMANCE, "Found on this phone", found.map { f ->
                Setting.Task("shaders_use_${f.path}", f.name, "${WineFiles.words(f.parentFile!!, game.container)}\n${size(f)}", "Use") { c, _, _ -> work(c) { use(c, it, f) } }
            }),
        ).filter { it.items.isNotEmpty() }
    }
}
