package com.K1rAQu.Machlator

import android.content.Context
import java.io.File

// Allulator (P14): Machlator's folders. The app holds three engines, so Machlator keeps to a "mac" folder inside each of the
// app's own folders, where its standalone app used those folders themselves. Every filesDir / cacheDir / getExternalFilesDir
// of Machlator goes through these (engines/PATCHES.md).

internal const val MAC_SUB = "mac"

/** filesDir/mac */
internal val Context.macFilesDir: File get() = File(filesDir, MAC_SUB).apply { mkdirs() }

/** cacheDir/mac */
internal val Context.macCacheDir: File get() = File(cacheDir, MAC_SUB).apply { mkdirs() }

/** getExternalFilesDir(null)/mac, or its [type] subfolder, made if missing as Android makes it; null when shared storage is not there */
internal fun Context.macExternalFilesDir(type: String?): File? {
    val root = getExternalFilesDir(null) ?: return null
    val d = if (type != null) File(File(root, MAC_SUB), type) else File(root, MAC_SUB)
    d.mkdirs()
    return if (d.isDirectory) d else null
}
