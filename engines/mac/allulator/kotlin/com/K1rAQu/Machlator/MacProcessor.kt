package com.K1rAQu.Machlator

import java.io.File

/** Whether this phone's processor can run a Mac library that was built for newer ones only (-PmacArch=high). Asked before the library is loaded: it would end the app. */
internal object MacProcessor {
    /** Linux's names for what armv8.5-a+dotprod+fp16+i8mm+bf16+lse+rcpc+crypto lets the compiler use. */
    private val NEEDED = setOf("atomics", "lrcpc", "ilrcpc", "fphp", "asimdhp", "asimddp", "i8mm", "bf16", "jscvt", "fcma", "flagm", "flagm2", "frint", "sb", "dcpodp", "aes", "pmull", "sha1", "sha2")

    fun unavailable(high: Boolean = BuildConfig.HIGH_ARCH, cpuinfo: () -> String = { File("/proc/cpuinfo").readText() }): String? {
        if (!high) return null
        return if (isNew(runCatching(cpuinfo).getOrDefault(""))) null else "This build of Allulator runs Mac games on newer processors only. The usual build runs them on this phone."
    }

    /** Every core must have it: a game's thread can be moved to any of them. */
    fun isNew(cpuinfo: String): Boolean {
        val cores = cpuinfo.lines().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(' ').toSet() }
        return cores.isNotEmpty() && cores.all { it.containsAll(NEEDED) }
    }
}
