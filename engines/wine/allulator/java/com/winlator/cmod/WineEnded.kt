package com.winlator.cmod

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.allulator.core.GameEnd
import com.winlator.cmod.core.GameProcess

/** What became of a game that was not left the usual way: Android keeps a record of why each process ended. */
internal object WineEnded {
    fun take(ctx: Context): GameEnd? {
        val pid = GameProcess.takeCutOff() ?: return null
        val info = try {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, pid, 1).firstOrNull()
        } catch (_: RuntimeException) { null } ?: return null
        return words(info.reason, info.status)?.let { GameEnd("${WineLaunch.lastTitle(ctx) ?: "The Windows game"} stopped", it) }
    }

    /** null: the person or Android's own business (an app update, closed from the list of recent apps) ended it. */
    fun words(reason: Int, status: Int): String? = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> MEMORY
        ApplicationExitInfo.REASON_SIGNALED -> if (status == 9) MEMORY else BROKEN
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> BROKEN
        ApplicationExitInfo.REASON_ANR -> "The game did not answer for some time, so the phone closed it."
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "The phone closed the game because it used too much power in the background. Leave a game from its own menu when you take a break."
        else -> null
    }

    private const val MEMORY = "The phone ran out of memory and closed the game. Close other apps before you play, or choose a lower resolution in the game's settings."
    private const val BROKEN = "The part of Allulator that runs Windows games stopped because of an error. Start the game again. If it happens every time, choose Compatibility under Speed or stability in the game's settings, or another GPU driver."
}
