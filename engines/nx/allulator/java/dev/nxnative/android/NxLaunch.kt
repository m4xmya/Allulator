package dev.nxnative.android

import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.allulator.core.ActivityAction
import com.allulator.core.GameRef
import com.allulator.core.Launch
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Every check MainActivity.launch made before a start, in its order, with an answer instead of a dialog. */
internal object NxLaunch {
    /** Untested versions the person agreed to, until the app ends */
    private val agreed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun play(ctx: Context, ref: GameRef): Launch {
        val card = NxLibrary.of(ctx, ref.key) ?: return Launch.Blocked(NxPrepareRows.GONE)
        val key = ref.key
        if (!NxLibrary.mayRead(ctx, File(card.gameDir)))
            return Launch.Ask("Allulator needs access to all files to read this game. Turn it on, then come back and play.", "Open settings") { NxBridge.openFileAccess(it) }

        val edition = Edition.forPlay(ctx, card) ?: return Launch.Blocked(
            "The Switch 2 Edition of ${card.name} has no prepared data, and the phone cannot make it. You can play the original version.",
            Setting.Task("nx.edition.off", "Use the original version") { c, _, _ ->
                Edition.set(c, card.titleId, false)
                NxLibrary.forget(card)
                TaskResult.done("${card.name} now starts in its original version.")
            },
        )
        val g = NxLibrary.mend(ctx, edition)
        val dump = File(g.gameDir)

        Folders.goneSave(ctx, g)?.let { gone ->
            return Launch.Blocked(
                "The save folder you picked for this game is gone: ${NxLibrary.place(gone.path)}. Put it back, or use the save that Allulator keeps itself.",
                Setting.Task("nx.save.own", "Use Allulator's save") { c, _, _ ->
                    Prefs.folder(c, "save_" + g.titleId, null)
                    NxLibrary.forget(card)
                    TaskResult.done("${g.name} uses Allulator's own save folder now.")
                },
            )
        }
        NxLibrary.lost(ctx, g)?.let {
            Log.i(TAG, "play ${g.titleId}: $it")
            return Launch.Blocked("The game's files are not there any more: ${NxLibrary.place(g.gameDir)}. Put them back, or remove the game and add it from its new place. Your saves stay.")
        }
        if (Profile.of(g.titleId) == null) return Launch.Blocked("This version of Allulator cannot run ${g.name}. Update Allulator and try again.")
        if (NxLibrary.isBusy(g.titleId)) return Launch.Blocked("A backup, an import or an export of ${g.name} is running. Wait until it is done.")

        val job = NxPrepare.running(ctx)
        if (NxPrepare.isFor(job, g) && (job.redoesCode() || NxLibrary.pack(File(g.packDir)) == null))
            return Launch.Blocked("${g.name} is not ready yet: ${NxPrepare.workingText(job).replaceFirstChar(Char::lowercase)}. You can keep using the app.")

        val pack = NxLibrary.pack(File(g.packDir))
        if (pack == null || pack.simulated || pack.unfinishedModule() != null || PackCheck.rewriting(ctx, File(g.packDir), dump, g.titleId) != null)
            return notPrepared(ctx, key, g)

        // The code in the pack must be of this game build, else the game would crash at once
        val build = BuildCheck.build(pack, dump)
        var question: String? = null
        when (build.kind) {
            BuildCheck.Kind.OK -> Unit
            BuildCheck.Kind.UNSUPPORTED, BuildCheck.Kind.ROMFS -> if (g.gameDir !in agreed) question =
                "This version of ${g.name} is untested. Parts of the picture may be missing, and it may not start or may crash."
            BuildCheck.Kind.UNREADABLE -> {
                Log.w(TAG, "play ${g.titleId}: ${build.detail}")
                return Launch.Blocked("The game's files cannot be read. They may be damaged, or not copied completely. Copy the game to the phone again.")
            }
            else -> {
                Log.w(TAG, "play ${g.titleId}: ${build.detail}")
                return if (Pack.isDump(dump)) Launch.Blocked(
                    "The game's files have changed since it was prepared, so it must be prepared again. Your saves stay.", NxPrepareRows.prepare(key, "Prepare again"),
                ) else Launch.Blocked("The prepared data is for another version of this game. Import the data that was made for this version.", NxPacks.importRow(key))
            }
        }

        val dir = File(g.packDir)
        val id = g.titleId
        if (question == null && NxLibrary.untried(ctx, id)) question = "Nobody has tested ${g.name} on a phone yet. It may crash, look wrong or stop at some point."
        val isDump = Pack.isDump(dump)
        val run = start(g, NxLibrary.title(ctx, card), question != null && build.kind != BuildCheck.Kind.OK)
        if (Pack.libraryProblem(dir, id) == null) return ask(question, "Play anyway", run)
        if (Pack.shadersOnDemand(dir, id, Prefs.layerEnv(ctx, id))) {
            val pack = File(dir, "pack.tsv")
            val made = "${pack.absolutePath}@${pack.lastModified()}@${BuildConfig.NX_DMSH_VK_CHAIN}@missing"
            if (Prefs.layerExplained(ctx, id, made)) return ask(question, "Play anyway", run)
            val first = "The game builds its shaders while you play. The first start can show a black or incomplete picture for some minutes, and the game may stutter in new places. It gets better as you play."
            return Launch.Ask(listOfNotNull(question, first).joinToString("\n\n"), "Play") {
                Prefs.markLayerExplained(it, id, made)
                run.run(it)
            }
        }
        if (Pack.playableLibrary(dir, id) != null) return ask(question, "Play anyway", run)
        if (Pack.legacyLibrary(dir, id) != null) return ask(question, "Play anyway") {
            Toast.makeText(it, "Its shaders are from an older version. If something looks wrong, prepare the game again in its settings.", Toast.LENGTH_LONG).show()
            run.run(it)
        }
        if (GameSettings.layerOff(ctx, dir, id) == ShaderState.Off.SWITCH && Pack.libraryOf(dir) == null) return Launch.Ask(
            "This game has no shaders yet, and \"Build shaders while playing\" is off for it. Turn it on to play now.", "Turn on and play",
        ) {
            Prefs.layerBuild(it, id, true)
            NxLibrary.forget(card)
            run.run(it)
        }
        if (isDump) return Launch.Blocked(
            "The game's shaders must be made first, because this version of Allulator needs new ones. It takes ${NxPrepareRows.time(id, true)} in the background, best on the charger.",
            NxPrepareRows.prepare(key, "Prepare", shaders = true),
        )
        return Launch.Ask("This game has no shaders for this version of Allulator, so it may show nothing. Importing newer prepared data in its settings fixes that.", "Start anyway", run)
    }

    private fun ask(question: String?, yes: String, run: ActivityAction): Launch = if (question == null) Launch.Start(run) else Launch.Ask(question, yes, run)

    /** No pack, or one that is not finished */
    private fun notPrepared(ctx: Context, key: String, g: Game): Launch {
        val dump = File(g.gameDir)
        val stopped = NxPrepare.unfinished(dump, g.titleId)
        if (stopped != null) {
            val why = NxPrepare.stoppedReason(ctx, stopped)
            if (stopped.state() == "failed") when {
                stopped.brokenApk(Job.installed(ctx)) || stopped.fix() == PrepareText.FIX_NONE -> return Launch.Blocked(why)
                stopped.fix() == PrepareText.FIX_ANYWAY -> return Launch.Blocked(
                    why, NxPrepareRows.goOn(key, "Try anyway", confirm = "This goes on without the check that stopped it. The game may not start, or parts of the picture may be missing.", anyway = true),
                )
                else -> return Launch.Blocked(why, NxPrepareRows.goOn(key, "Try again"))
            }
            return Launch.Blocked(why, NxPrepareRows.goOn(key, "Go on"))
        }
        if (NxPrepare.waits(ctx, dump)) return if (NxPrepare.held(ctx)) Launch.Blocked(
            "${g.name} waits for the preparation of another game, which is paused. You can prepare this one now instead.", NxPrepareRows.prepare(key, "Prepare now"),
        ) else Launch.Blocked("${g.name} is prepared as soon as the game before it is done. You can keep using the app.")
        if (!Pack.isDump(dump)) return Launch.Blocked("This game's prepared data is missing, and the phone cannot make it from these files. Import the data if you have it.", NxPacks.importRow(key))
        if (DumpLayout.find(dump).otherBuild) return Launch.Blocked(NxPrepare.otherVersion(g.titleId), NxPrepareRows.prepare(key, "Try this version", any = true))
        val whole = ShaderLibs.requiresPreparation(g.titleId) || !ShaderLibs.layerCovers(g.titleId, Prefs.layerEnv(ctx, g.titleId))
        val before = NxPrepare.problem(dump)?.let { "$it\n\n" }.orEmpty()
        return Launch.Blocked(
            before + "${g.name} must be prepared once before you can play it. It takes ${NxPrepareRows.time(g.titleId, whole)} in the background" +
                (if (whole) ", best on the charger." else ".") + " You can keep using the app.",
            NxPrepareRows.prepare(key, "Prepare"),
        )
    }

    /** MainActivity.start */
    private fun start(g: Game, title: String, agree: Boolean) = ActivityAction { a ->
        if (agree) agreed += g.gameDir
        NxLibrary.tried(a, g.titleId)
        Ondevice.playTakesLead(a)
        Game.touch(a, g)
        GameReturn.remember(a, g.titleId, title, g.gameDir, g.packDir)
        a.startActivity(
            Intent(a, GameActivity::class.java)
                .putExtra("title_id", g.titleId).putExtra("name", title).putExtra("game", g.gameDir).putExtra("pack", g.packDir),
        )
    }

    private const val TAG = "nxnative"
}
