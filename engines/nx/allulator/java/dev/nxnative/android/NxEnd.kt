package dev.nxnative.android

import android.content.Context
import android.os.Process
import android.os.SystemClock
import com.allulator.core.GameEnd

/**
 * A game that stopped by itself, told once: ExitWatch's record of the run with Android's own of the process and what the log says (LogDigest), in words that
 * fit Allulator's rows.
 */
internal object NxEnd {
    fun take(ctx: Context): GameEnd? {
        val rec = ExitWatch.read(ctx)
        if (!ExitNotice.pending(rec)) return null
        val pid = rec["pid"]?.toIntOrNull() ?: 0
        if (pid == Process.myPid() || pid > 0 && ExitWatch.alive(ctx, pid)) return null   // it still runs
        val start = rec["start"]?.toLongOrNull() ?: 0
        val restarted = start in 1 until System.currentTimeMillis() - SystemClock.elapsedRealtime()
        // Android writes down why a process ended a moment after it is gone
        var looks = 8
        while (!restarted && !ExitNotice.selfExplained(rec) && ExitWatch.exitInfo(ctx, pid, start - 1000) == null && looks-- > 0) SystemClock.sleep(250)
        val end = ExitWatch.end(ctx, rec, false)
        val log = ExitWatch.logOf(ctx, rec)
        val verdict = end?.let { ExitWatch.digest(ctx, log, rec, it) ?: LogDigest(emptyList(), emptyList()).verdict(rec, it.reason, it.status, it.desc, it.background) }
        log?.let { NxHome.keepLog(ctx, rec["title"].orEmpty().uppercase(), listOf(it, ExitWatch.digestOf(it))) }
        ExitWatch.shown(ctx)
        if (end == null || verdict == null) return null   // stopped by the person, an update, or the game's own end
        val text = if (restarted && end.reason == ExitNotice.NONE && verdict.kind == "cut_short") RESTARTED else words(end, verdict) ?: return null
        return GameEnd("${title(ctx, rec)} stopped", text, log?.let { l ->
            val digest = ExitWatch.digestOf(l).takeIf { it.isFile }
            NxAppSettings.share("Share the log", listOfNotNull(l, digest))
        })
    }

    private fun title(ctx: Context, rec: Map<String, String>): String {
        val id = rec["title"].orEmpty()
        return Game.load(ctx).firstOrNull { it.titleId.equals(id, true) }?.let { NxLibrary.title(ctx, it) }
            ?: rec["name"]?.takeIf { it.isNotBlank() && it != "null" } ?: Profile.of(id)?.name ?: "The Switch 2 game"
    }

    /** What happened and what helps. null when there is nothing to tell */
    fun words(end: ExitWatch.End, v: LogDigest.Verdict): String? {
        val memory = if (end.background) MEMORY_BEHIND else MEMORY
        when (v.kind) {
            "stopped", "normal_exit" -> return null
            "out_of_memory" -> return memory
            "killed" -> return if (end.reason == ExitNotice.EXCESSIVE_RESOURCE_USAGE) RESOURCES else if (end.status != 9) CRASHED else if (end.background) MEMORY_BEHIND else KILLED
        }
        if (v.kind == "cut_short" && end.reason == ExitNotice.PERMISSION_CHANGE) return "Android closed the game because a permission of Allulator was changed. Start it again."
        return when (v.rule) {
            "gpu-hang", "fence-stuck", "upload-stuck" -> "The GPU stopped answering, so the game had to close. $DRIVER"
            "device-lost" -> "The GPU driver stopped working, so the game had to close. $DRIVER"
            "graceful-late" -> "The game took too long to end, so it was closed. There is nothing you need to do."
            "game-abort" -> "The game stopped itself, because something did not work the way it expects. $AGAIN"
            "romfs-missing" -> "The game's files are missing or damaged. Check that they are still where they were, or copy the game to the phone again. Your saves stay."
            "fatal-open", "missing-symbol", "crash-ill" -> "The game's prepared data is not complete or does not fit this version of Allulator. Press \"Prepare again\" on the game's page. Your saves stay."
            "tls-slot" -> "Something else on this phone uses a place in memory that the game needs. Restart the phone and try again."
            "guest-block" -> "There was not enough room in memory to start the game. Close other apps or restart the phone, then try again."
            "save-journal" -> "The game's save was being replaced when that was interrupted, so the game did not touch it. Restore a backup in the game's settings, under Saves."
            "crash-bus" -> "The game could not read its files or the memory. Check that the phone has free space and that the game was copied completely, then start it again."
            else -> when (v.kind) {
                "driver_lost" -> "The GPU driver stopped working, so the game had to close. $DRIVER"
                "hang", "anr" -> "The game stopped responding, so it was closed. $AGAIN"
                "host_fatal" -> "The game needed something that Allulator cannot do yet. An update of Allulator may fix it. The log says what it was."
                "java_crash" -> "The part of Allulator that shows the game stopped because of an error. $AGAIN"
                "crashed" -> CRASHED
                "host_error" -> "The game ended with an error. $AGAIN"
                else -> "The game closed, and the phone does not say why. $AGAIN"
            }
        }
    }

    private const val DRIVER = "Try another GPU driver or a lower resolution in the game's settings, and let the phone cool down if it is hot."
    private const val AGAIN = "Start it again. If it happens every time, the log helps to find out why."
    private const val CRASHED = "The game crashed. Start it again. If it happens every time, try another GPU driver in the game's settings."
    private const val ROOM = "Close other apps before you play, or turn on \"Use less memory\" in the game's settings, under Advanced."
    private const val MEMORY = "The phone ran out of memory, so the game was closed. $ROOM"
    private const val MEMORY_BEHIND = "The phone needed the memory while the game was in the background, so the game was closed. What was not saved in the game is lost. $ROOM"
    private const val KILLED = "Android closed the game without saying why. Most often the phone needed the memory. $ROOM"
    private const val RESOURCES = "Android closed the game because it used too much of the phone's power. Stop a game when you take a longer break."
    private const val RESTARTED = "The phone was switched off or restarted while the game was open. What was not saved in the game is lost."
}
