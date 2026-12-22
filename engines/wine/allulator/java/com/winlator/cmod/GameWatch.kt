package com.winlator.cmod

import android.app.Activity
import android.util.Log
import androidx.appcompat.app.AlertDialog
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ProcessHelper
import java.io.File

/**
 * Says so when nothing of a game runs any more. Windows itself goes on, so all that is left on the screen is an empty desktop: black.
 * Also for a game that Windows ended before it showed anything.
 */
internal class GameWatch {
    enum class End { NEVER_STARTED, CLOSED }

    private var seen = false
    private var empty = 0

    /** @param programs the names of every program of Windows that runs now, looked at every [STEP_MS] */
    fun look(programs: List<Set<String>>): End? {
        val names = programs.map { all -> all.map { WineFiles.lower(it) } }
        val game = names.any { all -> all.isNotEmpty() && all.none(::isWindows) }
        // Windows prepares itself at the first start and after an update, and starts the game afterwards
        val ready = names.any { STARTER in it } && names.none { "wineboot.exe" in it }
        if (game) seen = true
        if (game || !seen && !ready) { empty = 0; return null }
        empty++
        return if (seen && empty >= CLOSED_AFTER) End.CLOSED else if (!seen && empty >= NEVER_AFTER) End.NEVER_STARTED else null
    }

    companion object {
        const val STEP_MS = 2000L
        const val CLOSED_AFTER = 4      // a launcher ends before the game that it started is there
        const val NEVER_AFTER = 12
        private const val STARTER = "winhandler.exe"

        private val WINDOWS = setOf(
            STARTER, "explorer.exe", "services.exe", "winedevice.exe", "svchost.exe", "plugplay.exe", "rpcss.exe", "tabtip.exe", "start.exe", "conhost.exe", "wineboot.exe",
            "winemenubuilder.exe", "dllhost.exe", "spoolsv.exe", "wmiprvse.exe", "mscorsvw.exe", "ngen.exe", "xalia.exe", "wfm.exe", "wineserver", "wineserver64", "wine", "wine64",
            "wine-preloader", "wine64-preloader", "box64", "sh",
        )

        /** Linux keeps the first 15 letters of a program's name. */
        private fun isWindows(name: String) = name in WINDOWS || name.length == 15 && WINDOWS.any { it.startsWith(name) }

        private fun name(path: String) = path.trim().trim('"').substringAfterLast('/').substringAfterLast('\\')

        /** What a process calls itself, and the program it was started as. Empty for one that has ended already. */
        fun names(stat: String, command: String): Set<String> {
            val own = stat.substringAfter('(', "").substringBeforeLast(')', "")
            if (stat.substringAfterLast(')').trim().startsWith("Z")) return emptySet()
            return setOf(own, name(command.substringBefore('\u0000'))).filterTo(HashSet()) { it.isNotEmpty() }
        }

        private fun running(): List<Set<String>> = ProcessHelper.listRunningWineProcesses().map { pid ->
            runCatching { names(File("/proc/$pid/stat").readText(), File("/proc/$pid/cmdline").readText()) }.getOrDefault(emptySet())
        }

        /** Runs until the game's activity ends. @param leave what "Back" does */
        @JvmStatic fun start(activity: Activity, shortcut: Shortcut?, leave: Runnable) {
            if (shortcut == null) return   // the Windows desktop: it is there for its own sake
            Thread({
                val watch = GameWatch()
                var dialog: AlertDialog? = null
                try {
                    while (!activity.isFinishing && !activity.isDestroyed) {
                        Thread.sleep(STEP_MS)
                        val end = watch.look(running())
                        if (end == null) {
                            dialog?.let { d -> activity.runOnUiThread { d.dismiss() } }
                            dialog = null
                        } else if (dialog == null) {
                            val missing = if (end == End.CLOSED) emptyList() else WineFiles.program(shortcut)?.let { WineNeeds.missing(activity, shortcut.container, it) }.orEmpty()
                            Log.i("GameWatch", "$end $missing")
                            dialog = show(activity, end, missing, leave) ?: return@Thread
                        }
                    }
                } catch (_: InterruptedException) {
                } catch (e: RuntimeException) {
                    Log.w("GameWatch", e)
                }
            }, "game-watch").apply { isDaemon = true }.start()
        }

        fun words(end: End, missing: List<String>): Pair<String, String> = when {
            end == End.CLOSED -> "The game has closed" to "Nothing of it is running any more. If you did not close it yourself, something in it went wrong."
            missing.isNotEmpty() -> "The game did not start" to WineNeeds.words(missing)
            else -> "The game did not start" to "Windows closed it right away. Most often a file of the game is missing or damaged. Copy the whole game to the phone again from your own copy."
        }

        private fun show(activity: Activity, end: End, missing: List<String>, leave: Runnable): AlertDialog? {
            var shown: AlertDialog? = null
            val done = java.util.concurrent.CountDownLatch(1)
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    val (title, text) = words(end, missing)
                    shown = AlertDialog.Builder(activity).setTitle(title).setMessage(text)
                        .setPositiveButton("Back to Allulator") { _, _ -> leave.run() }.setNegativeButton("Stay", null).show()
                }
                done.countDown()
            }
            done.await()
            return shown
        }
    }
}
