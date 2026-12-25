package com.allulator.app

import android.app.Application
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Configuration
import com.K1rAQu.Machlator.L10n
import com.K1rAQu.Machlator.MacBridge
import com.allulator.shell.About
import com.allulator.shell.LegalText
import com.allulator.shell.Model
import com.allulator.shell.Workers
import com.allulator.core.PadFeel
import com.allulator.ui.PlatformLook
import com.allulator.ui.UiSounds
import com.allulator.retro.ConsoleBridge
import com.allulator.shell.android.AndroidGames
import com.winlator.cmod.WineBridge
import com.winlator.cmod.WinlatorApplication
import dev.nxnative.android.NxApp
import dev.nxnative.android.NxBridge
import java.util.concurrent.Executors

/**
 * The one Application of the app. Each engine had its own (WinlatorApplication, NxApp; Machlator none). Their start-up
 * runs here, and only in the processes that run that engine's code ([Processes]).
 */
class AllulatorApp : Application() {
    private var engines: Set<Engine> = emptySet()

    /** The sounds of the app's screens. */
    val sounds by lazy { UiSounds(this) }

    /** What the app shows and does. Only the main process asks for it. */
    val model: Model by lazy {
        Model(
            this, listOf(WineBridge, NxBridge, MacBridge) + ConsoleBridge.all + AndroidGames, About(BuildConfig.VERSION_NAME, SOURCE, Legal.texts(assets)),
            Workers(mainExecutor) { name -> Executors.newSingleThreadExecutor { Thread(it, "allulator-$name") } }, sounds = sounds,
        )
    }

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        L10n.attach(base)  // before the providers and services of the Mac engine, which take their texts from there
    }

    override fun onCreate() {
        super.onCreate()
        engines = Processes.enginesFor(getProcessName(), packageName)
        if (Engine.WINE in engines) WinlatorApplication.init(this)
        if (Engine.NX in engines) NxApp.init(this)
        val process = Processes.suffix(getProcessName(), packageName)
        if (process in Processes.windows) PadFeel.follow(this, Processes.windows[process]?.color)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Engine.WINE in engines) WinlatorApplication.configurationChanged(newConfig)
    }
}

private const val SOURCE = "https://github.com/m4xmya/Allulator"

/** The licence texts in the APK: the app's own list (app/legal.txt), then what the engines pack under assets/licenses. */
internal object Legal {
    /** Already in the app's list under a better name. */
    private val listed = setOf("LICENSE.txt", "THIRD_PARTY_NOTICES.md", "GPL-3.0.txt", "ZeroFG.txt")

    fun texts(assets: AssetManager): List<LegalText> =
        rows(assets.open("legal/index.txt").use { it.readBytes().toString(Charsets.UTF_8) }) +
            assets.list("licenses").orEmpty().filter { it !in listed }.sorted().map { LegalText(title(it), "", "licenses/$it") }

    fun rows(index: String): List<LegalText> = index.lines().filter(String::isNotBlank).map { line -> line.split("|").let { LegalText(it[0], it[1], it[2]) } }

    /** "Steam-commons-lang3-3.20.0-NOTICE.txt" is "Steam commons lang3 3.20.0 NOTICE" */
    fun title(file: String): String = file.removeSuffix(".txt").removeSuffix(".md").replace('-', ' ')
}

/** The engines whose start-up a process needs. */
enum class Engine { WINE, NX }

object Processes {
    /**
     * Process name suffix (after "<package>:") to the engines that run in it. "" is the main process: Allulator's own
     * screens and the few of the engines' that are left (Winlator's button editor). Every android:process an
     * engine's manifest declares must be here (ProcessesTest).
     */
    val table: Map<String, Set<Engine>> = mapOf(
        "" to setOf(Engine.WINE, Engine.NX),
        "win_game" to setOf(Engine.WINE),        // wine XServerDisplayActivity, NotificationService. Never "wine" or "exe" in this name: Winlator ends what has them
        "labs_gpu_test" to setOf(Engine.WINE),   // wine GpuTestWorkerService
        "nx_game" to setOf(Engine.NX),           // nx GameActivity
        "nx_secondary" to setOf(Engine.NX),      // nx SecondScreenActivity: the black window on the screen that the game does not use
        "mac_game" to emptySet(),                // Machlator GameActivity, GameKeepAliveService: Machlator has no Application
        "retro_game" to emptySet(),              // RetroActivity, VitaActivity: the consoles' cores have nothing to start before them
        "vita_tool" to emptySet(),               // VitaTool: the PS Vita's core installs a game, without a window
        "pack" to setOf(Engine.NX),              // nx PackService, LayerService
        "pack_decoder" to setOf(Engine.NX),      // nx PackDecoderService: a game's own code that unpacks its files, apart from the rest
        "selftest" to setOf(Engine.NX),
        "readiness" to setOf(Engine.NX),
    )

    /**
     * The processes that show a window, with the platform of the games in it: a PlayStation controller's light is in its colour. Null
     * without one, and where the window says it itself (the consoles' windows have a colour for each console).
     */
    val windows: Map<String, PlatformLook?> = mapOf("" to null, "win_game" to PlatformLook.WINDOWS, "nx_game" to PlatformLook.SWITCH2, "mac_game" to PlatformLook.MAC,
        "retro_game" to null)

    fun suffix(processName: String, packageName: String): String = if (processName == packageName) "" else processName.removePrefix("$packageName:")

    /** An unknown process gets every engine's start-up, as each engine's own app gave every process its Application. */
    fun enginesFor(processName: String, packageName: String): Set<Engine> {
        return table[suffix(processName, packageName)] ?: Engine.entries.toSet()
    }
}
