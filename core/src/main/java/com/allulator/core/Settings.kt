package com.allulator.core

import android.app.Activity
import android.content.Context

/**
 * A settings page as data. A bridge describes its engine's settings this way and the app draws them all with one screen, so a
 * setting's name, values and storage stay next to the engine code that reads it.
 *
 * Values are read when the section is built. A setter writes where the engine reads (its own prefs, shortcut or JSON file) and
 * the app asks for the sections again after a change, so rows that depend on another one come and go by themselves.
 */
class SettingsSection @JvmOverloads constructor(val title: String, val items: List<Setting>, val note: String = "")

sealed class Setting(val key: String, val title: String, val note: String) {
    /** A switch. */
    class Toggle @JvmOverloads constructor(
        key: String, title: String, note: String = "", val value: Boolean, val set: Setter<Boolean>,
    ) : Setting(key, title, note)

    /** One of a list. [value] is an option's value; one that is not in the list (an old or hand-written value) is shown as it is. */
    class Choice @JvmOverloads constructor(
        key: String, title: String, note: String = "", val options: List<Option>, val value: String, val set: Setter<String>,
    ) : Setting(key, title, note) {
        val label: String get() = options.firstOrNull { it.value == value }?.label ?: value
    }

    /** A number on a slider. */
    class Range @JvmOverloads constructor(
        key: String, title: String, note: String = "", val min: Int, val max: Int, val step: Int, val value: Int,
        val unit: String = "", val set: Setter<Int>,
    ) : Setting(key, title, note)

    /** Free text (arguments, environment variables). */
    class Text @JvmOverloads constructor(
        key: String, title: String, note: String = "", val value: String, val multiline: Boolean = false, val set: Setter<String>,
    ) : Setting(key, title, note)

    /** A row that does something: opens a screen, runs a check. [value] is shown at its end. */
    class Action @JvmOverloads constructor(
        key: String, title: String, note: String = "", val value: String = "", val danger: Boolean = false, val run: ActivityAction,
    ) : Setting(key, title, note)

    /** A page of its own: [sections] is read (blocking, on a worker thread) when it opens and again after every change on it. */
    class Page @JvmOverloads constructor(
        key: String, title: String, note: String = "", val value: String = "", val sections: Sections,
    ) : Setting(key, title, note)

    /**
     * Work that takes a while: make, delete, install, export. The app asks for what it needs first ([input], [pick], [confirm], in
     * that order), then runs it on a worker thread with a progress window.
     */
    class Task @JvmOverloads constructor(
        key: String, title: String, note: String = "", val value: String = "", val danger: Boolean = false,
        /** The question to agree to before it runs, or null. */
        val confirm: String? = null,
        /** The title of a text to type first, or null. */
        val input: String? = null, val inputValue: String = "",
        /** A file or folder to pick first, or null. */
        val pick: PickKind? = null,
        val run: TaskRun,
    ) : Setting(key, title, note)

    /** Something to read. */
    class Info(key: String, title: String, note: String) : Setting(key, title, note)
}

class Option @JvmOverloads constructor(val value: String, val label: String, val note: String = "")

fun interface Setter<T> { fun set(value: T) }

fun interface ActivityAction { fun run(activity: Activity) }

fun interface Sections { fun read(ctx: Context): List<SettingsSection> }

/** What a [Setting.Task] was given. */
class TaskInput(val text: String, val path: String?)

class TaskResult private constructor(val message: String, val ok: Boolean) {
    companion object {
        /** @param message shown for a moment, or empty */
        @JvmStatic @JvmOverloads fun done(message: String = "") = TaskResult(message, true)
        @JvmStatic fun failed(message: String) = TaskResult(message, false)
    }
}

fun interface TaskRun { fun run(ctx: Context, input: TaskInput, progress: ImportProgress): TaskResult }
