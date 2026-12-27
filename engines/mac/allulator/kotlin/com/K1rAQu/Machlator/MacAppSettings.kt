package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.AiFiles
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.allulator.core.oneForEachTopic
import java.io.File
import java.io.IOException

/** What all Mac games share: files the person brings, folders, clean-up. */
internal object MacAppSettings {
    private val PACKS = listOf(".aar", ".zip", ".tar", ".tzst", ".zst", ".gz", ".xz")

    fun sections(ctx: Context): List<SettingsSection> = listOf(
        SettingsSection(Topic.STORAGE, "", installing(ctx)),
        SettingsSection(Topic.STORAGE, "", listOf(MacPc.row(ctx))),
        SettingsSection(Topic.STORAGE, "", cleanUp(ctx)),
        SettingsSection(Topic.SYSTEM, "", listOf(language(ctx))),
    ).oneForEachTopic("Mac games")

    // ---- the NPU's files ----

    object Ai : AiFiles {
        override fun page(ctx: Context): Setting.Page? =
            if (Components.npuPacks(ctx).isEmpty() && !Components.npuPossible()) null
            else Setting.Page("npu", "Files for the AI processor", if (Components.npuPossible()) "For AMD FSR 4 Lite and Arm NFRU, in Mac games" else "For AMD FSR 4 Lite, in Mac games", Components.npuPack(ctx)?.let { packName(it) } ?: "None") { c -> npuPage(c) }

        override fun install(ctx: Context, file: File, progress: Progress): TaskResult = addPack(ctx, file, progress)
    }

    private fun packName(p: NpuPacks.Pack) = (if (p.version.isEmpty()) "Hexagon V${p.arch}" else "${p.version}, Hexagon V${p.arch}")

    private fun npuPage(ctx: Context): List<SettingsSection> {
        val packs = Components.npuPacks(ctx)
        val now = Components.npuPack(ctx)
        val chip = Components.npuArch()
        val arch = chip?.takeIf { NpuFiles.known(it) }
        val nfru = NfruFile.installed(ctx.macFilesDir)
        fun origin(p: NpuPacks.Pack) = if (p.downloaded) "Downloaded" else p.source
        fun fits(p: NpuPacks.Pack) = if (chip == null || chip == p.arch) "" else "For another chip: it will most likely not start"
        return listOf(
            SettingsSection(Topic.PICTURE, "In use", listOfNotNull(
                if (packs.isEmpty()) Setting.Info("npu_none", "No files yet", "The GPU does the work until you add them.")
                else Setting.Choice("npu_pack", "Files", now?.let { fits(it) } ?: "", packs.map { Option(it.id, packName(it), fits(it).ifEmpty { origin(it) }) }, now?.id ?: "") {
                    NpuPacks.choose(ctx.macFilesDir, it)
                })),
            SettingsSection(Topic.PICTURE, "Add", listOfNotNull(
                Setting.Task("npu_import", "Add from a file", "Qualcomm's package (QNN) as you have it.", pick = FilePick("Pick the package", false, PACKS)) { c, input, progress ->
                    input.path?.let { addPack(c, File(it), progress) } ?: TaskResult.failed("Pick a file.")
                },
                if (arch == null || packs.any { it.downloaded && it.arch == arch }) null else Setting.Task("npu_download", "Download from Qualcomm",
                    "Downloads ${sizeText(NpuFiles.downloadBytes(arch))} from Maven Central, where Qualcomm publishes it.",
                    confirm = "Download ${sizeText(NpuFiles.downloadBytes(arch))} from the internet? It takes ${sizeText(NpuFiles.diskBytes(arch))} on the phone. " +
                        "By downloading you accept the ${NpuFiles.LICENSE_NAME}.") { c, _, progress -> download(c, arch, progress) },
            )),
            SettingsSection(Topic.PICTURE, "Arm NFRU", if (!nfru && !Components.npuPossible()) emptyList() else listOf(
                if (nfru) Setting.Task("nfru_delete", "Delete NFRU", "", sizeText(NfruFile.BYTES), danger = true, confirm = "Delete this file?") { c, _, _ ->
                    if (GameRemoval.gameRunning(c)) TaskResult.failed("Quit the running game first.")
                    else { NfruFile.delete(c.macFilesDir); TaskResult.done("Deleted") }
                }
                else Setting.Task("nfru_download", "Download NFRU", "Arm's neural network that adds frames to a game. It needs Qualcomm's files too.",
                    confirm = "Download ${sizeText(NfruFile.BYTES)} from Arm's page on huggingface.co? By downloading you accept the ${NfruFile.LICENSE_NAME}, which is on that page.") {
                    c, _, progress -> downloadNfru(c, progress) })),
            SettingsSection(Topic.PICTURE, "Delete", packs.map { pack ->
                Setting.Task("npu_delete ${pack.id}", "Delete ${packName(pack)}", origin(pack), sizeText(pack.size), danger = true, confirm = "Delete these files?") { c, _, _ ->
                    if (GameRemoval.gameRunning(c)) TaskResult.failed("Quit the running game first.")
                    else if (NpuPacks.delete(c.macFilesDir, pack.id)) TaskResult.done("Deleted") else TaskResult.failed("The files could not be deleted.")
                }
            }),
        ).filter { it.items.isNotEmpty() }
    }

    @Synchronized  // [MacInbox] may be at work
    fun addPack(ctx: Context, from: File, progress: Progress): TaskResult = try {
        val pack = from.inputStream().use { input ->
            NpuPacks.install(ctx.macFilesDir, from.name, input, from.length(), Components.npuArch(), { progress.cancelled() }) { share ->
                progress.step("Unpacking", (share * 100).toInt().coerceIn(0, 100))
            }
        }
        NpuPacks.choose(ctx.macFilesDir, pack.id)
        TaskResult.done("Added ${packName(pack)}")
    } catch (e: NpuPacks.Refused) {
        when (e.why) {
            NpuPacks.Why.CANCELLED -> TaskResult.done()
            NpuPacks.Why.NOT_ARCHIVE -> TaskResult.failed("This file is not a package that can be opened.")
            NpuPacks.Why.MISSING -> TaskResult.failed("Something is missing in this package: ${e.what}.")
            NpuPacks.Why.TOO_BIG -> TaskResult.failed("This package is far too large to be the right one.")
            NpuPacks.Why.WRONG_FILE, NpuPacks.Why.DAMAGED -> TaskResult.failed("This package is damaged or not the right one: ${e.what}.")
        }
    } catch (e: IOException) {
        TaskResult.failed("The package could not be read or saved. Is there free space?")
    }

    private fun download(ctx: Context, arch: String, progress: Progress): TaskResult = try {
        val dir = NpuPacks.downloadDir(ctx.macFilesDir, arch)
        progress.step("Downloading", 0)
        NpuFiles.install(dir, arch, NpuFiles.Http(), { progress.cancelled() }, { NpuPacks.describe(it, NpuFiles.VERSION, arch, "") }) { share ->
            progress.step("Downloading", (share * 100).toInt().coerceIn(0, 100))
        }
        NpuPacks.choose(ctx.macFilesDir, dir.name)
        TaskResult.done("Downloaded")
    } catch (e: IOException) {
        StoreLog.i("MLR_STORE", "npu download: $e")
        if (progress.cancelled()) TaskResult.done() else TaskResult.failed("The download did not finish. Check the connection and the free space, then try again.")
    }

    private fun downloadNfru(ctx: Context, progress: Progress): TaskResult = try {
        progress.step("Downloading", 0)
        NfruFile.install(ctx.macFilesDir, cancelled = { progress.cancelled() }) { share -> progress.step("Downloading", (share * 100).toInt().coerceIn(0, 100)) }
        TaskResult.done("Downloaded")
    } catch (e: IOException) {
        StoreLog.i("MLR_STORE", "nfru download: ${Https.reason(e)}")
        if (progress.cancelled()) TaskResult.done() else TaskResult.failed("The download did not finish. Check the connection and the free space, then try again.")
    }

    // ---- storage ----

    private fun installing(ctx: Context): List<Setting> {
        val dir = DmgInstallUi.defaultInstallDir(ctx)
        return listOfNotNull(
            Setting.Task("install_dir", "Folder for games from disk images", "", dir.path, pick = FilePick("Pick a folder for games", true)) { c, input, _ ->
                val picked = input.path?.let { File(it) }
                val wrong = picked?.let { DmgInstallUi.folderProblem(it) }
                when {
                    picked == null -> TaskResult.failed("Pick a folder.")
                    wrong != null -> TaskResult.failed("Games can't go there: $wrong.")
                    else -> { DmgInstallUi.setDefaultInstallDir(c, picked); TaskResult.done("Games go to ${picked.path}") }
                }
            },
            Setting.Toggle("accept_changed", "Install even if files differ from the signature", "For disk images that were changed after the game was signed. The game may lack sound or close.",
                DmgInstallUi.acceptSealMismatch(ctx)) { DmgInstallUi.setAcceptSealMismatch(ctx, it) },
            if (dir.absolutePath == DmgInstallUi.builtInInstallDir().absolutePath) null else Setting.Task("install_dir_reset", "Use the usual folder again",
                DmgInstallUi.builtInInstallDir().path) { c, _, _ -> DmgInstallUi.setDefaultInstallDir(c, null); TaskResult.done() },
        )
    }

    /** What removed games left behind but their saves. */
    private fun leftOvers(ctx: Context): List<File> {
        val known = GameLibrary.load(ctx).map { GameLibrary.safeId(it.id) }.toSet()
        return File(ctx.macFilesDir, "games").listFiles().orEmpty().filter { it.isDirectory && it.name !in known }
    }

    private fun leftOverSize(dir: File): Long = MacFiles.size(dir) - MacFiles.size(File(dir, "data/home")) - MacFiles.size(File(dir, "data/save_backups"))

    private fun cleanUp(ctx: Context): List<Setting> {
        val logs = LogCleanup.scan(ctx, null, GameRemoval.gameRunning(ctx))
        val left = leftOvers(ctx)
        val size = left.sumOf { leftOverSize(it) }
        return listOfNotNull(
            if (logs.items.isEmpty()) null else MacFiles.logsTask("Delete logs", "", logs) {
                LogCleanup.scan(it, null, GameRemoval.gameRunning(it))
            },
            if (size < 1L shl 20) null else Setting.Task("left_overs", "Delete what removed games left", "Prepared shaders and settings. Saves are kept.", sizeText(size),
                confirm = "Delete ${sizeText(size)}? The saves stay.") { c, _, _ ->
                leftOvers(c).forEach { GameLibrary.deleteOwnData(c, it.name, false) }
                TaskResult.done("Deleted")
            },
        )
    }

    // ---- language ----

    private fun language(ctx: Context): Setting {
        val p = ctx.getSharedPreferences(LogStorage.PREFS_NAME, Context.MODE_PRIVATE)
        return Setting.Choice("language", "Language of the start screen and messages in games", "", listOf(Option("", "Same as the phone")) +
            L10n.LANGUAGES.filter { it.first != L10n.AUTO }.map { (code, name) -> Option(code, name) }, p.getString(L10n.KEY_LANGUAGE, "").takeIf { it != L10n.AUTO } ?: "") { v ->
            p.edit().apply { if (v.isEmpty()) remove(L10n.KEY_LANGUAGE) else putString(L10n.KEY_LANGUAGE, v) }.apply()
        }
    }
}
