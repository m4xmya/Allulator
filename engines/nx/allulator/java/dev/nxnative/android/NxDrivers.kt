package dev.nxnative.android

import android.content.Context
import com.allulator.core.GpuDrivers
import java.io.File
import java.io.IOException
import com.allulator.core.GpuDriver as SharedDriver

/**
 * The GPU drivers of this engine. An id is the driver's folder name.
 *
 * The default is nx's older pick for every game ("gpu_driver" without a title): a game's own choice wins over it, and it wins over what is recommended for a
 * game. Without it each game takes its recommended driver, which is what SYSTEM means here: most games then use the phone's own.
 */
internal object NxDrivers : GpuDrivers {
    const val PHONE = "The phone's own driver"
    private const val KEY = "gpu_driver"

    override fun list(ctx: Context): List<SharedDriver> {
        val ours = BundledTurnip.entries.map { DriverZip.safe(it.name) }
        return GpuDriver.installed(ctx).map { SharedDriver(it.dir.name, it.name, it.version, BuildConfig.NX_TURNIP_BUNDLED && it.dir.name in ours) }
    }

    override fun default(ctx: Context): String = Prefs.of(ctx).getString(KEY, null)?.takeIf { find(ctx, it) != null } ?: GpuDrivers.SYSTEM

    override fun setDefault(ctx: Context, id: String) {
        val e = Prefs.of(ctx).edit()
        if (find(ctx, id) != null) e.putString(KEY, id) else e.remove(KEY)
        e.commit()
    }

    override fun install(ctx: Context, zip: File): String? {
        if (!NxLibrary.mayRead(ctx, zip)) return NxLibrary.NO_ACCESS
        if (NxLibrary.gameOpen(ctx)) return "A Switch 2 game is running. Stop it first."
        return try {
            GpuDriver.install(ctx, zip)
            null
        } catch (e: IOException) {
            NxRows.failed("This driver cannot be used for Switch 2 games", e).message
        } catch (e: RuntimeException) {
            NxRows.failed("This driver cannot be used for Switch 2 games", e).message
        }
    }

    override fun delete(ctx: Context, id: String): String? {
        val d = find(ctx, id) ?: return "This driver is not installed any more."
        if (list(ctx).first { it.id == id }.bundled) return "This driver comes with Allulator and stays."
        if (NxLibrary.gameOpen(ctx)) return "A Switch 2 game is running. Stop it first."
        DriverZip.deleteTree(d)
        if (d.exists()) return "Some files of the driver could not be deleted."
        // its games go back to the default, also when a driver of the same name is installed later
        val p = Prefs.of(ctx)
        val e = p.edit()
        for ((k, v) in p.all) if (v == id && (k == KEY || k.startsWith("$KEY@"))) e.remove(k)
        e.commit()
        return null
    }

    /** Only ever a folder of the list, whatever the id says */
    private fun find(ctx: Context, id: String): File? = GpuDriver.installed(ctx).firstOrNull { it.dir.name == id }?.dir
}
