package com.winlator.cmod

import android.app.Activity
import android.util.Log
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.ProcessHelper
import java.io.File
import java.util.function.IntSupplier
import java.util.function.LongSupplier

/**
 * Says so when nothing of a game runs any more, or when it is stuck. Windows itself goes on, so all that is left on the screen is an empty desktop: black.
 * Also for a game that Windows ended before it showed anything.
 */
internal class GameWatch {
    enum class End { NEVER_STARTED, CLOSED, STUCK }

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

    /** The processes of the game that the last whole look found. While one of them is there, nothing else has to be read. */
    private var known: Map<Int, String> = emptyMap()
    private var quick = 0

    /**
     * Whether the game is still there by one small file, in the place of three for every process of the phone.
     * @param name what a process calls itself now, null when it is gone
     */
    fun stillThere(name: (Int) -> String?): Boolean {
        if (known.isEmpty() || quick >= WHOLE_EVERY) return false
        quick++
        return known.any { (pid, own) -> name(pid) == own }
    }

    fun found(game: Map<Int, String>) { known = game; quick = 0 }

    /** Knows a game whose parts wait for each other: it draws nothing for a minute, and does next to nothing either. One that loads is busy. */
    class Stuck {
        private var frames = -1L
        private var since = 0L
        private var spent = 0L

        /** @param cpu the milliseconds that the game's programs have worked so far, null when that is not known, or the game is paused or not in front */
        fun look(now: Long, drawn: Long, cpu: Long?): Boolean {
            if (cpu == null || drawn != frames || cpu < spent) { frames = drawn; since = now; spent = cpu ?: Long.MAX_VALUE; return false }
            if (now - since < STUCK_MS) return false
            val idle = cpu - spent < (now - since) * IDLE
            if (!idle) { since = now; spent = cpu }
            return idle && drawn > 0
        }
    }

    companion object {
        const val STEP_MS = 2000L
        /** Quick looks between two whole ones: one in a minute. */
        const val WHOLE_EVERY = 29
        const val CLOSED_AFTER = 4      // a launcher ends before the game that it started is there
        const val NEVER_AFTER = 12
        const val STUCK_MS = 60_000L
        /** Of one core. The sound and the controllers of a game that is stuck go on, and take some. */
        const val IDLE = 0.2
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

        /** What a process calls itself, null when it has ended. */
        private fun own(pid: Int): String? = runCatching { File("/proc/$pid/stat").readText() }.getOrNull()?.takeIf { names(it, "").isNotEmpty() }?.run { substringAfter('(').substringBeforeLast(')') }

        private fun running(): Map<Int, Set<String>> = ProcessHelper.listRunningWineProcesses().associate { pid ->
            pid.toInt() to runCatching { names(File("/proc/$pid/stat").readText(), File("/proc/$pid/cmdline").readText()) }.getOrDefault(emptySet())
        }

        private fun worked(pids: Set<Int>): Long? = runCatching { worked(pids.map { File("/proc/$it/stat").readText() }) }.getOrNull()

        /**
         * How long programs have worked, in milliseconds: the 14th and 15th value of "stat", in hundredths of a second.
         * null when one of them is stopped ("T"): that is how "Pause" holds a game, and it is not stuck then.
         */
        fun worked(stats: List<String>): Long? {
            val values = stats.map { it.substringAfterLast(')').trim().split(' ') }
            return if (values.isEmpty() || values.any { it[0] == "T" }) null else values.sumOf { it[11].toLong() + it[12].toLong() } * 10
        }

        /** The one that all others talk to: it stays as it is. */
        private fun isServer(names: Set<String>) = names.any { WineFiles.lower(it).startsWith("wineserver") }

        private fun isGame(names: Collection<String>) = names.isNotEmpty() && names.none { isWindows(WineFiles.lower(it)) }

        /**
         * Runs until the game's activity ends. Also shares out the cores ([WineThreads]).
         * @param leave what "Back" does
         * @param cores those the person gave the game, as bits
         */
        @JvmStatic fun start(activity: Activity, shortcut: Shortcut?, leave: Runnable, cores: Int, limit: IntSupplier, frames: LongSupplier) {
            if (shortcut == null) return   // the Windows desktop: it is there for its own sake
            Thread({
                val watch = GameWatch()
                val threads = if (WineThreads.wanted(shortcut)) WineThreads(WineThreads.real) else null
                val runs = WineRuns.Recorder(activity.applicationContext, shortcut)
                val stuck = Stuck()
                var dialog: AlertDialog? = null
                var said = false
                try {
                    while (!activity.isFinishing && !activity.isDestroyed) {
                        Thread.sleep(STEP_MS)
                        runs.look(android.os.SystemClock.elapsedRealtime(), frames.asLong)
                        val inFront = (activity as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) != false
                        if (stuck.look(android.os.SystemClock.elapsedRealtime(), frames.asLong, if (inFront) worked(watch.known.keys) else null)) {
                            if (!said) { said = true; Log.i("GameWatch", "${End.STUCK}"); dialog = show(activity, End.STUCK, emptyList(), shortcut, leave) }
                            continue
                        }
                        if (threads == null && watch.stillThere(::own)) continue
                        val programs = running()
                        val end = watch.look(programs.values.toList())
                        val (game, others) = programs.entries.filterNot { isServer(it.value) }.partition { isGame(it.value) }
                        watch.found(game.mapNotNull { (pid, _) -> own(pid)?.let { pid to it } }.toMap())
                        threads?.look(game.map { it.key }, others.map { it.key }, cores, limit.asInt, frames.asLong, WineThreads.held())
                        if (end == null) {
                            dialog?.let { d -> activity.runOnUiThread { d.dismiss() } }
                            dialog = null
                        } else if (dialog == null) {
                            val missing = if (end == End.CLOSED) emptyList() else WineFiles.program(shortcut)?.let { WineNeeds.missing(activity, shortcut.container, it) }.orEmpty()
                            Log.i("GameWatch", "$end $missing")
                            dialog = show(activity, end, missing, shortcut, leave) ?: return@Thread
                        }
                    }
                } catch (_: InterruptedException) {
                } catch (e: RuntimeException) {
                    Log.w("GameWatch", e)
                } finally {
                    runs.save()
                }
            }, "game-watch").apply { isDaemon = true }.start()
        }

        private const val CAREFUL = "Some games need Compatibility, which is slower. The next start of this game uses it if you choose it here."

        fun words(end: End, missing: List<String>): Pair<String, String> = when {
            end == End.STUCK -> "The game is stuck" to "It has drawn nothing for a minute, and it is not loading either."
            end == End.CLOSED -> "The game has closed" to "Nothing of it is running any more. If you did not close it yourself, something in it went wrong."
            missing.isNotEmpty() -> "The game did not start" to WineNeeds.words(missing)
            else -> "The game did not start" to "Windows closed it right away. Most often a file of the game is missing or damaged. Copy the whole game to the phone again from your own copy."
        }

        private fun show(activity: Activity, end: End, missing: List<String>, game: Shortcut, leave: Runnable): AlertDialog? {
            var shown: AlertDialog? = null
            val done = java.util.concurrent.CountDownLatch(1)
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    val (title, text) = words(end, missing)
                    val fast = missing.isEmpty() && !WineSpeed.isCareful(game)
                    shown = AlertDialog.Builder(activity).setTitle(title).setMessage(if (fast) "$text\n\n$CAREFUL" else text)
                        .setPositiveButton("Back to Allulator") { _, _ -> leave.run() }.setNegativeButton("Stay", null)
                        .apply { if (fast) setNeutralButton("Use Compatibility") { _, _ -> WineSpeed.careful(game); leave.run() } }.show()
                }
                done.countDown()
            }
            done.await()
            return shown
        }
    }
}
