package dev.nxnative.android

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Preparing
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.util.Locale

/** What a person can do about a game's preparation: the "fix" of a start that is blocked, and the rows of its settings. */
internal object NxPrepareRows {
    const val GONE = "This game is not in the library any more."

    fun prepare(
        key: String, title: String, note: String = "", confirm: String? = null,
        any: Boolean = false, again: Boolean = false, shaders: Boolean = false, whole: Boolean = false,
    ) = Setting.Task("nx.prepare" + (if (any) ".any" else "") + (if (again) ".again" else "") + (if (shaders) ".shaders" else "") + (if (whole) ".whole" else ""), title, note, confirm = confirm) { ctx, _, progress ->
        val g = NxLibrary.of(ctx, key) ?: return@Task TaskResult.failed(GONE)
        progress.step("Checking the game", -1)
        result(NxPrepare.begin(ctx, NxPrepare.Wish(File(g.gameDir), any, again, shaders, false, whole)), g.name, again).also {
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

    fun leave(key: String) = Setting.Task("nx.prepare.leave", "Do not prepare it now", "You can start it again at any time") { ctx, _, _ ->
        val g = NxLibrary.of(ctx, key) ?: return@Task TaskResult.failed(GONE)
        val dump = File(g.gameDir)
        if (NxPrepare.wish(ctx, dump)?.own == true) NxAuto.tried(ctx, g)
        NxPrepare.dequeue(ctx, dump)
        NxLibrary.forget(g)
        TaskResult.done()
    }

    /** The two halves of the button on the game's sheet */
    fun both(ctx: Context, key: String): Preparing? {
        val g = NxLibrary.of(ctx, key) ?: return null
        return if (Profile.of(g.titleId) == null) null else Preparing(make(ctx, key, g), find(key))
    }

    /** What fits the game's state now. A game that is ready is only made again after a yes */
    private fun make(ctx: Context, key: String, g: Game): Setting.Task? {
        val dump = File(g.gameDir)
        if (NxPrepare.isFor(NxPrepare.running(ctx), g)) return pause(key)
        NxPrepare.wish(ctx, dump)?.let { w ->
            val held = NxPrepare.held(ctx) || w.own && NxAuto.hold(ctx) != null
            return if (held) prepare(key, "Prepare now", any = w.any, again = w.again, shaders = w.shaders, whole = w.whole) else leave(key)
        }
        NxPrepare.unfinished(dump, g.titleId)?.let { j ->
            if (j.state() != "failed") return goOn(key, "Go on preparing")
            return if (j.brokenApk(Job.installed(ctx)) || j.fix() == PrepareText.FIX_NONE) null else goOn(key, "Try again")
        }
        if (!Pack.isDump(dump)) return null
        if (!NxLibrary.plays(ctx, g)) return prepare(key, "Prepare", again = NxLibrary.pack(File(g.packDir)) != null)
        val shaders = NxLibrary.draws(File(g.packDir), g.titleId) && !ShaderLibs.noShaderStep(g.titleId)
        return prepare(
            key, "Prepare again", confirm = "${g.name} is ready to play. Preparing it again takes ${time(g.titleId, shaders)}, best on the charger, and you cannot play it until that is done. Saves stay.", whole = true,
        )
    }

    fun find(key: String) = Setting.Task(
        "nx.prepare.find", "Find in a folder", "Prepared data of this game, from this phone or another one", pick = FilePick("Pick the folder with the prepared data", true),
    ) { ctx, input, progress ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
        if (!NxLibrary.mayRead(ctx, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(ctx, key) { NxReadyShaders.take(ctx, key, from, progress) }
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
