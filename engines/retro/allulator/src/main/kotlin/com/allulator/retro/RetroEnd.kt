package com.allulator.retro

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.allulator.core.ActivityAction
import com.allulator.core.GameEnd

/** Whether a console game runs, and why the last one ended when nobody asked it to. */
internal object RetroEnd {
    const val PROCESS = ":retro_game"
    private const val SIGKILL = 9

    fun running(ctx: Context): Boolean = (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).runningAppProcesses.orEmpty().any { it.processName.endsWith(PROCESS) }

    /** One that is on its way out is waited for. @return whether none runs now */
    fun gone(ctx: Context): Boolean {
        val until = System.currentTimeMillis() + 10_000
        while (running(ctx)) {
            if (left(ctx) < Starts.last(ctx)?.let { Starts.played(ctx, it) } ?: 0L || System.currentTimeMillis() > until) return false
            Thread.sleep(100)
        }
        return true
    }

    /** When the person last left a game. */
    private fun left(ctx: Context): Long = runCatching { Dirs.left(ctx).readText().trim().toLong() }.getOrDefault(0L)
    fun noteLeft(ctx: Context) { runCatching { Dirs.left(ctx).writeSafely("${System.currentTimeMillis()}".toByteArray()) } }

    fun look(ctx: Context, console: Console): GameEnd? {
        val g = Starts.last(ctx)?.let { Library.find(ctx, it) }?.takeIf { it.console == console } ?: return null
        val start = Starts.played(ctx, g.id)
        if (start == 0L || Starts.seen(ctx) >= start || running(ctx)) return null
        val end = runCatching {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getHistoricalProcessExitReasons(ctx.packageName, 0, 32)
                .filter { it.processName.endsWith(PROCESS) && it.timestamp >= start }.minByOrNull { it.timestamp }
        }.getOrNull() ?: return null
        Starts.setSeen(ctx, start)
        if (left(ctx) >= start) return null
        val text = why(end.reason, end.status, end.importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND, console != Console.VITA) ?: return null
        val log = Dirs.log(ctx, console).takeIf { it.length() > 0 }
        return GameEnd("${g.shown} closed by itself", text, log?.let { f -> ActivityAction { a ->
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(a, a.packageName + ".retro.logs", f))
                .putExtra(Intent.EXTRA_SUBJECT, "Log of ${g.shown}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            a.startActivity(Intent.createChooser(send, "Send the log"))
        } })
    }

    /** @param place the next start can go on from there */
    fun why(reason: Int, status: Int, background: Boolean, place: Boolean = true): String? = when (reason) {
        ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED, ApplicationExitInfo.REASON_PERMISSION_CHANGE,
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE, ApplicationExitInfo.REASON_PACKAGE_UPDATED -> null
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ->
            "The console's system ran into an error it could not get over. If it happens again, try another GPU driver or a lower resolution in the game's settings."
        ApplicationExitInfo.REASON_ANR -> "It did not answer any more, so Android closed it. If it happens again, try a lower resolution in the game's settings."
        ApplicationExitInfo.REASON_LOW_MEMORY -> memory(background, place)
        ApplicationExitInfo.REASON_SIGNALED -> if (status == SIGKILL) memory(background, place) else
            "The console's system ran into an error it could not get over. If it happens again, try another GPU driver or a lower resolution in the game's settings."
        else -> if (background) "Android closed it while another app was open." else "Android closed it and gave no reason."
    }

    private fun memory(background: Boolean, place: Boolean) =
        if (background) "Android closed it while another app was open, most likely to get memory for that one." + if (place) " The next start offers to go on from where you left." else ""
        else "Android closed it. Most of the time the phone ran out of memory. Close other apps before you play."
}
