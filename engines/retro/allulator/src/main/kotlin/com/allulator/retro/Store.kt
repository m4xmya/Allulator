package com.allulator.retro

import android.content.Context
import java.io.File
import org.json.JSONObject

/**
 * Small settings by their names, in a file of their own: Allulator's process and the game's both read and write them. (The system's
 * SharedPreferences read a file again on a thread of their own when two processes use it, and can lose what was just written.)
 */
internal class Store private constructor(private val file: File) {
    private var stamp = 0L
    private var kept: Map<String, String> = emptyMap()

    /** Everything that is in it, as it is on the phone now. */
    @get:Synchronized val all: Map<String, String> get() {
        val now = stampOf()
        if (now != stamp) {
            kept = if (now == 0L) emptyMap() else runCatching {
                val o = JSONObject(file.readText())
                o.keys().asSequence().associateWith(o::getString)
            }.onFailure { note("${file.name} can't be read: $it") }.getOrDefault(emptyMap())
            stamp = now
        }
        return kept
    }

    operator fun get(key: String): String? = all[key]

    /** Changes several at once; null takes one away. */
    @Synchronized fun put(changes: Map<String, String?>) {
        val new = LinkedHashMap(all)
        for ((k, v) in changes) if (v == null) new.remove(k) else new[k] = v
        if (new == kept) return
        if (new.isEmpty()) file.delete() else file.writeSafely(JSONObject(new as Map<*, *>).toString(1).toByteArray())
        kept = new
        stamp = stampOf()
    }

    operator fun set(key: String, value: String?) = put(mapOf(key to value))

    @Synchronized fun clear() { file.delete(); kept = emptyMap(); stamp = 0 }

    private fun stampOf(): Long = file.lastModified().let { if (it == 0L) 0L else it * 31 + file.length() }

    companion object {
        private val open = HashMap<String, Store>()

        fun of(ctx: Context, name: String): Store {
            val f = File(Dirs.root(ctx), "settings/$name.json")
            return synchronized(open) { open.getOrPut(f.path) { Store(f) } }
        }
    }
}
