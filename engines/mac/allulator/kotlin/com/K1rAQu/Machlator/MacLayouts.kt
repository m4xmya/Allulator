package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/** A game's layouts of touch buttons: which one is used, and what can be done with them. [running]: in the menu of the game, where no file can be picked. */
internal class MacLayouts(private val ctx: Context, private val rows: SettingRows, private val profileId: String, private val running: Boolean) {
    private val all = rows.layouts()
    private val now = all.selected

    fun rows(): List<Setting> = listOf(
        Setting.Choice("layout", "Layout", "Which buttons are on the screen.", all.profiles.map { Option(it.id, it.name, kind(it.type)) }, now.id) { id ->
            rows.changeLayouts { select(id) }
        },
        Setting.Action("layout_edit", "Move and change the buttons", if (running) "The menu closes, and you change them over the game."
            else "Opens this layout without the game. The menu inside the game has the same editor.") { a -> rows.editLayout(a) },
        Setting.Page("layouts", "New layout, copy, share or reset", "", "", rows.livePage { layouts.page() }),
    )

    private fun kind(t: ControlProfile.Type) = if (t == ControlProfile.Type.KBM) "Mouse and keyboard" else "Controller"

    /** A task that asks for a name first. */
    private fun named(key: String, title: String, note: String, ask: String, before: String, work: ControlProfiles.(String) -> Unit) =
        Setting.Task(key, title, note, input = ask, inputValue = before) { _, input, _ ->
            val name = input.text.trim().take(40)
            if (name.isEmpty()) TaskResult.failed("Type a name.") else { rows.changeLayouts { work(name) }; TaskResult.done() }
        }

    fun page(): List<SettingsSection> = listOf(
        SettingsSection(Topic.CONTROLS, now.name, listOfNotNull(
            named("layout_rename", "Rename", "", "Name of the layout", now.name) { selected.name = it },
            named("layout_copy", "Make a copy", "A new layout to change as you like.", "Name of the copy", "${now.name} 2") { select(duplicate(selected, it).id) },
            Setting.Task("layout_reset", "Reset", "Back to how it was at first.", danger = true, confirm = "Undo every change to ${now.name}?") { _, _, _ ->
                rows.changeLayouts { reset(selected) }
                TaskResult.done("Reset")
            },
            if (all.isBuiltIn(now)) null else Setting.Task("layout_delete", "Delete", "", danger = true, confirm = "Delete ${now.name}?") { _, _, _ ->
                rows.changeLayouts { remove(selected.id) }
                TaskResult.done("Deleted")
            },
            Setting.Task("layout_to_text", "Copy as text", "To send it to someone, or to paste it into another game.") { c, _, _ ->
                rows.layouts().let { ControlStore.copyToClipboard(c, it, it.selected) }
                TaskResult.done("Copied")
            },
            if (running) null else Setting.Task("layout_export", "Save to a file", "To use it in another game or give it to someone.",
                pick = FilePick("Pick a folder for the file", true)) { _, input, _ ->
                save(input.path?.let { File(it) })
            },
        ), "This is the layout the game uses now."),
        SettingsSection(Topic.CONTROLS, "Another one", listOfNotNull(
            Setting.Page("layout_new", "Start a new one", "From a set of buttons that is ready, or with none.", "", rows.livePage { layouts.fresh() }),
            Setting.Task("layout_from_text", "Add from copied text", "What \"Copy as text\" gave you, here or on another phone.") { c, _, _ ->
                add(ControlStore.clipboardText(c), "The copied text")
            },
            if (running) null else Setting.Task("layout_import", "Add from a file", "", pick = FilePick("Pick a layout file", false, listOf(".json", ".txt"))) { _, input, _ ->
                val f = input.path?.let { File(it) }
                add(if (f != null && f.length() < 4L shl 20) runCatching { f.readText() }.getOrNull() ?: "" else "", "This file")
            },
        ), if (running) "Files are saved and added in the game's settings, in Allulator." else ""),
    )

    fun fresh(): List<SettingsSection> = listOf(ControlProfile.Type.KBM, ControlProfile.Type.GAMEPAD).map { type ->
        SettingsSection(Topic.CONTROLS, kind(type), (ControlTemplates.choices(type, profileId) + (ControlTemplates.EMPTY to "Empty")).map { (template, title) ->
            named("layout_new ${type.name} $template", title, "", "Name of the layout", "Layout ${all.profiles.size + 1}") { select(add(it, type, template).id) }
        })
    }

    private fun save(dir: File?): TaskResult {
        if (dir == null) return TaskResult.failed("Pick a folder.")
        val f = MacFiles.free(dir, now.name.replace(Regex("[^\\p{L}\\p{N} _-]"), "").trim().ifEmpty { "Layout" }, ".json")
        return if (runCatching { f.writeText(all.exportText(now)) }.isSuccess) TaskResult.done("Saved as ${f.name}") else TaskResult.failed("The file could not be written there.")
    }

    private fun add(text: String, from: String): TaskResult {
        val added = rows.changeLayouts { importText(text).also { l -> l.firstOrNull()?.let { select(it.id) } } }.orEmpty()
        return if (added.isEmpty()) TaskResult.failed("$from has no layout for Mac games.") else TaskResult.done("Added ${added.first().name}")
    }
}
