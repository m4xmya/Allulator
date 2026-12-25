package com.allulator.retro

import android.content.Context
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The saved states of a game: the whole console at one moment. The one that is kept when the person leaves has a name of its own. */
internal class States(private val ctx: Context, private val game: String) {
    private val dir get() = Dirs.states(ctx, game)
    val place get() = File(dir, PLACE)

    fun all(): List<File> = dir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(END) && it.name != PLACE }.sortedByDescending { it.name }
    fun new(): File = File(dir.apply { mkdirs() }, SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + END)

    fun day(f: File): String = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(Date(f.lastModified()))

    /** The rows in the menu of the running game. [then] is called on the game's window after one was loaded. */
    fun rows(then: () -> Unit): List<Setting> {
        val all = all()
        return listOfNotNull(
            Setting.Task("state_save", "Save this moment", "You can come back to it at any time. Save in the game too: a new version of Allulator may not take an old state.") { _, _, _ ->
                val f = new()
                answer(ConsoleHost.nativeSaveState(f.path), "Saved")
            },
            all.firstOrNull()?.let { load("state_load", "Go back to the last one", it, then) },
            if (all.isEmpty()) null else Setting.Page("state_all", "All saved moments", "", "${all.size}") {
                listOf(SettingsSection(Topic.SAVES, "Saved moments", all().map { f ->
                    Setting.Page("state ${f.name}", day(f), "", sizeText(f.length())) { listOf(SettingsSection(Topic.SAVES, day(f), listOfNotNull(if (f.isFile) load("load ${f.name}", "Go back to it", f, then) else null, delete(f)))) }
                }))
            },
        )
    }

    /** The rows on the game's page, without the game. */
    fun kept(): List<Setting> = (listOfNotNull(place.takeIf { it.isFile }) + all()).let { all ->
        if (all.isEmpty()) emptyList() else listOf(Setting.Page("state_kept", "Saved moments", "They are loaded in the menu of the running game.", "${all.size}, ${sizeText(all.sumOf { it.length() })}") {
            listOf(SettingsSection(Topic.SAVES, "Saved moments", (listOfNotNull(place.takeIf { it.isFile }) + all()).map { delete(it) }))
        })
    }

    private fun load(key: String, title: String, f: File, then: () -> Unit) = Setting.Task(key, title, if (key == "state_load") day(f) else "",
        confirm = "Go back to ${day(f)}? What was played since then and is not saved is lost.") { _, _, _ -> answer(ConsoleHost.nativeLoadState(f.path), "").also { if (it.ok) then() } }

    private fun delete(f: File) = Setting.Task("delete ${f.name}", "Delete ${if (f.name == PLACE) "the place you left" else day(f)}", "", sizeText(f.length()), danger = true, confirm = "Delete this saved moment?") { _, _, _ ->
        if (f.delete()) TaskResult.done("Deleted") else TaskResult.failed("It could not be deleted.")
    }

    private fun answer(wrong: String, done: String) = if (wrong.isEmpty()) TaskResult.done(done) else TaskResult.failed(wrong)

    companion object {
        const val END = ".state"
        const val PLACE = "left$END"
    }
}
