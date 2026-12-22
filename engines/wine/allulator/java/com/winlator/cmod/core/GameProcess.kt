package com.winlator.cmod.core

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.lang.ref.WeakReference
import java.nio.channels.FileLock

/**
 * A Windows game has a process of its own, which ends with it: the next game finds everything fresh, and Home never has to start again.
 * [ContainerSessionGate] kept games and changes to the Windows files apart inside one process. Between two it is a lock on a file, which
 * Linux gives back when the process that holds it ends, however it ends. Beside it lies a note that is there from a game's start to its
 * proper end: a note without a lock means that the game was cut off.
 */
object GameProcess {
    private const val TAG = "GameProcess"
    private const val NAME = ":win_game"

    private var file: File? = null
    private var open: RandomAccessFile? = null
    private var lock: FileLock? = null
    private var holds = 0

    /** Until this is called there is only one process to think of (tests). */
    @JvmStatic fun use(folder: File) = synchronized(this) { file = File(folder, "wine_session.lock") }

    private val note: File? get() = file?.let { File(it.path.removeSuffix(".lock") + ".running") }

    // ---- the lock ----

    /** @return false while another process holds it. Asking takes it for a moment too, so a game's start gives it some [waitMs]. */
    @JvmStatic fun hold(waitMs: Long): Boolean {
        val end = System.nanoTime() + waitMs * 1_000_000
        while (!tryHold()) {
            if (System.nanoTime() >= end) return false
            Thread.sleep(20)
        }
        return true
    }

    // Closing any handle of the file gives a process's lock back, so there is never a second one while it is held.
    @Synchronized private fun tryHold(): Boolean {
        val f = file ?: return true
        if (lock == null) {
            val handle = try { RandomAccessFile(f, "rw") } catch (e: IOException) { Log.w(TAG, "lock", e); return true }
            lock = try { handle.channel.tryLock() } catch (e: IOException) { Log.w(TAG, "lock", e); null }
            if (lock == null) { handle.close(); return false }
            open = handle
        }
        holds++
        return true
    }

    @JvmStatic @Synchronized fun release() {
        if (holds == 0 || --holds > 0) return
        runCatching { lock?.release() }
        runCatching { open?.close() }
        lock = null
        open = null
    }

    @JvmStatic @Synchronized fun heldElsewhere(): Boolean {
        if (file == null || lock != null) return false
        if (!tryHold()) return true
        release()
        return false
    }

    /** The game was left, and its process is still copying saves or closing Windows. */
    @JvmStatic fun isEnding(): Boolean = note?.exists() == false && heldElsewhere()

    /** @return false when it is still ending after [ms] */
    fun awaitEnd(ms: Long): Boolean {
        val end = SystemClock.uptimeMillis() + ms
        while (isEnding()) {
            if (SystemClock.uptimeMillis() > end) return false
            Thread.sleep(50)
        }
        return true
    }

    /** The process of a game that was cut off, once. */
    fun takeCutOff(): Int? {
        val n = note?.takeIf { it.exists() } ?: return null
        if (heldElsewhere()) return null
        val pid = runCatching { n.readText().trim().toInt() }.getOrDefault(0)
        n.delete()
        return pid
    }

    // ---- inside the game's process ----

    private var game: WeakReference<Activity>? = null

    @JvmStatic fun started(activity: Activity) {
        game = WeakReference(activity)
        try { note?.writeText("${Process.myPid()}") } catch (e: IOException) { Log.w(TAG, "note", e) }
    }

    @JvmStatic fun current(): Activity? = game?.get()?.takeIf { !it.isDestroyed }

    /** The game ends as it should: nothing is said about it later. */
    @JvmStatic fun left() { note?.delete() }

    /** Back to Home. It is below the game; when Android has taken it away meanwhile, it is opened anew. */
    @JvmStatic fun close(activity: Activity) {
        left()
        if (activity.isTaskRoot && activity.hasWindowFocus()) activity.packageManager.getLaunchIntentForPackage(activity.packageName)?.let(activity::startActivity)
        activity.finish()
    }

    /** The last thing the game's activity does. A moment later, so that Android hears of its end first. */
    @JvmStatic fun destroyed(activity: Activity) {
        if (!activity.isFinishing) return
        left()
        if (Application.getProcessName().endsWith(NAME)) Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 300)
    }

    /** Two processes write the engine's settings: each reads what the other wrote before it goes on. */
    @Suppress("DEPRECATION")
    @JvmStatic @JvmOverloads fun fresh(ctx: Context, name: String = ctx.packageName + "_preferences") =
        ctx.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE or Context.MODE_MULTI_PROCESS)!!
}
