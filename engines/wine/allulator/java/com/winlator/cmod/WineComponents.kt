package com.winlator.cmod

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.preference.PreferenceManager
import com.allulator.core.FilePick
import com.allulator.core.Option
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.contents.ContentProfile
import com.winlator.cmod.contents.ContentProfile.ContentType
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.contents.Downloader
import com.winlator.cmod.contents.DriverPackageInstaller
import com.winlator.cmod.contents.OpenGLDriverManager
import com.winlator.cmod.contents.RemoteDriverCatalog
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.ProtonPackageManager
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRuntimeGuard
import com.winlator.cmod.ui.settings.orderSettingsVersions
import com.winlator.cmod.ui.settings.readConfig
import java.io.File
import java.util.concurrent.CancellationException

/** The parts that Windows games run on, in the versions that are installed and the ones that can be downloaded. */
internal object WineComponents {
    private const val TAG = "WineComponents"
    private const val LIST_MILLIS = 10 * 60_000L

    private class Kind(val key: String, val title: String, val note: String, vararg val types: ContentType)

    private val KINDS = listOf(
        Kind("wine", "Windows itself (Wine, Proton)", "An environment is made with one of these.", ContentType.CONTENT_TYPE_PROTON, ContentType.CONTENT_TYPE_WINE),
        Kind("dxvk", "DirectX 8 to 11 (DXVK)", "Draws most games.", ContentType.CONTENT_TYPE_DXVK),
        Kind("vkd3d", "DirectX 12 (VKD3D)", "Draws the newest games.", ContentType.CONTENT_TYPE_VKD3D),
        Kind("d7vk", "DirectX 7 (D7VK)", "Draws games from around the year 2000.", ContentType.CONTENT_TYPE_D7VK),
        Kind("fexcore", "PC processor (FEXCore)", "Runs the program code of PC games.", ContentType.CONTENT_TYPE_FEXCORE),
        Kind("box64", "PC processor (Box64)", "Another way to run the program code of PC games.", ContentType.CONTENT_TYPE_WOWBOX64, ContentType.CONTENT_TYPE_BOX64),
        Kind("freedreno", "OpenGL driver (Freedreno)", "For Adreno graphics.", ContentType.CONTENT_TYPE_FREEDRENO),
    )

    private fun local(ctx: Context) = ContentsManager(ctx).apply { syncContents() }

    // ---- what can be downloaded ----

    private class Lists(val at: Long, val contents: String?, val freedreno: String?)
    @Volatile private var lists: Lists? = null

    /** The installed ones and, with a connection, those that can be downloaded. Only asked when the person opens a page for them. */
    private fun withDownloads(ctx: Context, freedreno: Boolean): ContentsManager {
        val old = lists?.takeIf { System.currentTimeMillis() - it.at < LIST_MILLIS }
        val url = PreferenceManager.getDefaultSharedPreferences(ctx).getString("downloadable_contents_url", null) ?: ContentsManager.REMOTE_PROFILES
        val now = Lists(
            old?.at ?: System.currentTimeMillis(),
            old?.contents ?: if (freedreno) null else Downloader.downloadString(url),
            old?.freedreno ?: if (freedreno) Downloader.downloadString(ContentsManager.FREEDRENO_RELEASES) else null,
        )
        lists = now
        return ContentsManager(ctx).apply {
            now.contents?.let(::setRemoteProfiles)
            now.freedreno?.let(::setFreedrenoReleases)
            syncContents()
        }
    }

    // ---- lists for the rows of a game ----

    /** The versions of [type] on the phone, newest first: those in the app and the added ones. */
    fun versions(ctx: Context, type: ContentType): List<String> {
        val all = bundled(ctx, type) + local(ctx).getInstalledProfiles(type).map { it.verName }
        return orderSettingsVersions(type, all.distinct(), all.toSet())
    }

    private fun bundled(ctx: Context, type: ContentType): List<String> = when (type) {
        ContentType.CONTENT_TYPE_DXVK -> ctx.resources.getStringArray(R.array.dxvk_version_entries).toList()
        ContentType.CONTENT_TYPE_VKD3D -> ctx.resources.getStringArray(R.array.vkd3d_version_entries).toList()
        ContentType.CONTENT_TYPE_FEXCORE -> listOf(DefaultVersion.FEXCORE)
        ContentType.CONTENT_TYPE_BOX64 -> listOf(DefaultVersion.BOX64)
        ContentType.CONTENT_TYPE_WOWBOX64 -> listOf(DefaultVersion.WOWBOX64)
        else -> emptyList()
    }

    /** What a new environment can be made with. */
    fun runtimes(ctx: Context): List<Option> {
        val main = WineInfo.MAIN_WINE_VERSION.identifier()
        val out = LinkedHashMap<String, String>()
        if (WineRuntimeGuard.isBundledMainInstalled(ctx)) out[main] = runtimeName(main)
        for (id in ProtonPackageManager.getInstalledIdentifiers(ctx)) out[id] = runtimeName(id)
        val contents = local(ctx)
        for (type in KINDS.first().types) for (p in contents.getInstalledProfiles(type)) out[ContentsManager.getEntryName(p)] = "$type ${p.verName}"
        return out.map { Option(it.key, it.value) }
    }

    fun runtimeName(id: String): String = ProtonPackageManager.getPackage(id)?.title ?: id

    // ---- pages ----

    fun page(): Setting.Page = Setting.Page(
        "win_components", "Compatibility parts", "Add or delete versions of the parts that Windows games run on. A game chooses its versions in its own settings.",
    ) { ctx ->
        val contents = local(ctx)
        listOf(
            SettingsSection(Topic.ADVANCED, "Parts", KINDS.map { kind ->
                val count = kind.types.sumOf { type -> contents.getInstalledProfiles(type).size + bundled(ctx, type).count { it != "None" } } +
                    if (kind.key == "wine") ProtonPackageManager.getInstalledIdentifiers(ctx).size else 0
                Setting.Page("win_components_${kind.key}", kind.title, kind.note, if (count == 0) "" else "$count installed") { c -> kindPage(c, kind) }
            }),
            SettingsSection(Topic.ADVANCED, "From a file", listOf(
                Setting.Task(
                    "win_components_file", "Install a part from a file", "A package that ends in .wcp, or an OpenGL driver in a .zip.",
                    pick = FilePick("Pick a package", false, listOf(".wcp", ".xz", ".zst", ".tzst", ".txz", ".zip")),
                    run = { c, input, progress ->
                        progress.step("Installing", -1)
                        result(input.path?.let(::File)?.let { if (it.name.endsWith(".zip", true)) installZip(c, it) else installFile(c, it, checkFiles = true) } ?: "Nothing was picked.".takeIf { input.path == null })
                    },
                ),
            )),
        )
    }

    private fun result(problem: String?) = if (problem == null) TaskResult.done("Installed.") else TaskResult.failed(problem)

    private fun kindPage(ctx: Context, kind: Kind): List<SettingsSection> {
        val freedreno = ContentType.CONTENT_TYPE_FREEDRENO in kind.types
        val contents = withDownloads(ctx, freedreno)
        val here = ArrayList<Setting>()
        val there = ArrayList<Setting>()
        if (kind.key == "wine") {
            for (p in ProtonPackageManager.getPackages()) {
                val main = p.identifier == WineInfo.MAIN_WINE_VERSION.identifier()
                if (ProtonPackageManager.isInstalled(ctx, p.identifier)) {
                    if (main) here += Setting.Info("win_have_${p.identifier}", p.title, "Comes with the app")
                    else here += remove("win_have_${p.identifier}", p.title) { c -> removeRuntime(c, p.identifier) }
                } else there += Setting.Task("win_get_${p.identifier}", p.title, value = size(p.partSizes.sum()), run = { c, _, progress ->
                    result(installRuntime(c, p.identifier, progress))
                })
            }
        }
        for (type in kind.types) {
            val name = if (kind.types.size > 1) "$type " else ""
            for (v in bundled(ctx, type)) if (v != "None") here += Setting.Info("win_have_${type}_$v", name + v, "Comes with the app")
            val profiles = contents.getProfiles(type).orEmpty()
            val order = orderSettingsVersions(type, profiles.map { it.verName }.distinct(), emptySet())
            for (p in profiles.sortedWith(compareBy({ order.indexOf(it.verName) }, { -it.verCode }))) {
                val entry = ContentsManager.getEntryName(p)
                val title = name + if (freedreno) contents.getFreedrenoDisplayName(p) else p.verName
                if (p.remoteUrl == null) here += remove("win_have_$entry", title) { c -> removeProfile(c, entry) }
                else there += Setting.Task("win_get_$entry", title, run = { c, _, progress -> result(installProfile(c, p, progress)) })
            }
        }
        if (there.isEmpty()) there += Setting.Info(
            "win_get_none", "Nothing to download",
            if ((if (freedreno) lists?.freedreno else lists?.contents) == null) "The list could not be loaded. Check the connection and open this page again." else "Everything on the list is installed.",
        )
        return listOf(
            SettingsSection(Topic.ADVANCED, "Installed", here.ifEmpty { listOf(Setting.Info("win_have_none", "Nothing yet", "")) }),
            SettingsSection(Topic.ADVANCED, "Can be downloaded", there),
        )
    }

    private fun size(bytes: Long) = if (bytes <= 0) "" else "${(bytes + 500_000) / 1_000_000} MB"

    private fun remove(key: String, title: String, run: (Context) -> String?) = Setting.Task(
        key, title, "Tap to delete", danger = true, confirm = "Delete $title from the phone? It can be downloaded again.",
        run = { c, _, _ -> run(c)?.let(TaskResult::failed) ?: TaskResult.done("Deleted.") },
    )

    // ---- installing ----

    /** Downloads the Wine or Proton called [id] and unpacks it. @return why it did not work, or null */
    fun installRuntime(ctx: Context, id: String, progress: Progress): String? {
        val known = ProtonPackageManager.getPackage(id)
        if (known == null) {
            val profile = withDownloads(ctx, freedreno = false).getProfileByEntryName(id)
            return if (profile?.remoteUrl == null) "It is not in the list of downloads any more, or there is no connection." else installProfile(ctx, profile, progress)
        }
        val archive = File(ctx.cacheDir, "wine-runtime-${System.nanoTime()}")
        return download(progress) { step ->
            if (!ContainerSessionGate.transfer()) return@download WineLibrary.BUSY
            try {
                if (!ProtonPackageManager.downloadPackage(known, archive) { step(it) }) return@download FAILED
                progress.step("Unpacking", -1)
                if (ProtonPackageManager.installPackage(ctx, id, archive)) null else UNPACK
            } finally {
                ContainerSessionGate.transferred()
                archive.delete()
            }
        }
    }

    private const val FAILED = "The download did not work. Check the connection and try again."
    private const val UNPACK = "The package could not be unpacked. Check that the phone has free space and try again."

    /** The engine's downloaders only stop for an error: a cancelled one ends with it too. */
    private fun download(progress: Progress, work: ((Int) -> Unit) -> String?): String? {
        progress.step("Downloading", 0)
        val problem = work { percent ->
            if (progress.cancelled()) throw CancellationException()
            progress.step("Downloading", percent)
        }
        return if (progress.cancelled() && problem != null) "Cancelled." else problem
    }

    private fun installProfile(ctx: Context, profile: ContentProfile, progress: Progress): String? {
        val archive = File(ctx.cacheDir, "wine-part-${System.nanoTime()}")
        return download(progress) { step ->
            try {
                if (!Downloader.downloadFile(profile.remoteUrl, archive) { step(it) }) return@download if (ContainerSessionGate.anyBusy()) WineLibrary.BUSY else FAILED
                progress.step("Unpacking", -1)
                if (profile.type == ContentType.CONTENT_TYPE_FREEDRENO) try {
                    DriverPackageInstaller.install(ctx, Uri.fromFile(archive))
                    null
                } catch (e: Exception) {
                    Log.w(TAG, "driver", e)
                    UNPACK
                } else installFile(ctx, archive, checkFiles = false)
            } finally {
                archive.delete()
            }
        }
    }

    private fun installZip(ctx: Context, file: File): String? = try {
        if (OpenGLDriverManager.isFreedreno(ctx, Uri.fromFile(file))) {
            DriverPackageInstaller.install(ctx, Uri.fromFile(file))
            null
        } else "This file is not an OpenGL driver. Other graphics drivers are added on the page for graphics drivers."
    } catch (e: Exception) {
        Log.w(TAG, "zip", e)
        "This driver could not be installed. The file may be damaged, or the driver is installed already."
    }

    /** @param checkFiles for a file of unknown origin: it may only bring the files that its kind of part consists of */
    private fun installFile(ctx: Context, file: File, checkFiles: Boolean): String? {
        val contents = local(ctx)
        var problem: String? = null
        fun failed(reason: ContentsManager.InstallFailedReason) {
            problem = when (reason) {
                ContentsManager.InstallFailedReason.ERROR_EXIST -> null   // there already
                ContentsManager.InstallFailedReason.ERROR_NOSPACE -> "There is not enough free space."
                ContentsManager.InstallFailedReason.ERROR_UNKNOWN -> UNPACK
                else -> "This file is not a package of a compatibility part, or it is damaged."
            }
        }
        val finished = object : ContentsManager.OnInstallFinishedCallback {
            override fun onFailed(reason: ContentsManager.InstallFailedReason, e: Exception?) = failed(reason)
            override fun onSucceed(profile: ContentProfile) = Unit
        }
        contents.extraContentFile(Uri.fromFile(file), object : ContentsManager.OnInstallFinishedCallback {
            override fun onFailed(reason: ContentsManager.InstallFailedReason, e: Exception?) = failed(reason)
            override fun onSucceed(profile: ContentProfile) {
                if (checkFiles && profile.type !in KINDS.first().types && contents.getUnTrustedContentFiles(profile).isNotEmpty())
                    problem = "This package would replace files that do not belong to it, so it was not installed."
                else contents.finishInstallContent(profile, finished)
            }
        })
        ContentsManager.cleanTmpDir(ctx)
        return problem
    }

    // ---- deleting ----

    private fun <T> alone(work: () -> T): T? {
        if (!ContainerSessionGate.maintain()) return null
        try { return work() } finally { ContainerSessionGate.maintained() }
    }

    private fun removeRuntime(ctx: Context, id: String): String? {
        WineRuntimeGuard.getContainerUsing(ctx, id)?.let { return "The environment \"$it\" runs on it. Delete that environment first." }
        return alone {
            ProtonPackageManager.deletePackage(ctx, id)
            if (ProtonPackageManager.isInstalled(ctx, id)) "It could not be deleted. Try again." else ""
        }.let { if (it == null) WineLibrary.BUSY else it.ifEmpty { null } }
    }

    private fun removeProfile(ctx: Context, entry: String): String? {
        val contents = local(ctx)
        val profile = contents.getProfileByEntryName(entry) ?: return null
        WineRuntimeGuard.getContainerUsing(ctx, entry)?.takeIf { !WineRuntimeGuard.canRemove(ctx, profile) }
            ?.let { return "The environment \"$it\" runs on it. Delete that environment first." }
        val users = users(ctx, profile)
        if (users.isNotEmpty()) return "It is in use by ${users.take(5).joinToString()}${if (users.size > 5) " and others" else ""}. Choose another version there first."
        return alone {
            contents.removeContent(profile)
            if (ContentsManager.getInstallDir(ctx, profile).exists()) "It could not be deleted. Try again." else ""
        }.let { if (it == null) WineLibrary.BUSY else it.ifEmpty { null } }
    }

    /** The games and environments that would not start without [profile]. */
    private fun users(ctx: Context, profile: ContentProfile): List<String> {
        val entry = ContentsManager.getEntryName(profile)
        fun uses(value: (String) -> String): Boolean {
            val dx = value("dxwrapperConfig")
            return when (profile.type) {
                ContentType.CONTENT_TYPE_DXVK -> readConfig(dx, "version", ',')
                ContentType.CONTENT_TYPE_VKD3D -> readConfig(dx, "vkd3dVersion", ',')
                ContentType.CONTENT_TYPE_D7VK -> readConfig(dx, "ddrawrapper", ',')
                ContentType.CONTENT_TYPE_FEXCORE -> value("fexcoreVersion")
                ContentType.CONTENT_TYPE_BOX64, ContentType.CONTENT_TYPE_WOWBOX64 -> value("box64Version")
                ContentType.CONTENT_TYPE_FREEDRENO -> value("freedrenoVersion")
                else -> ""
            }.let { it.isNotEmpty() && (it.equals(profile.verName, true) || it.equals(entry, true) || it.equals("${profile.verName}-${profile.verCode}", true)) }
        }
        return WineLibrary.containers(ctx).flatMap { c ->
            val own = mapOf("dxwrapperConfig" to c.dxWrapperConfig, "fexcoreVersion" to c.fexCoreVersion, "box64Version" to c.box64Version, "freedrenoVersion" to c.getExtra("freedrenoVersion"))
            listOfNotNull(c.name.takeIf { uses { own[it].orEmpty() } }) + WineLibrary.shortcuts(ctx, c).filter { s -> uses { s.getExtra(it) } }.map(WineLibrary::title)
        }
    }

    // ---- GPU drivers from the engine's own list ----

    fun driversPage(): Setting.Page = Setting.Page(
        "win_get_drivers", "Download a graphics driver", "For Windows games, on phones with Adreno graphics. A newer driver can fix a game or make it faster.",
    ) { ctx ->
        val have = WineDrivers.list(ctx).flatMap { listOf(it.id, it.name) }.mapTo(HashSet(), WineFiles::lower)
        val rows = RemoteDriverCatalog.load(ctx).filter { WineFiles.lower(it.name) !in have }.groupBy { it.repository }
        if (rows.isEmpty()) listOf(SettingsSection(Topic.PERFORMANCE, "Drivers", listOf(
            Setting.Info("win_get_drivers_none", "Nothing to download", "The list could not be loaded. Check the connection and open this page again."),
        ))) else rows.map { (source, drivers) ->
            SettingsSection(Topic.PERFORMANCE, source, drivers.map { d ->
                Setting.Task("win_get_driver_${d.url}", d.name, run = { c, _, progress ->
                    progress.step("Downloading", -1)
                    if (RemoteDriverCatalog.install(c, d.url).isNullOrEmpty()) TaskResult.failed("The driver could not be installed. It may be made for something else, or the connection was lost.")
                    else TaskResult.done("Installed. Choose it in a game's settings or as the driver for all games.")
                })
            })
        }
    }
}
