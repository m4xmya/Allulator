package com.allulator.retro

import android.content.Context
import android.os.Build
import com.allulator.core.GpuDriver
import com.allulator.core.GpuDrivers
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** The GPU drivers of the console games: AdrenoTools packages, unpacked. One store for all consoles. */
internal object Drivers : GpuDrivers {
    private const val ABOUT = "meta.json"
    private const val MOST = 256L shl 20

    override fun list(ctx: Context): List<GpuDriver> = Dirs.drivers(ctx).listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        .mapNotNull { d -> about(d)?.let { GpuDriver(d.name, it.optString("name", d.name), it.optString("driverVersion")) } }

    private fun about(dir: File): JSONObject? = runCatching { JSONObject(File(dir, ABOUT).readText()) }.getOrNull()

    override fun default(ctx: Context): String = Store.of(ctx, "drivers")["default"]?.takeIf { File(Dirs.drivers(ctx), it).isDirectory } ?: GpuDrivers.SYSTEM
    override fun setDefault(ctx: Context, id: String) { Store.of(ctx, "drivers")["default"] = id }

    /** Folder and library of the driver a game uses, or null for the phone's own. */
    fun of(ctx: Context, choice: String): Pair<File, String>? {
        val id = if (choice == "*") default(ctx) else choice
        val dir = File(Dirs.drivers(ctx), id).takeIf { id != GpuDrivers.SYSTEM && it.isDirectory } ?: return null
        val library = about(dir)?.optString("libraryName")?.takeIf { File(dir, it).isFile } ?: return null
        return dir to library
    }

    @Synchronized override fun install(ctx: Context, zip: File): String? = runCatching {
        ZipFile(zip).use { z ->
            val files = z.entries().toList().filter { !it.isDirectory }
            val about = files.firstOrNull { it.name.substringAfterLast('/') == ABOUT } ?: return "Console games can't use this driver: it has no description (meta.json)."
            val base = about.name.removeSuffix(ABOUT)
            val m = JSONObject(z.getInputStream(about).use { it.readBytes().toString(Charsets.UTF_8) })
            val library = m.optString("libraryName")
            if (files.none { it.name == base + library }) return "Console games can't use this driver: its library is missing."
            if (m.optInt("minApi") > Build.VERSION.SDK_INT) return "This driver is for a newer version of Android."
            if (files.sumOf { it.size } > MOST) return "This file is far too large to be a driver."
            val id = "${m.optString("name", "driver")} ${m.optString("driverVersion")}".trim().replace(Regex("[^A-Za-z0-9._-]+"), "_").take(80)
            val dir = File(Dirs.drivers(ctx), id)
            val part = File(Dirs.drivers(ctx), ".$id.part")
            part.deleteRecursively()
            part.mkdirs()
            for (f in files) {
                val name = f.name.removePrefix(base)
                if (!f.name.startsWith(base) || '/' in name || name.startsWith("..")) continue   // a driver is one folder
                z.getInputStream(f).use { from -> File(part, name).outputStream().use(from::copyTo) }
            }
            dir.deleteRecursively()
            if (part.renameTo(dir)) null else "The driver could not be saved. Is there free space?"
        }
    }.getOrElse { note("driver ${zip.name}: $it"); "Console games can't use this driver: the file could not be read." }

    override fun delete(ctx: Context, id: String): String? =
        if (File(Dirs.drivers(ctx), id).let { it.parentFile == Dirs.drivers(ctx) && it.deleteRecursively() }) null else "The driver could not be deleted."
}
