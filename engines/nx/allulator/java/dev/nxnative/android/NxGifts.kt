package dev.nxnative.android

import android.content.Context
import com.allulator.core.FilePick
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * Gifts and events that a game took from the internet, from files (nx's BcatUi over plain files; what fits is BcatImport's to say). A game reads them when it starts, so
 * they are changed under the lock that a start takes. Saves are not touched.
 */
internal object NxGifts {
    fun page(ctx: Context, key: String, g: Game): Setting {
        val kind = BcatImport.giftExtension(g.titleId)
        return Setting.Page(
            "nx.gifts", "Gifts and events", if (kind != null) "Mystery gifts and events from files" else "Only for a game that had events over the internet", count(ctx, g.titleId).let { if (it == 0) "None" else NxSaves.files(it) },
        ) { c -> sections(c, key) }
    }

    private fun count(ctx: Context, id: String) = AppStorage.bcat(ctx, id).walkTopDown().count { it.isFile }

    private fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val id = g.titleId
        val kind = BcatImport.giftExtension(id)
        val rows = mutableListOf<Setting>()
        rows += Setting.Task(
            "nx.gifts.file", "Add from a file", if (kind == null) "A .zip with the event's files" else "A gift ($kind) or a .zip", pick = FilePick("Pick the file", false, if (kind == null) listOf(".zip") else listOf(".zip", kind, ".bin")),
        ) { c, input, p -> add(c, key, input.path, p::step) }
        rows += Setting.Task(
            "nx.gifts.folder", "Add from a folder", if (BcatImport.acceptsEventGallery(id)) "With gifts, or an event from the EventsGallery collection" else "With everything that belongs to it", pick = FilePick("Pick the folder", true),
        ) { c, input, p -> add(c, key, input.path, p::step) }
        if (count(ctx, id) > 0) rows += Setting.Task(
            "nx.gifts.clear", "Remove them all", "What the game has taken already stays in the save", danger = true, confirm = "The gifts and events that were added to ${g.name} are deleted from Allulator. The save stays.",
        ) { c, _, _ ->
            NxRows.alone(c, key) {
                val at = AppStorage.bcat(c, id)
                locked(at) {
                    PackZip.recover(at)
                    SaveStore.deleteTree(at)
                }
                if (at.exists()) TaskResult.failed("Some files could not be deleted.") else TaskResult.done("They are removed.")
            }
        }
        return listOf(SettingsSection(Topic.SYSTEM, "Gifts and events", rows, "The game finds them at its next start, where it would look for them over the internet."))
    }

    private fun add(ctx: Context, key: String, path: String?, step: (String, Int) -> Unit): TaskResult {
        val from = path?.let(::File) ?: return TaskResult.failed("Nothing was picked.")
        if (!NxLibrary.mayRead(ctx, from)) return TaskResult.failed(NxLibrary.NO_ACCESS)
        return NxRows.alone(ctx, key) {
            step("Adding the files", -1)
            val id = NxLibrary.of(ctx, key).titleId
            val at = AppStorage.bcat(ctx, id)
            val n = locked(at) { BcatImport.install(at, id) { read, to -> if (from.isDirectory) tree(from, read, to, to, 0) else file(from, id, read, to) } }
            TaskResult.done(if (n == 1) "1 file is added." else "$n files are added.")
        }
    }

    private fun <T> locked(at: File, work: () -> T): T {
        at.parentFile!!.mkdirs()
        return (SaveStore.tryLock(at) ?: throw IOException("The game is running. Stop it first.")).use { work() }
    }

    private fun file(from: File, id: String, read: BcatImport, to: File) = BufferedInputStream(FileInputStream(from)).use { input ->
        val kind = BcatImport.giftExtension(id)
        input.mark(4)
        val head = Streams.readUpTo(input, 4)
        input.reset()
        val zip = head.size == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && (head[2].toInt() == 3 && head[3].toInt() == 4 || head[2].toInt() == 5 && head[3].toInt() == 6)
        if (!zip && kind != null && BcatImport.giftFile(from.name, kind)) read.file(to, File(to, BcatImport.component(from.name)), input) else read.zip(to, input)
    }

    private fun tree(from: File, read: BcatImport, root: File, to: File, depth: Int) {
        for (f in from.listFiles() ?: throw IOException("The folder ${from.name} cannot be read.")) {
            if (depth >= BcatImport.MAX_DEPTH) throw IOException("There are too many folders inside each other.")
            val at = File(to, BcatImport.component(f.name))
            if (f.isDirectory) {
                read.directory(root, at)
                tree(f, read, root, at, depth + 1)
            } else FileInputStream(f).use { read.file(root, at, it) }
        }
    }
}
