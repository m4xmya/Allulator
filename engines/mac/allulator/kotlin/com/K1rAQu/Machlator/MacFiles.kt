package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File

/** Small file work the settings share. */
internal object MacFiles {
    fun size(f: File): Long = f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** [name] in [dir], with a number behind it when that is taken. */
    fun free(dir: File, name: String, ext: String): File =
        generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$name$ext" else "$name $it$ext") }.first { !it.exists() }

    fun logsTask(title: String, note: String, scan: LogCleanup.Scan, again: (Context) -> LogCleanup.Scan): Setting {
        val size = sizeText(scan.bytes)
        return Setting.Task("delete_logs", title, note, size, confirm = "Delete ${filesText(scan.files)} ($size)?") { c, _, _ ->
            val r = LogCleanup.delete(c, again(c))
            if (r.failed == 0) TaskResult.done("Deleted ${sizeText(r.bytes)}") else TaskResult.failed("${filesText(r.failed)} could not be deleted.")
        }
    }
}
