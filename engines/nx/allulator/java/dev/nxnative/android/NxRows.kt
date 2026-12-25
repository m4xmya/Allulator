package dev.nxnative.android

import android.content.Context
import android.util.Log
import com.allulator.core.Option
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import java.io.File
import java.io.IOException

/** What the engine's settings pages have in common. */
internal object NxRows {
    const val SHARED = "Same as Allulator's setting"

    /** Work on one game's files: never while the game is open, and never two at once. NxLaunch asks the same set */
    fun alone(ctx: Context, key: String, work: () -> TaskResult): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        if (NxLibrary.isBusy(g.titleId) || !NxLibrary.take(g.titleId)) return TaskResult.failed("Other work on ${g.name} is still running. Wait until it is done.")
        try {
            if (SaveUi.gameRunning(ctx, g)) return TaskResult.failed("${g.name} is running. Stop it first.")
            return work()
        } catch (e: IOException) {
            return failed("It did not work", e)
        } catch (e: RuntimeException) {
            return failed("It did not work", e)
        } finally {
            NxLibrary.give(g.titleId)
            NxLibrary.forget(g)
        }
    }

    fun failed(what: String, e: Exception): TaskResult {
        Log.w("nxnative", what, e)
        val why = e.message.orEmpty().substringBefore("\n\n").trim()
        return TaskResult.failed(if (why.isEmpty()) "$what." else "$what: $why" + if (why.last() in ".!?") "" else ".")
    }

    /** null when [need] bytes fit on the storage of [at], else what to say */
    fun noRoom(at: File, need: Long): TaskResult? {
        var d: File? = at
        while (d != null && !d.exists()) d = d.parentFile
        val free = d?.usableSpace ?: 0
        return if (free >= need) null else TaskResult.failed("There is not enough free space: ${SaveStore.size(need)} is needed and ${SaveStore.size(free)} is free.")
    }

    /** A choice by number whose first entry removes the own value. [own] = the stored number, null when there is none */
    fun numbered(
        key: String, title: String, note: String, first: String, names: Array<String>, own: Int?, set: (Int?) -> Unit,
    ) = Setting.Choice(key, title, note, listOf(Option("", first)) + names.mapIndexed { i, n -> named(i.toString(), n) }, own?.toString() ?: "") { set(it.toIntOrNull()) }

    /** On, off or no own value */
    fun switch(key: String, title: String, note: String, first: String, own: Boolean?, set: (Boolean?) -> Unit) = Setting.Choice(
        key, title, note, listOf(Option("", first), Option("on", "On"), Option("off", "Off")), when (own) { null -> ""; true -> "on"; else -> "off" },
    ) { set(when (it) { "on" -> true; "off" -> false; else -> null }) }

    /** "FSR 1 (sharp, fast)" as a label with its note */
    fun named(value: String, name: String): Option {
        val i = name.indexOf(" (")
        return if (i > 0 && name.endsWith(")")) Option(value, name.substring(0, i), name.substring(i + 2, name.length - 1).replaceFirstChar(Char::uppercase)) else Option(value, name)
    }

    fun short(name: String): String = named("", name).label

    /** The same row over a running game: [after] is what a change sets off, once the value is kept */
    fun live(row: Setting, note: String = row.note, after: () -> Unit): Setting = when (row) {
        is Setting.Toggle -> Setting.Toggle(row.key, row.title, note, row.value) { row.set.set(it); after() }
        is Setting.Choice -> Setting.Choice(row.key, row.title, note, row.options, row.value, row.warning) { row.set.set(it); after() }
        is Setting.Range -> Setting.Range(row.key, row.title, note, row.min, row.max, row.step, row.value, row.unit) { row.set.set(it); after() }
        is Setting.Text -> Setting.Text(row.key, row.title, note, row.value, row.multiline, row.secret) { row.set.set(it); after() }
        is Setting.Action -> Setting.Action(row.key, row.title, note, row.value, row.danger) { row.run.run(it); after() }
        is Setting.Page -> Setting.Page(row.key, row.title, note, row.value) { c -> row.sections.read(c).map { s -> SettingsSection(s.topic, s.title, s.items.map { live(it, after = after) }, s.note) } }
        is Setting.Task, is Setting.Info -> row
    }

    fun onOff(on: Boolean) = if (on) "On" else "Off"

    fun shared(value: String) = "$SHARED ($value)"
}
