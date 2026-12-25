package com.allulator.retro

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.PowerManager
import com.allulator.ui.SideReadings
import java.io.File
import kotlin.math.abs

/** What the phone says about itself, for the panel beside the game. What it keeps to itself stays unknown. */
internal class Readings(private val ctx: Context) {
    private val zones: Map<String, List<File>> by lazy {
        val all = File("/sys/class/thermal").listFiles().orEmpty().filter { it.name.startsWith("thermal_zone") }.mapNotNull { z ->
            runCatching { File(z, "type").readText().trim().lowercase() to File(z, "temp") }.getOrNull()
        }.filter { (type, _) -> NOT_HEAT.none { it in type } }
        mapOf("cpu" to all.filter { it.first.startsWith("cpu") }, "gpu" to all.filter { it.first.startsWith("gpu") }).mapValues { (_, v) -> v.map { it.second } }
    }

    private fun battery(): Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    fun batteryC(): Float? = battery()?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)?.takeIf { it > 0 }?.div(10f)

    private fun hottest(kind: String): Float = zones[kind].orEmpty().mapNotNull { f -> runCatching { f.readText().trim().toFloat() }.getOrNull()?.let { if (abs(it) > 1000) it / 1000 else it } }
        .filter { it in 1f..130f }.maxOrNull() ?: Float.NaN

    /** How busy the GPU is, -1 where the phone keeps it to itself. */
    fun gpuPercent(): Int = runCatching { File("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage").readText().filter(Char::isDigit).toInt() }.getOrNull()?.takeIf { it in 0..100 } ?: -1

    fun fill(r: SideReadings) {
        r.cpuC = hottest("cpu")
        r.gpuC = hottest("gpu")
        r.gpuPercent = gpuPercent()
        battery()?.let { b ->
            r.batteryC = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0).takeIf { it > 0 }?.div(10f) ?: Float.NaN
            r.battery = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / b.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            r.charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            r.volts = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0).takeIf { it > 0 }?.div(1000f) ?: Float.NaN
        }
        val memory = ActivityManager.MemoryInfo().also { (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        r.ramTotal = memory.totalMem
        r.ramFree = memory.availMem
        r.ramLow = memory.lowMemory
        r.gameBytes = Debug.getNativeHeapAllocatedSize() + Runtime.getRuntime().totalMemory()
        ctx.getSystemService(PowerManager::class.java).let { p ->
            r.thermal = p.currentThermalStatus
            // Asked for more than once a second it answers nothing.
            r.headroom = p.getThermalHeadroom(0)
        }
    }

    private companion object { val NOT_HEAT = listOf("step", "bcl", "limit", "trip", "virt", "ibat", "vbat", "soc") }
}
