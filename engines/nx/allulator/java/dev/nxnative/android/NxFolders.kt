package dev.nxnative.android

import android.content.Context
import android.os.Environment
import android.util.Log
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/**
 * Folders that are looked through for new games: when one is added, once each time the app starts, and when asked (nx's GamesFolders, by path). What a game is, the walk and
 * what a look remembers are GamesFolder's: a game that was removed from the library stays out of it at the next start. A look only puts games into the library, the person
 * decides which are prepared.
 */
internal object NxFolders {
    private const val KEY = "look_folders"

    fun list(ctx: Context): List<String> = Prefs.of(ctx).getString(KEY, "").orEmpty().split("\n").filter(String::isNotEmpty)

    private fun keep(ctx: Context, l: List<String>) = Prefs.of(ctx).edit().putString(KEY, l.joinToString("\n")).commit()

    private fun seenFile(ctx: Context) = File(NxDirs.noBackup(ctx), "look_seen.tsv")
    private fun factsFile(ctx: Context) = File(NxDirs.noBackup(ctx), "look_facts.tsv")

    fun page(ctx: Context): Setting = Setting.Page(
        "nx.folders", "Games folders", "Allulator looks in them for new Switch 2 games each time it starts", list(ctx).size.let { if (it == 0) "None" else "$it" },
    ) { sections(it) }

    private fun sections(ctx: Context): List<SettingsSection> {
        val all = list(ctx)
        val rows = mutableListOf<Setting>(Setting.Task("nx.folders.add", "Add a games folder", "Every game in it joins your library", pick = FilePick("Pick the folder with your games", true)) { c, input, p ->
            add(c, input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder."), p::step)
        })
        if (all.isNotEmpty()) rows += Setting.Task("nx.folders.look", "Look for new games now", "Also adds games that you removed from the library") { c, _, p ->
            p.step("Looking for games", -1)
            said(look(c, GamesFolder.Trigger.LOOK, list(c)))
        }
        val out = mutableListOf(SettingsSection(Topic.STORAGE, "Games folders", rows, "New games are only added. You decide which ones are prepared."))
        if (all.isNotEmpty()) out += SettingsSection(Topic.STORAGE, "Stop looking in a folder", all.map { path ->
            Setting.Task("nx.folder.$path", NxLibrary.place(path), if (File(path).isDirectory) "" else "Not there now", confirm = "Allulator does not look in this folder any more. Its games stay in your library and on the phone.") { c, _, _ ->
                forget(c, path)
                TaskResult.done()
            }
        })
        return out
    }

    private fun add(ctx: Context, dir: File, step: (String, Int) -> Unit): TaskResult {
        if (!NxLibrary.mayRead(ctx, dir) || !Environment.isExternalStorageManager()) return TaskResult.failed(NxLibrary.NO_ACCESS)
        if (!dir.isDirectory) return TaskResult.failed("This folder is not there any more.")
        if (SaveStore.same(dir, Environment.getExternalStorageDirectory()) || dir.absoluteFile.parentFile?.path == "/storage") return TaskResult.failed("This is the whole storage. Pick the folder with your games.")
        val path = GameList.canon(dir.path)
        val all = list(ctx)
        if (path !in all) keep(ctx, all + path)
        step("Looking for games", -1)
        return said(look(ctx, GamesFolder.Trigger.ADDED, listOf(path)))
    }

    private fun forget(ctx: Context, path: String) {
        keep(ctx, list(ctx) - path)
        synchronized(this) { GamesFolder.Seen.load(seenFile(ctx)).run { forget(path); save(seenFile(ctx)) } }
    }

    /** @param wrong the games that cannot be added, with the reason. @param gone the folders that could not be read */
    class Look(val added: List<String>, val wrong: List<Pair<String, String>>, val gone: List<String>)

    private fun said(l: Look): TaskResult {
        val parts = mutableListOf<String>()
        parts += when (l.added.size) { 0 -> "No new games."; 1 -> "${l.added[0]} is added."; else -> "${l.added.size} games are added." }
        if (l.wrong.isNotEmpty()) parts += "Not added: " + l.wrong.take(5).joinToString(" ") { "${it.first}. ${it.second}" } + if (l.wrong.size > 5) " And ${l.wrong.size - 5} more." else ""
        if (l.gone.isNotEmpty()) parts += "Not there now: ${l.gone.joinToString { NxLibrary.place(it) }}."
        return if (l.added.isEmpty() && (l.wrong.isNotEmpty() || l.gone.isNotEmpty())) TaskResult.failed(parts.joinToString(" ")) else TaskResult.done(parts.joinToString(" "))
    }

    /** The look of the app's start: once in a process, and quick, since a file that did not change is not read again */
    fun start(ctx: Context) {
        if (list(ctx).isEmpty() || !Environment.isExternalStorageManager() || !GamesFolder.startDue()) return
        val l = look(ctx, GamesFolder.Trigger.START, list(ctx))
        if (l.added.isNotEmpty() || l.wrong.isNotEmpty()) Log.i("nxnative", "games folders: added ${l.added}, not added ${l.wrong}")
    }

    @Synchronized fun look(ctx: Context, why: GamesFolder.Trigger, folders: List<String>): Look {
        val added = mutableListOf<String>()
        val wrong = mutableListOf<Pair<String, String>>()
        val gone = mutableListOf<String>()
        val seen = GamesFolder.Seen.load(seenFile(ctx))
        val facts = GamesFolder.Cache.load(factsFile(ctx), Job.installed(ctx).toString())
        for (path in folders) {
            val r = GamesFolder.scan(GamesFolder.PathTree(File(path)), GamesFolder.DEPTH) { facts.get(it) }
            if (!r.listed) { gone += path; continue }
            for (e in GamesFolder.pick(why, path, r.games + r.wrongCase, seen) { NxLibrary.at(ctx, it.file) != null }) {
                val f = NxFind.find(ctx, e.file).singleOrNull() ?: continue
                val a = NxAdd.card(ctx, f)
                if (a.game != null) added += f.title else wrong += f.title to (a.error ?: continue)
            }
        }
        seen.save(seenFile(ctx))
        facts.save(factsFile(ctx))
        return Look(added, wrong, gone)
    }
}
