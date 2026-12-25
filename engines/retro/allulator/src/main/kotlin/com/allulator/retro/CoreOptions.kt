package com.allulator.retro

import android.content.Context
import com.allulator.core.Option
import org.json.JSONArray

/** One setting of a console's core, as its own source lists it ([Console.list], made by tools/options.py or tools/options.cpp). */
internal class CoreOption(val key: String, val title: String, val info: String, val group: String, val values: List<Option>, val default: String) {
    /** On and off, under whatever two names the core has for them. */
    val isSwitch: Boolean get() = values.size == 2 && values.map { it.value }.toSet() in SWITCHES
    val on: String get() = values.first { it.value in ON }.value
    val off: String get() = values.first { it.value !in ON }.value

    companion object {
        private val ON = setOf("enabled", "true", "True", "ON", "yes")
        private val SWITCHES = setOf(setOf("enabled", "disabled"), setOf("true", "false"), setOf("True", "False"), setOf("ON", "OFF"), setOf("yes", "no"))
    }
}

internal object CoreOptions {
    private val read = HashMap<Console, List<CoreOption>>()

    fun of(ctx: Context, console: Console): List<CoreOption> = synchronized(read) {
        read.getOrPut(console) { parse(ctx.assets.open(console.list).use { it.readBytes().toString(Charsets.UTF_8) }) }
    }

    fun parse(json: String): List<CoreOption> {
        val all = JSONArray(json)
        return (0 until all.length()).map { i ->
            val o = all.getJSONObject(i)
            val values = o.getJSONArray("values")
            CoreOption(o.getString("key"), o.getString("title"), o.getString("info"), o.getString("group"),
                (0 until values.length()).map { v -> values.getJSONObject(v).let { Option(it.getString("value"), label(it.getString("label"))) } }, o.getString("default"))
        }
    }

    private fun label(text: String) = when (text.lowercase()) { "enabled", "true" -> "On"; "disabled", "disable", "false" -> "Off"; else -> text }
}
