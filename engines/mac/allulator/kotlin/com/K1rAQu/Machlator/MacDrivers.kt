package com.K1rAQu.Machlator

import android.content.Context
import android.net.Uri
import android.os.Build
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import java.io.File
import java.io.IOException

/** The GPU drivers of Mac games ([DriverStore]). The default for games without a choice of their own is kept in [MacPrefs]. */
internal object MacDrivers : GpuDrivers {
    override fun list(ctx: Context): List<GpuDriver> = DriverStore.list(ctx).map { GpuDriver(it.id, it.name, it.driverVersion) }

    override fun default(ctx: Context): String = MacPrefs.defaultDriver(ctx)
    override fun setDefault(ctx: Context, id: String) = MacPrefs.setDefaultDriver(ctx, id)

    @Synchronized  // [MacInbox] may be at work
    override fun install(ctx: Context, zip: File): String? = try {
        val d = DriverStore.install(ctx, Uri.fromFile(zip), zip.name)
        val twin = DriverStore.list(ctx).firstOrNull { it.id != d.id && it.name == d.name && it.driverVersion == d.driverVersion }
        when {
            d.minApi > Build.VERSION.SDK_INT -> {
                DriverStore.delete(ctx, d.id)
                "This driver is for a newer version of Android."
            }
            // The same package twice would be two rows nobody can tell apart.
            twin != null -> { DriverStore.delete(ctx, d.id); null }
            else -> null
        }
    } catch (e: IOException) {
        "Mac games can't use this driver: ${e.message ?: "the file could not be read"}."
    }

    override fun delete(ctx: Context, id: String): String? =
        if (DriverStore.delete(ctx, id)) null else "The driver could not be deleted."
}
