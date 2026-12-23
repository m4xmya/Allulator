package dev.nxnative.android

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.io.IOException

/**
 * One folder for the saves of every Switch 2 game, in place of Allulator's own (nx's shared saves folder: Prefs.savesRoot, which a start reads). Saves are only copied:
 * the ones in the old place stay, and a save that is replaced is backed up first.
 */
internal object NxSavesFolder {
    /** Save folders that were used once and are not any more: a save in one of them is older than the one in use. Their paths, one on a line */
    private const val LEFT = "saves_left"

    fun rows(ctx: Context): List<Setting> {
        val now = Prefs.savesRoot(ctx)
        val rows = mutableListOf<Setting>(Setting.Task(
            "nx.saves.folder", "Keep the saves in a folder of yours", if (now == null) "They stay there when Allulator is uninstalled" else "Pick another folder", now?.let(NxLibrary::place) ?: "",
            confirm = "The saves of all Switch 2 games are copied into this folder, and the games use them there. A game that already has a save in it plays with that one. The saves in the old place are kept.",
            pick = FilePick("Pick a folder for the saves", true),
        ) { c, input, p ->
            val dir = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
            if (!NxLibrary.mayRead(c, dir)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
            when (SavesRoot.validateCandidate(dir, AppStorage.root(c), Game.load(c).map { it.gameDir })) {
                SavesRoot.Validation.OK -> move(c, dir, p)
                SavesRoot.Validation.IS_APP_SAVES -> move(c, null, p)
                SavesRoot.Validation.INSIDE_GAME -> TaskResult.failed("This folder belongs to a game. Pick another one.")
                SavesRoot.Validation.INSIDE_APP_OTHER -> TaskResult.failed("This folder is used by Allulator itself. Pick another one.")
                SavesRoot.Validation.NOT_WRITABLE -> TaskResult.failed("Allulator cannot write in this folder. Pick another one.")
                else -> TaskResult.failed("This folder is not there any more.")
            }
        })
        if (now != null) rows += Setting.Task(
            "nx.saves.own", "Use Allulator's own folder again", "The saves are copied back",
            confirm = "The saves of all Switch 2 games are copied back into Allulator's own folder. The ones in ${NxLibrary.place(now)} are kept.",
        ) { c, _, p -> move(c, null, p) }
        return rows
    }

    /** @param to null: Allulator's own folder */
    private fun move(ctx: Context, to: File?, p: Progress): TaskResult {
        NxLibrary.hold(ctx)?.let { return TaskResult.failed(it) }
        val was = Prefs.savesRoot(ctx)
        val root = to ?: AppStorage.saves(ctx)
        if (SaveStore.same(was?.let(::File) ?: AppStorage.saves(ctx), root)) return TaskResult.done("The saves are in this folder already.")
        val games = Game.load(ctx).associateBy { it.titleId }
        // Also the saves of games that left the library: added again, they go on where they were
        val old = (was?.let(::File) ?: AppStorage.saves(ctx)).list().orEmpty().filter { it.matches(Regex("[0-9A-F]{16}(_.*)?")) }.map { it.take(16) }
        val ids = (games.keys + old).distinct().filter { Prefs.folder(ctx, "save_$it") == null }
        val held = mutableListOf<String>()
        try {
            for (id in ids) if (!NxLibrary.isBusy(id) && NxLibrary.take(id)) held += id else return TaskResult.failed("Other work on ${games[id]?.name ?: "a game"} is still running. Wait until it is done.")
            return copy(ctx, was, to, root, ids.associateWith { games[it] }, p)
        } catch (e: IOException) {
            return NxRows.failed("The saves could not all be copied, so the games use them where they were", e)
        } catch (e: RuntimeException) {
            return NxRows.failed("The saves could not all be copied, so the games use them where they were", e)
        } finally {
            held.forEach(NxLibrary::give)
            NxLibrary.forgetAll()
        }
    }

    private fun copy(ctx: Context, was: String?, to: File?, root: File, titles: Map<String, Game?>, p: Progress): TaskResult {
        val left = Prefs.of(ctx).getString(LEFT, "").orEmpty().split("\n").filter(String::isNotEmpty).toMutableSet()
        fun keep() = Prefs.of(ctx).edit().putString(LEFT, left.joinToString("\n")).commit()
        class Pair(val id: String, val from: File, val at: File)
        val all = mutableListOf<Pair>()
        for ((id, g) in titles) {
            val from = if (g != null) Folders.save(ctx, g) else if (was != null) SavesRoot.saveDir(File(was), id) else AppStorage.save(ctx, id)
            for (u in Users.list(ctx)) all += Pair(id, Users.saveDir(from, u.uid), Users.saveDir(SavesRoot.saveDir(root, id), u.uid))
        }
        val mine = all.filter { !SaveStore.same(it.from, it.at) && NxSaves.hasSave(it.from) }
        val (go, there) = mine.partition { !NxSaves.hasSave(it.at) || SaveStore.canon(it.at) in left }
        NxRows.noRoom(root, go.sumOf { StorageScan.size(it.from) + StorageScan.size(SaveStore.device(it.from)) } + (16L shl 20))?.let { return it }
        for ((i, s) in go.withIndex()) {
            p.step("Copying the saves", 100 * i / go.size)
            SaveStore.recover(s.from)
            // Copied and compared before anything in the new place is replaced, and what is there is backed up
            SaveStore.restore(s.from, s.at, titles[s.id]?.let { SaveUi.target(ctx, it) } ?: SaveZip.appBackups(AppStorage.root(ctx), s.id), SaveUi.stamp())
            if (left.add(SaveStore.canon(s.at))) keep()   // until all of it is done the old place is the one in use
        }
        Prefs.savesRoot(ctx, to?.path)
        for (s in all) { left += SaveStore.canon(s.from); left -= SaveStore.canon(s.at) }
        keep()
        val place = if (to == null) "Allulator's own folder" else NxLibrary.place(to.path)
        val names = there.map { titles[it.id]?.name ?: it.id }.distinct()
        return TaskResult.done("The saves are in $place now. " + (if (go.size == 1) "1 was copied." else "${go.size} were copied.") + if (names.isEmpty()) "" else " Already there, and used from now on: ${names.joinToString()}.")
    }
}
