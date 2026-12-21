package com.allulator.app

import android.app.Application
import android.content.res.Configuration
import com.winlator.cmod.WinlatorApplication
import dev.nxnative.android.NxApp

/**
 * The one Application of the app. Each engine had its own (WinlatorApplication, NxApp; Machlator none). Their start-up
 * runs here, and only in the processes that run that engine's code ([Processes]).
 */
class AllulatorApp : Application() {
    private var engines: Set<Engine> = emptySet()

    override fun onCreate() {
        super.onCreate()
        engines = Processes.enginesFor(getProcessName(), packageName)
        if (Engine.WINE in engines) WinlatorApplication.init(this)
        if (Engine.NX in engines) NxApp.init(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Engine.WINE in engines) WinlatorApplication.configurationChanged(newConfig)
    }
}

/** The engines whose start-up a process needs. */
enum class Engine { WINE, NX }

object Processes {
    /**
     * Process name suffix (after "<package>:") to the engines that run in it. "" is the main process: Allulator's own
     * screens, Winlator's screens and its game (XServerDisplayActivity), and nx's launcher. Every android:process an
     * engine's manifest declares must be here (ProcessesTest).
     */
    val table: Map<String, Set<Engine>> = mapOf(
        "" to setOf(Engine.WINE, Engine.NX),
        "labs_gpu_test" to setOf(Engine.WINE),   // wine GpuTestWorkerService
        "nx_game" to setOf(Engine.NX),           // nx GameActivity
        "mac_game" to emptySet(),                // Machlator GameActivity, GameKeepAliveService: Machlator has no Application
        "pack" to setOf(Engine.NX),              // nx PackService, LayerService
        "selftest" to setOf(Engine.NX),
        "readiness" to setOf(Engine.NX),
        "ps4" to setOf(Engine.NX),               // -Pps4=true only: the PS4 launcher and game, drawn with nx's Ui
        "ps4restart" to setOf(Engine.NX),        // -Pps4=true only: starts the PS4 process again
    )

    /** An unknown process gets every engine's start-up, as each engine's own app gave every process its Application. */
    fun enginesFor(processName: String, packageName: String): Set<Engine> {
        val suffix = if (processName == packageName) "" else processName.removePrefix("$packageName:")
        return table[suffix] ?: Engine.entries.toSet()
    }
}
