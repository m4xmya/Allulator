package dev.nxnative.android

import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.util.Locale

/** What a person can do about a game's preparation: the "fix" of a start that is blocked, and the rows of its settings. */
internal object NxPrepareRows {
    const val GONE = "This game is not in the library any more."

    fun prepare(
        key: String, title: String, note: String = "", confirm: String? = null,
        any: Boolean = false, again: Boolean = false, shaders: Boolean = false,
    ) = Setting.Task("nx.prepare" + (if (any) ".any" else "") + (if (again) ".again" else "") + (if (shaders) ".shaders" else ""), title, note, confirm = confirm) { ctx, _, progress ->
        val g = NxLibrary.of(ctx, key) ?: return@Task TaskResult.failed(GONE)
        progress.step("Checking the game", -1)
        result(NxPrepare.begin(ctx, NxPrepare.Wish(File(g.gameDir), any, again, shaders)), g.name, again).also {
            NxLibrary.forget(g)
        }.also { NxPrepare.current(ctx)?.let { j -> if (NxPrepare.isFor(j, g)) NxLibrary.usePack(ctx, File(g.gameDir), j.pack()) } }
    }

    /** Goes on with a stopped job as it is, or changed so that it can go on */
    fun goOn(key: String, title: String, note: String = "", confirm: String? = null, skipShaders: Boolean = false, anyway: Boolean = false) =
        Setting.Task("nx.prepare.go" + (if (skipShaders) ".without" else "") + (if (anyway) ".anyway" else ""), title, note, confirm = confirm) { ctx, _, _ ->
            val g = NxLibrary.of(ctx, key) ?: return@Task TaskResult.failed(GONE)
            val job = NxPrepare.unfinished(File(g.gameDir), g.titleId) ?: return@Task TaskResult.failed("There is nothing to go on with.")
            result(NxPrepare.goOn(ctx, job, skipShaders, anyway), g.name, false).also {
                NxLibrary.usePack(ctx, File(g.gameDir), job.pack())
                NxLibrary.forget(g)
            }
        }

    fun pause(key: String) = Setting.Task("nx.prepare.pause", "Pause preparing", "It goes on later from where it stopped") { ctx, _, _ ->
        val g = NxLibrary.of(ctx, key) ?: return@Task TaskResult.failed(GONE)
        NxPrepare.pause(ctx)
        NxLibrary.forget(g)
        TaskResult.done("Preparing pauses in a moment.")
    }

    private fun result(o: NxPrepare.Outcome, name: String, again: Boolean): TaskResult = when (o.how) {
        NxPrepare.How.RUNNING -> TaskResult.done("$name is being prepared. You can keep using the app.")
        NxPrepare.How.WAITING -> TaskResult.done(o.text)
        NxPrepare.How.READY -> TaskResult.done(if (again) "$name is up to date. Nothing had to be made again." else "$name is ready to play.")
        else -> TaskResult.failed(o.text)
    }

    /** "about 24 to 45 minutes" for the whole work, or a few minutes when the shaders are made while playing */
    fun time(titleId: String, shaders: Boolean): String {
        if (!shaders) return "a few minutes"
        val m = ShaderLibs.minutes(Profile.of(titleId)?.shaderTotal ?: 0)
        return String.format(Locale.US, "about %d to %d minutes", m[0] + 2, m[1] + 5)
    }

    val PACK_PICK = FilePick("Pick the exported file", false, listOf(".zip"))
}
