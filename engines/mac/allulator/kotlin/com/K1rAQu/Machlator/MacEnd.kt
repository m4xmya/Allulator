package com.K1rAQu.Machlator

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import com.allulator.core.ActivityAction
import com.allulator.core.GameEnd
import java.io.File
import java.io.RandomAccessFile

/**
 * Finds out whether the last game stopped without being asked to: Android keeps a record of how each process ended, the game's process leaves
 * a mark when the person quits ([GameClosing]), and the log says when the game ended itself.
 */
internal object MacEnd {
    private const val TAIL = 512 * 1024
    /** A game that ends without an error this soon was not quit in its own menu. */
    private const val AT_ONCE_MS = 20_000L

    // What the runtime writes (runtime/game/game_runner.cpp, runtime/darwin/darwin_crt.cpp, metal_runtime_submit_commit.inl).
    const val RETURNED = "Game main() returned "
    const val CALLED_EXIT = "Guest called exit("
    const val HANDED_OVER = "the launcher starts the app it asked for"
    const val GPU_LOST = "GPU device lost"
    const val TEST_TIMER = "TEST TIMER EXPIRED"
    /** The runtime's own exit after [GPU_LOST], and the test timer's. */
    private const val EXIT_GPU = 75
    private const val EXIT_TIMER = 128 + 14
    private const val SIGKILL = 9

    fun look(ctx: Context): GameEnd? {
        val id = MacPrefs.started(ctx) ?: return null
        val start = MacPrefs.lastPlayed(ctx, id)
        if (start == 0L || MacPrefs.endSeen(ctx) >= start || GameRemoval.gameRunning(ctx)) return null
        // The first end after the start: a later one is that of a run that only prepared shaders. Android may write it a moment late.
        val end = records(ctx).filter { it.timestamp >= start }.minByOrNull { it.timestamp } ?: return null
        MacPrefs.setEndSeen(ctx, start)
        val e = GameLibrary.find(ctx, id) ?: return null
        MacHome.turn(ctx, e)
        if (quitAt(ctx) >= start) return null
        val log = MacPrefs.game(ctx, id).getString(LogStorage.KEY_LAST_LOG, null)?.let { File(it) }?.takeIf { it.isFile && it.length() > 0 }
        val text = why(end.reason, end.status, end.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND, end.timestamp - start,
            log?.let { tail(it) } ?: "") ?: return null
        StoreLog.i("MLR_STORE", "$id ended by itself: reason ${end.reason}, status ${end.status}, importance ${end.importance}")
        // Another app gets the log through LogFileProvider, which looks in the logs folder of the game and in the app's own.
        val shared = log?.takeIf { l -> MacBridge.withGame(ctx, id) { File(LogStorage.getLogsDir(ctx), l.name).isFile } == true }
        val name = MacPrefs.name(ctx, e)
        return GameEnd("$name closed by itself", text, shared?.let { l -> ActivityAction { a ->
            MacBridge.withGame(a, id) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, LogFileProvider.uriForLogFile(a, l))
                    .putExtra(Intent.EXTRA_SUBJECT, "Log of $name").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                a.startActivity(Intent.createChooser(send, "Send the log"))
            }
        } })
    }

    private fun records(ctx: Context): List<ApplicationExitInfo> = runCatching {
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getHistoricalProcessExitReasons(ctx.packageName, 0, 32)
            .filter { it.processName.endsWith(GameActivity.PROCESS) }
    }.getOrDefault(emptyList())

    /** When the person last quit a game. */
    private fun quitAt(ctx: Context): Long = runCatching { File(ctx.macFilesDir, "game_closing").readText().trim().toLong() }.getOrDefault(0L)

    private fun tail(log: File): String = runCatching {
        RandomAccessFile(log, "r").use { f ->
            f.seek((f.length() - TAIL).coerceAtLeast(0))
            ByteArray((f.length() - f.filePointer).toInt()).also { f.readFully(it) }.toString(Charsets.UTF_8)
        }
    }.getOrDefault("")

    /** The number behind [mark] where it stands last, or null. */
    private fun number(log: String, mark: String): Int? = log.lastIndexOf(mark).takeIf { it >= 0 }?.let { at ->
        Regex("-?\\d+").matchAt(log, at + mark.length)?.value?.toIntOrNull()
    }

    /**
     * Why a game ended and what may help, or null when nothing has to be said.
     *
     * @param background another app was in front
     * @param lived how long the game ran, in ms
     */
    fun why(reason: Int, status: Int, background: Boolean, lived: Long, log: String): String? {
        if (TEST_TIMER in log || HANDED_OVER in log) return null
        val own = number(log, RETURNED) ?: number(log, CALLED_EXIT) ?: status.takeIf { reason == ApplicationExitInfo.REASON_EXIT_SELF }
        return when {
            reason in ASKED_FOR || own == EXIT_TIMER -> null
            GPU_LOST in log || own == EXIT_GPU -> "The GPU stopped working on what the game drew. If it happens again, try another GPU driver in the game's " +
                "settings, under Performance."
            own == 0 -> if (lived >= AT_ONCE_MS) null else "It ended right after its start and gave no error. Some games do that when a file is missing or when they " +
                "look for a store that is not there."
            own != null -> "The game ended itself with an error (number $own). Its log may say more."
            reason == ApplicationExitInfo.REASON_ANR -> "It did not answer any more, so Android closed it. If it happens again, try a lower resolution or another GPU " +
                "driver in the game's settings."
            reason == ApplicationExitInfo.REASON_LOW_MEMORY || reason == ApplicationExitInfo.REASON_SIGNALED && status == SIGKILL ->
                if (background) "Android closed it while another app was open, most likely to get memory for that one. Save in the game before you leave it."
                else "Android closed it. Most of the time the phone ran out of memory. Close other apps before you play, and choose a lower texture quality or " +
                    "resolution in the game's settings."
            reason in CRASHES -> "The game ran into an error it could not get over. If it happens again, try another GPU driver or a lower texture quality in the " +
                "game's settings."
            else -> if (background) "Android closed it while another app was open. Save in the game before you leave it." else "Android closed it and gave no reason."
        }
    }

    private val ASKED_FOR = setOf(ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE, ApplicationExitInfo.REASON_PACKAGE_UPDATED)
    private val CRASHES = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_SIGNALED,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
}
