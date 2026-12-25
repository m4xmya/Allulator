package com.winlator.cmod

import android.content.Context
import android.net.Uri
import com.allulator.core.DriverOffer
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.contents.AdrenotoolsManager
import com.winlator.cmod.contents.DriverPackageInstaller
import com.winlator.cmod.contents.RemoteDriverCatalog
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.ui.settings.readConfig
import com.winlator.cmod.ui.settings.writeConfig
import java.io.File

/**
 * The Vulkan drivers. Every game's file holds a driver of its own, copied from its environment when it was added. A game counts as
 * having chosen one only with [OWN]: the others follow when the default changes.
 */
internal object WineDrivers : GpuDrivers {
    const val OWN = "allulatorOwnDriver"
    private const val PHONE = "System"   // the engine's word for the phone's own driver

    fun toId(version: String) = if (version.isEmpty() || version.equals(PHONE, ignoreCase = true)) GpuDrivers.SYSTEM else version
    private fun toVersion(id: String) = if (id == GpuDrivers.SYSTEM) PHONE else id

    override fun list(ctx: Context): List<GpuDriver> {
        val manager = AdrenotoolsManager(ctx)
        return manager.enumerateRendererDrivers().map { id ->
            val bundled = manager.isFromResources(id)
            GpuDriver(id, manager.getDriverName(id).ifBlank { id }, manager.getDriverVersion(id), bundled)
        }.filter { !it.bundled || supported(ctx, it.id) }
    }

    private fun supported(ctx: Context, id: String) = try { GPUInformation.isDriverSupported(id, ctx) } catch (_: Throwable) { false }

    /** What the engine takes when a game's settings name none. */
    private fun fallback(ctx: Context) = if (supported(ctx, DefaultVersion.WRAPPER_ADRENO)) DefaultVersion.WRAPPER_ADRENO else PHONE

    fun versionOf(ctx: Context, config: String?): String = readConfig(config, "version", ';').ifBlank { fallback(ctx) }

    override fun default(ctx: Context): String = toId(versionOf(ctx, WineLibrary.defaultContainer(ctx)?.graphicsDriverConfig))

    override fun setDefault(ctx: Context, id: String) {
        check(!ContainerSessionGate.anyBusy()) { WineLibrary.BUSY }
        val version = toVersion(id)
        for (container in WineLibrary.containers(ctx)) {
            val games = WineLibrary.shortcuts(ctx, container)   // reading them gives each its own copy of the old values first
            container.graphicsDriverConfig = writeConfig(container.graphicsDriverConfig, "version", version, ';')
            container.saveData()
            for (game in games) if (!hasOwn(game)) {
                write(game, version)
                game.saveData()
            }
        }
    }

    fun hasOwn(game: Shortcut) = game.getExtra(OWN) == "1"

    /** @param id null: like every game without a choice of its own */
    fun choose(ctx: Context, game: Shortcut, id: String?) {
        game.putExtra(OWN, if (id == null) null else "1")
        write(game, if (id == null) versionOf(ctx, game.container.graphicsDriverConfig) else toVersion(id))
    }

    private fun write(game: Shortcut, version: String) =
        game.putExtra("graphicsDriverConfig", writeConfig(game.getExtra("graphicsDriverConfig", game.container.graphicsDriverConfig), "version", version, ';'))

    override fun install(ctx: Context, zip: File): String? = try {
        DriverPackageInstaller.install(ctx, Uri.fromFile(zip))
        null
    } catch (_: Exception) {
        "Windows games can't use this driver: it is not an AdrenoTools package, or it is installed already."
    }

    override val online: Boolean get() = true

    override fun offers(ctx: Context): List<DriverOffer> =
        RemoteDriverCatalog.load(ctx).map { d -> DriverOffer(d.repository, d.name) { _, to, _ -> RemoteDriverCatalog.download(d.url, to) } }

    override fun delete(ctx: Context, id: String): String? {
        if (ContainerSessionGate.anyBusy()) return WineLibrary.BUSY
        val manager = AdrenotoolsManager(ctx)
        if (manager.isFromResources(id)) return "This driver comes with the app and can't be deleted."
        val users = WineLibrary.containers(ctx).flatMap { WineLibrary.shortcuts(ctx, it) }
            .filter { hasOwn(it) && versionOf(ctx, it.getExtra("graphicsDriverConfig")).equals(id, ignoreCase = true) }.map { it.file.path }
        manager.removeDriver(id)   // also gives its users the default driver
        if (id in manager.enumarateInstalledDrivers()) return "The driver could not be deleted. Try again."
        // they have no choice of their own any more
        for (container in WineLibrary.containers(ctx)) for (game in WineLibrary.shortcuts(ctx, container)) if (game.file.path in users) {
            choose(ctx, game, null)
            game.saveData()
        }
        return null
    }
}
