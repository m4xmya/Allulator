package dev.nxnative.android

import android.content.Context
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic

/** What can be deleted without losing a game or a save (StorageScan), with its size. */
internal object NxStorage {
    /** The scan's kinds in the order they are offered: what nobody misses first */
    private val TEXT = mapOf(
        StorageScan.Kind.OLD_SHADERS to ("Old shaders" to "Of earlier versions of Allulator, no longer used"),
        StorageScan.Kind.UNFINISHED to ("Unfinished copies" to "Left by an import or a copy that was stopped"),
        StorageScan.Kind.DOWNLOADS to ("Downloads" to "Left over from drivers and updates"),
        StorageScan.Kind.FILEBACK to ("Memory files" to "Left by a game that was closed by Android"),
        StorageScan.Kind.OLD_LOGS to ("Old logs" to "The newest log of each game stays"),
        StorageScan.Kind.LAYER to ("Shaders built while playing" to "The games build them again, and stutter until then"),
        StorageScan.Kind.GAME_TEMP to ("Temporary files of the games" to "They come back while you play, and the first minutes may stutter"),
        StorageScan.Kind.UNUSED_PACKS to ("Prepared data of removed games" to "A game you add again must be prepared again"),
        StorageScan.Kind.UNUSED_COPIES to ("Copies of removed games" to "Copies inside Allulator that no game in the library uses"),
    )

    fun sections(ctx: Context): List<SettingsSection> {
        NxLibrary.hold(ctx)?.let { return listOf(SettingsSection(Topic.STORAGE, "Clean up", listOf(Setting.Info("nx.storage.hold", "Not now", it)))) }
        val found = scan(ctx)
        val rows = TEXT.mapNotNull { (kind, text) -> found[kind]?.takeIf { it.isNotEmpty() }?.let { row(kind, text.first, text.second, StorageScan.total(it)) } }
        if (rows.isEmpty()) return listOf(SettingsSection(Topic.STORAGE, "Clean up", listOf(Setting.Info("nx.storage.none", "Nothing to clean up", "There are no leftovers."))))
        return listOf(SettingsSection(Topic.STORAGE, "Clean up", rows, "Saves and your own game files are never deleted here."))
    }

    private fun row(kind: StorageScan.Kind, title: String, note: String, size: Long) = Setting.Task(
        "nx.storage." + kind.name, title, note, StorageScan.bytes(size), true, "$title: ${StorageScan.bytes(size)} is deleted. $note.",
    ) { ctx, _, p ->
        NxLibrary.hold(ctx)?.let { return@Task TaskResult.failed(it) }
        p.step("Deleting", -1)
        val items = scan(ctx)[kind].orEmpty()   // looked at again: something may have changed since the page was read
        val r = StorageScan.delete(StorageUi.roots(ctx, Game.load(ctx)), items)
        NxLibrary.forgetAll()
        if (r.problems.isEmpty()) return@Task TaskResult.done("${StorageScan.bytes(r.freed)} freed.")
        android.util.Log.w("nxnative", "clean up $kind: ${r.problems}")
        TaskResult.failed("Some files could not be deleted. ${StorageScan.bytes(r.freed)} freed.")
    }

    private fun scan(ctx: Context): Map<StorageScan.Kind, List<StorageScan.Item>> {
        val games = Game.load(ctx)
        return StorageScan.byKind(StorageScan.scan(StorageUi.roots(ctx, games), StorageUi.listed(games), BuildConfig.NX_DMSH_VK_CHAIN, Updater.pending()))
    }
}
