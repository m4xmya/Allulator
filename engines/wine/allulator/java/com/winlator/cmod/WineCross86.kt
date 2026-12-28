package com.winlator.cmod

import com.winlator.cmod.fexcore.FEXCorePreset

/**
 * Cross86, another translator for the PC's processor code. It is built to stand in FEXCore's place, so for the engine it is a version of
 * FEXCore, and here it gets a name of its own. As fast as FEXCore once a game is warm, and slower in the first minutes.
 */
internal object WineCross86 {
    /** The one that comes with the app: assets/fexcore/fexcore-<this>.tzst */
    const val VERSION = "Cross86-0.1.0"

    @JvmStatic fun isIt(version: String?): Boolean = version != null && version.startsWith("Cross86", ignoreCase = true)

    /** Its own word for what "Speed or stability" says. It reads none of FEXCore's settings. */
    @JvmStatic fun preset(fexcore: String?): String = when (fexcore) {
        FEXCorePreset.PERFORMANCE -> "performance"
        FEXCorePreset.COMPATIBILITY -> "compat"
        FEXCorePreset.STABILITY -> "strict"
        else -> "default"
    }
}
