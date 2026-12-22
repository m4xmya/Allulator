package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException

/** What a game has recorded of its shaders: made ready ahead of a start, kept in a file, taken from one ([ShaderFiles]). */
internal class MacShaders(private val ctx: Context, private val e: GameEntry, dataDir: File) {
    private val shown get() = MacPrefs.name(ctx, e)
    private val cache = File(dataDir, "shader_cache")
    private val library = File(cache, "pso_library")

    fun row(prepare: (Activity) -> Unit): Setting =
        Setting.Page("shaders_ready", "Ready-made shaders", "Make them all ready before you play, keep them in a file, or use such a file.") { page(prepare) }

    private fun page(prepare: (Activity) -> Unit): List<SettingsSection> {
        val recorded = ShaderFiles.count(library)
        val r = MacSearch.find("shaders ${e.id}") { f ->
            if (!f.name.endsWith(".zip", true) || !f.isFile) null else ShaderFiles.info(f)?.takeIf { it.bundleId == e.bundleId }?.let { f to it }
        }
        return listOf(
            SettingsSection(Topic.PERFORMANCE, "What this game has", listOfNotNull(
                if (recorded == 0) Setting.Info("shaders_now", "None yet", "They are recorded while you play: what was drawn once can be made ready before the next start.")
                else Setting.Info("shaders_now", "$recorded shader combinations are recorded", "The list grows while you play. Whatever is on it can be made ready " +
                    "before a start, so it does not stutter."),
                if (recorded == 0) null else Setting.Action("compile_now", "Prepare all shaders now", "Does that work without starting the game. It ends by itself, " +
                    "soon when all are ready. The phone may get warm.") { a -> prepare(a) },
                if (recorded == 0) null else Setting.Task("shaders_save", "Save this game's shaders to a file",
                    "To keep them, or for the same game on another phone. Only the recorded list goes in, no part of your saves.",
                    pick = FilePick("Pick a folder for the file", true)) { _, input, p -> input.path?.let { save(File(it), p) } ?: TaskResult.failed("Pick a folder.") },
                Setting.Task("shaders_use", "Use a file", "One that was saved here for the same game. What is recorded already stays.",
                    pick = FilePick("Pick a file with shaders", false, listOf(".zip"))) { _, input, p ->
                    input.path?.let { use(File(it), p) } ?: TaskResult.failed("Pick a file.")
                },
            )),
            SettingsSection(Topic.PERFORMANCE, "Found on this phone", r.hits.filter { it.first.exists() }.map { (f, i) ->
                Setting.Task("shaders ${f.path}", "Use the shaders of ${MacSearch.day(i.created)}",
                    "${i.pipelines} combinations" + (if (i.version.isEmpty()) "" else ", from version ${i.version} of the game") + ". In ${f.path}",
                    sizeText(f.length()), confirm = "Add these shaders to $shown? What is recorded already stays.") { _, _, p -> use(f, p) }
            } + MacSearch.rest("shaders_search", r, "No files with shaders of this game were found")),
        )
    }

    private fun save(dir: File, progress: Progress): TaskResult {
        if (GameRemoval.gameRunning(ctx)) return TaskResult.failed("Quit the running game first.")
        val name = e.name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(60).ifEmpty { "Game" }
        val out = MacFiles.free(dir, "${name}_shaders", ".zip")
        val part = File(dir, out.name + ".part")
        var stopped = false
        return try {
            part.outputStream().buffered().use { o ->
                ShaderFiles.write(library, o, e.bundleId, e.name, e.version) { n -> progress.step("Saving", n); !progress.cancelled().also { stopped = it } }
            }
            if (stopped) return TaskResult.done()
            if (!part.renameTo(out)) throw IOException("rename")
            MacSearch.forget()
            TaskResult.done("Saved as ${out.name}")
        } catch (x: ShaderFiles.Bad) {
            TaskResult.failed("There is nothing recorded yet. Play the game first.")
        } catch (x: IOException) {
            StoreLog.i("MLR_STORE", "shaders of ${e.id}: $x")
            TaskResult.failed("The file could not be written. Is there free space, and can this folder be written to?")
        } finally {
            part.delete()
        }
    }

    private fun use(file: File, progress: Progress): TaskResult {
        if (GameRemoval.gameRunning(ctx)) return TaskResult.failed("Quit the running game first.")
        val info = ShaderFiles.info(file) ?: return TaskResult.failed("There are no shaders from Allulator's Mac games in this file.")
        if (info.bundleId != e.bundleId) return TaskResult.failed("These shaders are from ${info.title.ifEmpty { "another game" }}, not from $shown.")
        return try {
            when (val n = ShaderFiles.merge(file, e.bundleId, library, File(cache, "pso_import")) { n -> progress.step("Checking the file", n); !progress.cancelled() }) {
                -1 -> TaskResult.done()
                0 -> TaskResult.done("Nothing new: the game had all of them")
                else -> TaskResult.done("$n added. Prepare them now, or at the next start.")
            }
        } catch (x: Exception) {
            StoreLog.i("MLR_STORE", "shaders of ${e.id}: $x")
            // A zip that can't be read is as damaged as one with something wrong in it.
            TaskResult.failed(if (x is ShaderFiles.Bad || x is java.util.zip.ZipException) "The file is damaged or was changed. Nothing was added."
                else "The shaders could not be added. Is there free space on the phone?")
        }
    }
}
