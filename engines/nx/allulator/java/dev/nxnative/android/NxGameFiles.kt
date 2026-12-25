package dev.nxnative.android

import android.content.Context
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException

/** What the app keeps for one game: its preparation while it runs or waits, the prepared data, its shaders, the game's own files. */
internal object NxGameFiles {
    fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        return listOfNotNull(preparing(ctx, key, g), data(ctx, key, g), files(key, g))
    }

    private fun preparing(ctx: Context, key: String, g: Game): SettingsSection? {
        val rows = mutableListOf<Setting>()
        val dump = File(g.gameDir)
        val running = NxPrepare.running(ctx)?.takeIf { NxPrepare.isFor(it, g) }
        val stopped = if (running == null) NxPrepare.unfinished(dump, g.titleId) else null
        val wish = if (running == null) NxPrepare.wish(ctx, dump) else null
        if (running != null) {
            rows += Setting.Info("nx.prepare.now", NxPrepare.workingText(running), "It goes on while you do something else. Saves are not touched.")
            if (running.canGoOn()) rows += Setting.Task("nx.prepare.hot", "Go on anyway", "The phone may get hot or run low on battery") { c, _, _ ->
                NxPrepare.goOnHot(c)
                TaskResult.done("Preparing goes on.")
            }
            rows += NxPrepareRows.pause(key)
        } else if (wish != null) {
            val hold = if (wish.own) NxAuto.hold(ctx) else null
            val held = NxPrepare.held(ctx)
            rows += Setting.Info(
                "nx.prepare.now", "Waiting", when {
                    held -> "The game before it is paused. Go on with that one, or prepare this one now."
                    hold != null -> "$hold. Then it starts by itself."
                    else -> "It starts as soon as the game before it is done."
                },
            )
            if (held || hold != null) rows += NxPrepareRows.prepare(key, "Prepare now", any = wish.any, again = wish.again, shaders = wish.shaders, whole = wish.whole)
            rows += NxPrepareRows.leave(key)
        } else if (stopped != null) {
            rows += Setting.Info("nx.prepare.now", NxPrepare.stoppedText(stopped), NxPrepare.stoppedReason(ctx, stopped))
            val failed = stopped.state() == "failed"
            if (!failed || !stopped.brokenApk(Job.installed(ctx)) && stopped.fix() != PrepareText.FIX_NONE) rows += NxPrepareRows.goOn(key, if (failed) "Try again" else "Go on")
            if (failed && stopped.fix() == PrepareText.FIX_ANYWAY) rows += NxPrepareRows.goOn(
                key, "Try anyway", "Without the check that stopped it", "The game may not start, or parts of the picture may be missing.", anyway = true,
            )
            if (NxPrepare.canSkipShaders(ctx, stopped)) {
                if (!ShaderLibs.requiresPreparation(g.titleId)) rows += NxPrepareRows.goOn(key, "Finish without its shaders", "The game makes them while you play, and may stutter at first", skipShaders = true)
                else if (stopped.shadersWanted()) rows += NxPrepareRows.goOn(key, "Finish with the shaders it has", "They are from an earlier version of Allulator, and none is missing", skipShaders = true)   // else going on does the same
            }
        }
        return if (rows.isEmpty()) null else SettingsSection(Topic.STORAGE, "Preparing", rows)
    }

    private fun data(ctx: Context, key: String, g: Game): SettingsSection {
        val rows = mutableListOf<Setting>()
        val dir = File(g.packDir)
        val pack = NxLibrary.pack(dir)
        val known = Profile.of(g.titleId) != null
        val isDump = Pack.isDump(File(g.gameDir))
        val idle = NxPrepare.running(ctx)?.let { NxPrepare.isFor(it, g) } != true && NxPrepare.unfinished(File(g.gameDir), g.titleId) == null && !NxPrepare.waits(ctx, File(g.gameDir))
        if (pack == null) rows += Setting.Info("nx.pack", "Prepared data", "None yet. The game needs it to start.")
        if (known && isDump && idle) {
            rows += if (pack == null) NxPrepareRows.prepare(key, "Prepare") else NxPrepareRows.prepare(
                key, "Check prepared data", "Makes what does not fit any more",
                "Only what does not fit any more is made again. That takes a moment, or ${NxPrepareRows.time(g.titleId, true)} when the shaders are too old. Best on the charger. Saves stay.", again = true,
            )
            if (pack != null && Pack.libraryProblem(dir, g.titleId) != null && !Pack.needsLibrary(dir, g.titleId)) rows += NxPrepareRows.prepare(
                key, "Make all shaders now", "Then the game does not stutter in new places",
                "It takes ${NxPrepareRows.time(g.titleId, true)} in the background, best on the charger. You can play meanwhile when the game is ready.", shaders = true,
            )
        }
        if (pack != null) rows += NxPacks.exportRow(key)
        if (known) {
            rows += NxPacks.importRow(key)
            if (pack != null) rows += NxPacks.importShadersRow(key)
        }
        if (NxPrepare.workFiles(ctx, g) != null && NxPrepare.running(ctx)?.let { NxPrepare.isFor(it, g) } != true) rows += Setting.Task(
            "nx.work.delete", "Delete working files", "Files that preparing left next to the game", danger = true,
            confirm = if (idle) "The game stays ready to play." else "Preparing then starts from the beginning.",
        ) { c, _, _ ->
            NxRows.alone(c, key) {
                val now = NxLibrary.of(c, key)
                if (NxPrepare.isFor(NxPrepare.running(c), now)) return@alone TaskResult.failed("The game is being prepared. Pause that first.")
                val at = NxPrepare.workFiles(c, now) ?: return@alone TaskResult.done("There is nothing left to delete.")
                val size = StorageScan.size(at)
                NxPrepare.deleteWorkFiles(c, now)
                if (at.exists()) TaskResult.failed("Some files could not be deleted.") else TaskResult.done("${SaveStore.size(size)} freed.")
            }
        }
        return SettingsSection(Topic.STORAGE, "Prepared data", rows)
    }

    private fun files(key: String, g: Game): SettingsSection {
        val game = File(g.gameDir)
        val rows = mutableListOf<Setting>()
        rows += Setting.Page("nx.contents", "What the game files hold", "Updates and extra content") { c ->
            val now = NxLibrary.of(c, key) ?: return@Page emptyList()
            listOf(SettingsSection(Topic.STORAGE, "Game files", DumpLayout.contents(File(now.gameDir), Profile.of(now.titleId)).mapIndexed { i, it ->
                Setting.Info("nx.contents.$i", it.title, it.detail.orEmpty().replace("this app", "Allulator").replaceFirstChar(Char::uppercase))
            }, NxLibrary.place(now.gameDir)))
        }
        if (game.name.endsWith(Nup.EXT)) rows += Setting.Task("nx.verify", "Check the game file", "Reads the whole file for damage. It can take some minutes") { c, _, p ->
            if (!NxLibrary.mayRead(c, game)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            var stopped = false
            try {
                val n = Nup.verifyAll(game) { bytes, total, _, _ ->
                    if (p.cancelled()) { stopped = true; throw IOException("cancelled") }
                    p.step("Checking ${SaveStore.size(bytes)} of ${SaveStore.size(total)}", if (total <= 0) -1 else (100 * bytes / total).toInt())
                }
                TaskResult.done("The game file is whole. All $n files in it are as they should be.")
            } catch (e: Nup.Damaged) {
                android.util.Log.w("nxnative", "check $game: $e")
                TaskResult.failed("The game file is damaged or not complete. Copy it to the phone again. Your saves stay.")
            } catch (e: IOException) {
                if (stopped) TaskResult.failed("Stopped before the end.") else NxRows.failed("The game file could not be checked", e)
            }
        }
        return SettingsSection(Topic.STORAGE, "Game files", rows)
    }
}
