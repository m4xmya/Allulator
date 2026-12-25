package dev.nxnative.android

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * A game's cheats: the switch, and the files a player adds to the ones that come with Allulator (nx's CheatsUi). The files and their checks are Cheats'; nothing here
 * touches a save.
 */
internal object NxCheats {
    /** The game's folder in the app's own files: what a start writes, and imported/ with the player's files */
    @JvmStatic fun folder(ctx: Context, id: String) = File(File(NxDirs.files(ctx), "cheats"), id)

    /** The cheats of this version of the game that come with Allulator, else the ones in its prepared data, else "" */
    @JvmStatic fun shipped(ctx: Context, id: String, build: String?, packDir: File?): String {
        if (build == null) return ""
        try {
            return ctx.assets.open("cheats/$id/$build.txt").use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (e: IOException) {
            return Cheats.packFile(packDir, build)?.readText().orEmpty()
        }
    }

    /** The versions the game's files may be, by the first 16 digits of their number: of its prepared data, else all that Allulator knows */
    private fun builds(g: Game): Set<String> =
        NxLibrary.pack(File(g.packDir))?.let { Cheats.builds16(it.builds.joinToString(" ")) }.orEmpty().ifEmpty { Cheats.builds16(Profile.of(g.titleId)?.builds.orEmpty()) }

    fun rows(ctx: Context, key: String, g: Game): List<Setting> {
        val id = g.titleId
        if (!Prefs.cheatsGame(id)) return emptyList()
        val added = Cheats.importedFiles(folder(ctx, id)).size
        val own = Profile.of(id)?.cheats == true
        return listOfNotNull(
            if (!own && added == 0 && !Prefs.cheats(ctx, id)) null else Setting.Toggle("nx.cheats", "Cheats", "Pick them in the menu of the running game. Back up the save first: what a cheat changed stays", Prefs.cheats(ctx, id)) { Prefs.cheats(ctx, id, it) },
            Setting.Page("nx.cheats.files", "Cheat files", if (own) "Add your own to the ones that come with Allulator" else "", if (added == 0) "" else "$added added") { c -> page(c, key) },
        )
    }

    private fun page(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key)?.let { Edition.forSettings(ctx, it) } ?: return emptyList()
        val id = g.titleId
        val builds = builds(g)
        val own = Cheats.parse(shipped(ctx, id, builds.firstOrNull(), File(g.packDir))).count { it.toggles() }
        val added = Cheats.importedFiles(folder(ctx, id))
        val rows = mutableListOf<Setting>()
        if (Profile.of(id)?.cheats == true) rows += Setting.Info(
            "nx.cheats.own", "With Allulator", when (own) { 0 -> "None for this version of the game."; 1 -> "1 cheat for this version of the game."; else -> "$own cheats for this version of the game." },
        )
        rows += Setting.Task(
            "nx.cheats.add", "Add a cheat file", "A .txt file made for this version of the game: ${builds.firstOrNull() ?: "not known yet"}", pick = FilePick("Pick the cheat file", false, listOf(".txt")),
        ) { c, input, _ ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
            if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            NxRows.alone(c, key) {
                if (from.length() > Cheats.MAX_FILE) return@alone TaskResult.failed("This file is too large to be a cheat file.")
                val data = from.readBytes()
                Cheats.checkImport(data, from.name, builds)?.let { return@alone TaskResult.failed(it) }
                val kept = Cheats.importFile(folder(c, id), data, from.name, builds)
                TaskResult.done("${kept.name} is added." + if (Prefs.cheats(c, id)) "" else " Turn on Cheats to use it.")
            }
        }
        rows += Setting.Task(
            "nx.cheats.import", "Add from a .zip", "One that \"Save as a .zip\" made. It also brings which cheats are on", pick = FilePick("Pick the .zip", false, listOf(".zip")),
        ) { c, input, _ ->
            val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
            if (!NxLibrary.mayRead(c, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            NxRows.alone(c, key) {
                val zip = FileInputStream(from).use { Cheats.readZip(it, id, builds) }
                val n = Cheats.takeZip(folder(c, id), zip, builds)
                zip.master?.let { Prefs.cheats(c, id, it) }
                zip.on?.let { Prefs.cheatsOn(c, id, it) }
                TaskResult.done(when (n) { 0 -> "No new files. The switches are set."; 1 -> "1 file is added."; else -> "$n files are added." })
            }
        }
        rows += Setting.Task("nx.cheats.export", "Save as a .zip", "Your own files, and which cheats are on", pick = FilePick("Pick a folder for the .zip", true)) { c, input, _ ->
            val to = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
            if (!NxLibrary.mayRead(c, to)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            NxRows.alone(c, key) {
                if (!SaveZip.writable(to)) return@alone TaskResult.failed("Allulator cannot write in this folder. Pick another one.")
                val out = PackZip.freeFile(to, Cheats.zipName(id, SaveUi.stamp()))
                try {
                    FileOutputStream(out).use { Cheats.exportZip(it, id, builds.firstOrNull().orEmpty(), folder(c, id), Prefs.cheats(c, id), Prefs.cheatsOn(c, id)) }
                } catch (e: IOException) {
                    out.delete()
                    throw e
                }
                TaskResult.done("Saved as ${out.name}.")
            }
        }
        val out = mutableListOf(SettingsSection(Topic.SYSTEM, "Cheat files", rows, "They count from the game's next start, and are in its menu after the ones that come with Allulator."))
        if (added.isNotEmpty()) out += SettingsSection(Topic.SYSTEM, "Delete a cheat file", added.map { f ->
            Setting.Task("nx.cheats.delete." + f.name, f.name, danger = true, confirm = "${f.name} is deleted from Allulator. What its cheats changed in a save stays.") { c, _, _ ->
                NxRows.alone(c, key) { if (Cheats.remove(folder(c, id), f.name)) TaskResult.done("${f.name} is deleted.") else TaskResult.failed("${f.name} could not be deleted.") }
            }
        })
        return out
    }
}
