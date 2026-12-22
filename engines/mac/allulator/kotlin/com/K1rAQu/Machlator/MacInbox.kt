package com.K1rAQu.Machlator

import android.content.Context
import android.os.Environment
import com.allulator.core.Progress
import com.allulator.core.TaskResult
import java.io.File
import kotlin.concurrent.thread

/**
 * Drivers and AI processor files that lie together in one folder: all of them flat, or sorted into `drivers` and `npu`. A folder with one
 * of [NAMES] in the phone's storage or in the app's own folder is read by itself at a start of the app, every file once. Not in Download:
 * every app may put files there, and these are programs. The row in the settings takes any folder.
 */
internal object MacInbox {
    private val NAMES = listOf("drivers-op15", "op15_inbox")

    fun folders(ctx: Context): List<File> {
        return listOfNotNull(Environment.getExternalStorageDirectory(), ctx.macExternalFilesDir(null))
            .flatMap { dir -> NAMES.map { File(dir, it) } }.filter { it.isDirectory }
    }

    /** On a thread of its own: the owner's files are 110 MB, and the list of games must not wait for them. */
    fun look(ctx: Context) {
        val new = folders(ctx).flatMap(::files).filter { key(it) !in MacPrefs.seenFiles(ctx) }
        if (new.isEmpty()) return
        thread(name = "mac-inbox", priority = Thread.MIN_PRIORITY) {
            for (f in new) {
                StoreLog.i("MLR_STORE", "inbox: ${f.name}: ${runCatching { take(ctx, f, Progress.None, choose = Components.npuPacks(ctx).isEmpty()) ?: "added" }.getOrElse { "$it" }}")
                MacPrefs.addSeenFile(ctx, key(f))  // a file that did not work is not tried at every start
            }
        }
    }

    fun add(ctx: Context, dir: File, progress: Progress): TaskResult {
        val all = files(dir)
        if (all.isEmpty()) return TaskResult.failed("There is no driver (.zip) and no AI processor package (.aar) in this folder.")
        val wrong = ArrayList<String>()
        for ((i, f) in all.withIndex()) {
            if (progress.cancelled()) return TaskResult.done("Stopped after $i of ${all.size} files.")
            progress.step(f.name, i * 100 / all.size)
            take(ctx, f, progress, choose = true)?.let { wrong += "${f.name}: $it" }
            MacPrefs.addSeenFile(ctx, key(f))
        }
        val added = all.size - wrong.size
        return if (added == 0) TaskResult.failed(wrong.joinToString("\n")) else TaskResult.done((listOf("Added $added of ${all.size} files.") + wrong).joinToString("\n"))
    }

    /** @return what is wrong with [f], or null */
    private fun take(ctx: Context, f: File, progress: Progress, choose: Boolean): String? {
        if (!isPack(f)) return MacDrivers.install(ctx, f)
        val before = Components.npuPack(ctx)?.id
        val r = MacAppSettings.addPack(ctx, f, progress)
        if (r.ok && !choose && before != null) NpuPacks.choose(ctx.macFilesDir, before)
        return if (r.ok) null else r.message
    }

    private fun isPack(f: File) = f.name.endsWith(".aar", true) || f.parentFile?.name.equals("npu", true)

    private fun files(dir: File): List<File> = listOf(dir, File(dir, "drivers"), File(dir, "npu")).flatMap { d ->
        d.listFiles { f -> f.isFile && (f.name.endsWith(".zip", true) || f.name.endsWith(".aar", true)) }.orEmpty().sortedBy { it.name }
    }

    private fun key(f: File) = "${f.name}|${f.length()}|${f.lastModified()}"
}
