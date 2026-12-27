package dev.nxnative.android

import android.content.Context
import android.util.Log
import com.allulator.core.FilePick
import com.allulator.core.GameFolders
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/** A game's prepared data and shaders as files to carry to another phone: PackUi without its dialogs. */
internal object NxPacks {
    private const val MB = 1L shl 20

    fun exportRow(key: String, title: String = "Export prepared data") = Setting.Task(
        "nx.pack.export", title, "For another phone, so the game need not be prepared there. Without your save and the game itself",
        pick = FilePick("Pick a folder for the file", true),
    ) { ctx, input, progress ->
        val to = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder.")
        if (!NxLibrary.mayRead(ctx, to)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(ctx, key) { export(ctx, key, to) { progress.step(it, -1) } }
    }

    private fun export(ctx: Context, key: String, to: File, step: (String) -> Unit): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val dir = File(g.packDir)
        val pack = NxLibrary.pack(dir)
        if (pack == null || pack.unfinishedModule() != null || preparing(ctx, key)) return TaskResult.failed("${g.name} has no finished prepared data yet.")
        if (!SaveZip.writable(to)) return TaskResult.failed("Allulator cannot write in this folder. Pick another one.")
        NxRows.noRoom(to, StorageScan.size(dir) + 64 * MB)?.let { return it }
        step("Exporting. This can take some minutes")
        val zip = PackZip.export(dir, to)
        val nice = PackZip.freeFile(to, "Allulator ${g.titleId} ${pack.version.replace(Regex("[^0-9A-Za-z._-]"), "_")}.zip")
        val out = if (zip.renameTo(nice)) nice else zip
        return TaskResult.done("Saved as ${out.name} (${SaveStore.size(out.length())}).")
    }

    fun importRow(key: String, title: String = "Import prepared data") = Setting.Task(
        "nx.pack.import", title, "From another phone, for the same version of this game", pick = NxPrepareRows.PACK_PICK,
    ) { ctx, input, progress ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        if (!NxLibrary.mayRead(ctx, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(ctx, key) { importData(ctx, key, from) { progress.step(it, -1) } }
    }

    fun importData(ctx: Context, key: String, from: File, step: (String) -> Unit): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val id = g.titleId
        step("Checking the file")
        val theirs = try {
            PackZip.titleOf(from)
        } catch (e: IOException) {
            Log.w("nxnative", "import $from: $e")
            return TaskResult.failed("This file holds no prepared data, or it is damaged.")
        }
        if (theirs != id) return TaskResult.failed("This data is for ${Profile.of(theirs)?.name ?: "another game"}, not for ${g.name}.")
        val target = AppStorage.pack(ctx, id)
        val packs = target.parentFile!!
        NxRows.noRoom(packs, (if (from.isDirectory) StorageScan.size(from) else from.length()) + 256 * MB)?.let { return it }
        if (preparing(ctx, key)) return TaskResult.failed("The game is being prepared. Pause that first.")
        step("Importing. This can take some minutes")
        val part = PackZip.stage(from, packs, id)
        try {
            PackCheck.blocking(ctx, part, File(g.gameDir))?.let {
                Log.w("nxnative", "import $from: $it")
                return TaskResult.failed("This data was made for another version of ${g.name}. Nothing was changed.")
            }
            if (SaveUi.gameRunning(ctx, g)) return TaskResult.failed("${g.name} was started meanwhile. Nothing was changed.")
            PackZip.swapIn(part.dir, target)
        } finally {
            if (part.dir.exists()) SaveStore.deleteTree(part.dir)
        }
        NxPrepare.replaced(ctx, g)
        // the imported data is the app's own; a folder picked earlier would win over it
        val old = Folders.pickedPack(ctx, id)
        Folders.pickedPack(ctx, id, null)
        if (old != null && old == Prefs.folder(ctx, "pack")) Prefs.folder(ctx, "pack", null)
        NxLibrary.usePack(ctx, File(g.gameDir), target)
        GameFolders.putAway(ctx, NxHome.uid(key), listOf(from), "shaders brought in")
        return TaskResult.done(
            if (NxLibrary.hasShaders(ctx, target, id)) "${g.name} has its prepared data." else "The data is in place, but its shaders are for another version of Allulator.",
        )
    }

    fun importShadersRow(key: String, title: String = "Import shaders") = Setting.Task(
        "nx.pack.shaders", title, "The file dmsh_vk.lib, made for this game on a computer", pick = FilePick("Pick the shader file", false, listOf(".lib")),
    ) { ctx, input, progress ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        if (!NxLibrary.mayRead(ctx, from)) return@Task TaskResult.failed(NxLibrary.NO_ACCESS)
        NxRows.alone(ctx, key) {
            progress.step("Importing the shaders", -1)
            importShaders(ctx, key, from)
        }
    }

    /** PackUi.importLibraryRun: checked under a temporary name, then renamed in */
    fun importShaders(ctx: Context, key: String, from: File): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        if (NxLibrary.pack(File(g.packDir)) == null) return TaskResult.failed("Prepare the game first, or import its prepared data.")
        if (preparing(ctx, key)) return TaskResult.failed("The game is being prepared. Wait until it is done.")
        val shaders = File(g.packDir, "shaders")
        if (!shaders.isDirectory && !shaders.mkdirs()) return TaskResult.failed("Allulator cannot write to the game's prepared data.")
        NxRows.noRoom(shaders, from.length() + 64 * MB)?.let { return it }
        val tmp = File(shaders, ".import-dmsh_vk.lib.tmp")
        try {
            from.inputStream().use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 1 shl 20); o.fd.sync() } }
            val h = ShaderLibs.header(tmp)
            val bad = ShaderLibs.importProblem(
                h, tmp.length(), g.titleId, BuildConfig.NX_DMSH_VK_CHAIN, BuildConfig.NX_DMSH_VK_ABI, BuildConfig.NX_DMSH_VK_ABI_COMPAT, Profile.of(g.titleId)?.shaderInputs,
            )
            if (bad != null) {
                Log.w("nxnative", "import $from: $bad")
                return TaskResult.failed("This shader file does not fit this game or this version of Allulator. Nothing was changed.")
            }
            if (SaveUi.gameRunning(ctx, g)) return TaskResult.failed("${g.name} was started meanwhile. Nothing was changed.")
            val dir = File(shaders, "v-" + h.vkChain)
            if (!dir.isDirectory && !dir.mkdirs()) return TaskResult.failed("Allulator cannot write to the game's prepared data.")
            // the stamp first: one of the library this replaces would name other inputs
            val stamp = File(dir, "inputs.tsv.tmp")
            stamp.writeText("# the game and the profile inputs this library was built from\ngame\t${h.game}\ninputs\t${h.inputs}\n")
            if (!stamp.renameTo(File(dir, "inputs.tsv")) || !tmp.renameTo(File(dir, "dmsh_vk.lib"))) return TaskResult.failed("The shaders could not be put in place.")
        } finally {
            tmp.delete()
        }
        GameFolders.putAway(ctx, NxHome.uid(key), listOf(from), "shaders brought in")
        return TaskResult.done("The shaders are in place.")
    }

    private fun preparing(ctx: Context, key: String): Boolean = NxLibrary.of(ctx, key)?.let { NxPrepare.isFor(NxPrepare.running(ctx), it) } == true
}
