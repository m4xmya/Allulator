package com.allulator.retro

import android.content.Context
import org.vita3k.emulator.data.EmulatorConfig

/** The settings of a PS Vita game as its core takes them: assets/retro/options_vita.json names its fields. */
internal object VitaConfig {
    /** Our own settings that the core has to be told of. */
    val OURS = setOf(Values.VOLUME, Values.DRIVER)

    fun of(ctx: Context, v: Values): EmulatorConfig {
        val c = EmulatorConfig()
        for (o in v.options) runCatching { put(c, o.key.removePrefix(Console.VITA.option), v[o.key]) }.onFailure { note("${o.key}: $it") }
        c.audioVolume = v.int(Values.VOLUME)
        c.customDriverName = Drivers.of(ctx, v[Values.DRIVER])?.first?.name.orEmpty()
        c.lleModules = modules(v).toTypedArray()
        for ((side, set) in listOf<Pair<String, (String) -> Unit>>("front" to { c.frontCameraImage = it }, "back" to { c.backCameraImage = it })) Dirs.vitaCamera(ctx, side).takeIf { it.isFile }?.let { set(it.path) }
        c.stretchDisplayArea = true   // the window gives the picture its shape
        c.validationLayer = false
        c.checkForUpdates = false
        return c
    }

    private fun put(c: EmulatorConfig, name: String, value: String) {
        val f = EmulatorConfig::class.java.getField(name)
        when (f.type) {
            Int::class.javaPrimitiveType -> f.setInt(c, value.toInt())
            Long::class.javaPrimitiveType -> f.setLong(c, value.toLong())
            Float::class.javaPrimitiveType -> f.setFloat(c, value.toFloat())
            Boolean::class.javaPrimitiveType -> f.setBoolean(c, value == "true")
            else -> f.set(c, value)
        }
    }

    const val MODULES = "vita3k_lleModules"
    fun modules(v: Values): List<String> = v[MODULES].split(',').filter { it.isNotEmpty() }
}
