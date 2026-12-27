package com.K1rAQu.Machlator

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import com.allulator.core.ActivityAction
import com.allulator.core.Launch
import com.allulator.core.Setting
import com.allulator.core.TaskResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * A start of a game without the old launcher screens: the checks and the intent of MainActivity.launchGame / startGameNow. The app,
 * "Compile now" and a game that starts another program ([RelaunchActivity]) all go through here.
 */
internal object MacLaunch {
    /** How long a game that was just quit may take to save and end (GameActivity.quitGame: up to 12 s and a little more). */
    private const val CLOSING_MS = 17_000L

    /** What a program that a game asked for gets from the game that asked ([Relaunch]). */
    class Asked(val exe: File, val args: Array<String>, val data: File?, val logDir: File?)

    /**
     * [warmup]: only compile the shaders the game is known to need. [anyway]: a game on a PC is wanted without Wi-Fi too. Blocking; the game
     * is selected by the caller ([MacBridge.withGame]).
     */
    fun play(ctx: Context, e: GameEntry, warmup: Boolean = false, asked: Asked? = null, anyway: Boolean = false): Launch {
        if (!gone(ctx)) {
            // The same game again: back to it, as its notification does.
            if (!warmup && asked == null && MacPrefs.started(ctx) == e.id) return Launch.Start { a ->
                a.startActivity(Intent(a, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
            return Launch.Blocked("Another game is still running. Go back to it from its notification and quit it, then try again.")
        }
        MacPrefs.migrate(ctx, e)
        if (!e.isNet && asked == null) MacHome.turn(ctx, e)
        fileAccess(ctx)?.let { return it }
        problem(ctx, e)?.let { return Launch.Blocked(it) }
        if (e.isNet) MacPc.check(ctx, e, anyway)?.let { (reason, mayTry) ->
            return if (!mayTry) Launch.Blocked(reason)
                else Launch.Ask(reason, "Try anyway") { a -> later(a, e.id) { play(a.applicationContext, it, warmup, asked, anyway = true) } }
        }
        // A console's game that was packed on the phone runs with its packer's engine, which may be newer by now.
        if (asked == null && NxNativeGames.isOne(e)) NxNativeGames.ready(ctx, e)?.let { why -> return Launch.Blocked(why.replaceFirstChar { it.uppercase() }) }
        val main = File(e.exePath)
        val saved = MacPrefs.game(ctx, e.id).getString(MacPrefs.LAUNCH_TARGET, null)
        val targets = if (asked != null) emptyList()
            else runCatching { MacBundles.launchTargets(File(e.appDir), main) }.getOrDefault(emptyList())
        val exe = asked?.exe ?: targets.firstOrNull { it.file.absolutePath == saved }?.file
        if (exe == null && targets.size > 1) {
            targets.firstNotNullOfOrNull { unreadable(it.file) }?.let { return Launch.Blocked(it) }
            val ready = Ready(ctx, e, warmup, null)
            return Launch.Choose("What do you want to start?", targets.map { Launch.Pick(label(it), ready.with(it.file)) })
        }
        val run = exe ?: main
        unreadable(run)?.let { return Launch.Blocked(it) }
        return Launch.Start(Ready(ctx, e, warmup, asked).with(run))
    }

    /** [play] asked for by a row or an answer, where no one waits for what it says: done off the main thread, then carried out on [a]. */
    fun later(a: Activity, id: String, play: (GameEntry) -> Launch) {
        val app = a.applicationContext
        thread(name = "mac-start") {
            val launch = MacBridge.withGame(app, id, play)
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                when (launch) {
                    is Launch.Start -> launch.run.run(a)
                    is Launch.Blocked -> Toast.makeText(a, launch.reason, Toast.LENGTH_LONG).show()
                    is Launch.Ask -> AlertDialog.Builder(a).setMessage(launch.question).setPositiveButton(launch.yes) { _, _ -> launch.run.run(a) }
                        .setNegativeButton("Cancel", null).show()
                    is Launch.Choose -> AlertDialog.Builder(a).setTitle(launch.title)
                        .setItems(launch.options.map { it.label }.toTypedArray()) { _, i -> launch.options[i].run.run(a) }.show()
                    null -> Unit
                }
            }
        }
    }

    fun label(t: MacBundles.LaunchTarget): String = t.name + (if (t.main) " (the game)" else "") + (if (t.helper) " (a tool)" else "")

    /** False while a game runs. One that is on its way out is waited for. */
    private fun gone(ctx: Context): Boolean {
        val until = System.currentTimeMillis() + CLOSING_MS
        while (GameRemoval.gameRunning(ctx)) {
            if (!GameClosing.recent(ctx) || System.currentTimeMillis() > until) return false
            Thread.sleep(200)
        }
        return true
    }

    private fun fileAccess(ctx: Context): Launch.Blocked? = if (Environment.isExternalStorageManager()) null else Launch.Blocked(
        "Allulator may not read files yet. Allow access to all files in Android's settings, then start the game again.",
        Setting.Task("mac_files", "Allow access to files") { c, _, _ ->
            val open = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + c.packageName))
            runCatching { c.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .fold({ TaskResult.done() }, { TaskResult.failed("Android's settings could not be opened.") })
        })

    /** Why the game's files cannot be started, in one or two sentences; null when they can. Also its line in the library. */
    fun problem(ctx: Context, e: GameEntry): String? {
        val root = File(e.dataRoot.trim())
        return when {
            e.isNet -> problemText(e)
            !File(e.appDir).isDirectory && StoragePaths.missingVolume(e.dataRoot) != null ->
                "The drive this game is on is not connected. Connect it and try again."
            !root.isDirectory || !File(e.appDir).isDirectory -> "The game's files are not there any more. If you moved them, add the game again from their new place."
            else -> problemText(e)
        }
    }

    fun problemText(e: GameEntry): String? = e.problem.takeIf { it.isNotEmpty() }?.let { plain(it) }

    /** MacBundles' reasons in plain words. */
    fun plain(problem: String): String = when {
        "Apple Silicon" in problem -> MacInstall.INTEL_ONLY
        "SwiftUI" in problem -> "This is a Mac program with windows of its own, not a game. Only a Mac can show them."
        "Windows game" in problem -> "This is a Windows game packed for the Mac. Add its Windows version instead."
        else -> "The game's program is missing or damaged. Copy the whole .app from the Mac again."
    }

    private fun unreadable(exe: File): String? = when {
        !exe.isFile -> "The game's program ${exe.name} is missing. Copy the whole .app from the Mac again, or add the game again if you moved it."
        !exe.canRead() -> "Android does not let Allulator read ${exe.name}. Move the game to another folder and add it again."
        else -> null
    }

    /** Everything a start needs but the program, read on the worker thread; the log's name is made when it starts. */
    private class Ready(ctx: Context, private val e: GameEntry, private val warmup: Boolean, asked: Asked?) {
        private val dataDir = asked?.data ?: GameLibrary.dataDir(ctx, e.id)
        private val logDir = asked?.logDir ?: LogStorage.getLogsDir(ctx)
        private val intent = intent(ctx, e, warmup, asked?.args)

        fun with(exe: File) = ActivityAction { a -> start(a, exe) }

        private fun start(a: Activity, exe: File) {
            dataDir.mkdirs()
            logDir.mkdirs()
            val log = File(logDir, "machlator_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.log")
            MacPrefs.game(a, e.id).edit().putString(LogStorage.KEY_LAST_LOG, log.absolutePath).apply()
            if (!warmup) MacPrefs.noteStart(a, e.id)
            try {
                a.startActivity(Intent(intent)
                    .putExtra(GameActivity.EXTRA_EXE_PATH, exe.absolutePath)
                    .putExtra(GameActivity.EXTRA_DATA_DIR, dataDir.absolutePath)
                    .putExtra(GameActivity.EXTRA_LOG_PATH, log.absolutePath))
                @Suppress("DEPRECATION")  // the game screen opens on its own loading picture
                a.overridePendingTransition(0, 0)
            } catch (x: RuntimeException) {
                StoreLog.i("MLR_STORE", "start of ${e.id} failed: $x")
                Toast.makeText(a, "The game could not be started.", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** The extras GameActivity reads, but the program, the data folder and the log. */
    fun intent(ctx: Context, e: GameEntry, warmup: Boolean, args: Array<String>?): Intent {
        val p = MacPrefs.game(ctx, e.id)
        val live = LiveSettings.load(ctx)
        val dbg = p.getBoolean(LogStorage.KEY_DEBUG_MODE, false)
        fun text(key: String) = p.getString(key, "") ?: ""
        fun debugOn(key: String) = dbg && p.getBoolean(key, false)
        val driver = MacPrefs.driver(ctx, e.id)
        val mesa = driver?.isMesa == true
        val (_, w, h) = GameActivity.resolutionForHeight(MacPrefs.renderHeight(p))
        return Intent(ctx, GameActivity::class.java).apply {
            putExtra(GameActivity.EXTRA_STEAM_APP_ID, 0)  // Steam's client is not part of Allulator
            putExtra(GameActivity.EXTRA_STEAM_CLOUD_SAVES, false)
            putExtra(GameActivity.EXTRA_GAME_ROOT, e.dataRoot.trim())
            putExtra(GameActivity.EXTRA_GAME_ID, e.id)
            putExtra(GameActivity.EXTRA_PROFILE_ID, e.profileId)
            putExtra(GameActivity.EXTRA_APP_BUNDLE, e.appDir)
            putExtra(GameActivity.EXTRA_ALARM_SEC, if (dbg) p.getInt(LogStorage.KEY_ALARM_SEC, 0).takeIf { it == 15 || it == 30 } ?: 0 else 0)
            putExtra(GameActivity.EXTRA_DEBUG_MODE, dbg)
            putExtra(GameActivity.EXTRA_DEBUG_LOG, debugOn(LogStorage.KEY_DEBUG_LOG))
            putExtra(GameActivity.EXTRA_SHADER_DEBUG, debugOn(LogStorage.KEY_SHADER_DEBUG))
            putExtra(GameActivity.EXTRA_PSO_WARMUP_ONLY, warmup)
            putExtra(GameActivity.EXTRA_RENDER_WIDTH, w)
            putExtra(GameActivity.EXTRA_RENDER_HEIGHT, h)
            putExtra(GameActivity.EXTRA_VK_DRIVER_DIR, driver?.dir?.absolutePath ?: "")
            putExtra(GameActivity.EXTRA_VK_DRIVER_LIB, driver?.libraryName ?: "")
            putExtra(GameActivity.EXTRA_TU_DEBUG, if (dbg) TuDebugFlags.join(TuDebugFlags.parse(text(LogStorage.KEY_TU_DEBUG)),
                text(LogStorage.KEY_TU_DEBUG_EXTRA)) else "")
            putExtra(GameActivity.EXTRA_TU_AUTOTUNE, if (dbg && mesa) known(TuDebugFlags.AUTOTUNE_ALGOS, text(LogStorage.KEY_TU_AUTOTUNE)) else "")
            putExtra(GameActivity.EXTRA_IR3_DEBUG, if (dbg && mesa) known(TuDebugFlags.IR3_DEBUG_OPTIONS, text(LogStorage.KEY_IR3_DEBUG)) else "")
            val options = LaunchScript.launchOptions(text(LogStorage.KEY_LAUNCH_OPTIONS))
            putExtra(GameActivity.EXTRA_PLAYER_ARGS, options.args.toTypedArray())
            putExtra(GameActivity.EXTRA_ENV_VARS, environment(e, p, options.env, dbg).toTypedArray())
            putExtra(GameActivity.EXTRA_GPU_TURBO, live.gpuTurbo)
            putExtra(GameActivity.EXTRA_PERF_DIAG, debugOn(LogStorage.KEY_PERF_DIAG))
            putExtra(GameActivity.EXTRA_GPU_BREADCRUMBS, debugOn(LogStorage.KEY_GPU_BREADCRUMBS))
            putExtra(GameActivity.EXTRA_SPLIT_DRAWS, if (dbg) splitDraws(p) else MachlatorJni.SPLIT_DRAWS_AUTO)
            putExtra(GameActivity.EXTRA_AB_FLAGS, (if (dbg) MacPrefs.debugFlags(p) else 0) or MacPrefs.profileFlags(p, e))
            putExtra(GameActivity.EXTRA_LSFG_DLL, Components.lsfgDll(ctx).takeIf { it.exists() }?.absolutePath ?: "")
            putExtra(GameActivity.EXTRA_GAME_RAM_MB, MacPrefs.gameRamMb(live))
            putExtra(GameActivity.EXTRA_DISCORD_STUB, p.getBoolean(LogStorage.KEY_DISCORD_STUB, true))
            putExtra(GameActivity.EXTRA_STEAM_DRM_FREE, p.getBoolean(LogStorage.KEY_STEAM_DRM_FREE, false))
            putExtra(GameActivity.EXTRA_MAC_ADDRESS, if (MacPrefs.isAppStoreGame(e, p)) MacPrefs.macAddress(ctx, p) else "")
            if (args != null && !warmup) putExtra(GameActivity.EXTRA_GAME_ARGS, args)
        }
    }

    /** Of two variables with one name the later wins: the testing page's come last. */
    fun environment(e: GameEntry, p: android.content.SharedPreferences, launchOptions: List<String>, dbg: Boolean): List<String> {
        val ram = MacPrefs.deviceRamMb
        val side = MacPrefs.textureSide(p) ?: GameProfiles.textureSideByItself(e.bundleId, ram)
        val java = (GameProfiles.javaOptionsByItself(e.bundleId, ram) + " " +
            (p.getString(LogStorage.KEY_JAVA_OPTIONS, "") ?: "").lines().joinToString(" ") { it.trim() }).trim()
        return listOfNotNull(
            if (side > 0) "${RuntimeVars.TEXTURE_MAX}=$side" else null,
            if (MacPrefs.sparseHeaps(p, e)) "${RuntimeVars.SPARSE_HEAPS}=1" else null,
            if (MacPrefs.coldMemory(p, e)) "${RuntimeVars.COLD_MEMORY}=1" else null,
            if (GameProfiles.hangsWithLrz(e.bundleId)) "${RuntimeVars.TURNIP_NOLRZ}=1" else null,
            if (GameProfiles.flickersWithPreamble(e.bundleId, Build.SOC_MODEL)) "${RuntimeVars.TURNIP_NOPREAMBLE}=1" else null,
        ) + launchOptions + listOfNotNull(if (java.isEmpty()) null else "_JAVA_OPTIONS=$java") +
            (if (dbg) LogStorage.parseEnvVars(p.getString(LogStorage.KEY_ENV_VARS, "") ?: "") else emptyList())
    }

    private fun known(of: List<TuDebugFlags.Flag>, value: String): String = if (of.any { it.name == value }) value else ""

    fun splitDraws(p: android.content.SharedPreferences): Int = p.getInt(LogStorage.KEY_SPLIT_DRAWS, MachlatorJni.SPLIT_DRAWS_AUTO)
        .takeIf { it == MachlatorJni.SPLIT_DRAWS_OFF || it == MachlatorJni.SPLIT_DRAWS_ON } ?: MachlatorJni.SPLIT_DRAWS_AUTO
}
