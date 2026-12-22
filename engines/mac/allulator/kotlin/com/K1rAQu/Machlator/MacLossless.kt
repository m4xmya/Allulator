package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.LosslessFile
import java.io.File
import java.io.IOException

/** The Mac engine's copy of Lossless.dll. */
internal object MacLossless : LosslessFile {
    override fun added(ctx: Context): Boolean = Components.lsfgDll(ctx).isFile

    override fun install(ctx: Context, dll: File): String? {
        val target = Components.lsfgDll(ctx)
        val dir = target.parentFile ?: return "The file could not be saved."
        val tmp = File(dir, target.name + ".tmp")
        return try {
            val head = ByteArray(2)
            dll.inputStream().use { it.read(head) }
            if (dll.length() < 64 * 1024 || head[0] != 'M'.code.toByte() || head[1] != 'Z'.code.toByte()) return "This is not Lossless.dll."
            dir.mkdirs()
            dll.copyTo(tmp, overwrite = true)
            target.delete()
            File(dir, "shaders.cache").delete()  // made from the file before
            if (tmp.renameTo(target)) null else throw IOException("rename")
        } catch (e: IOException) {
            tmp.delete()
            "The file could not be saved. Is there free space?"
        }
    }

    override fun delete(ctx: Context): String? {
        Components.deleteLsfg(ctx)
        return if (added(ctx)) "The file could not be deleted." else null
    }
}
