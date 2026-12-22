package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.Progress
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Installs a game from a disk image, run to its end inside "add". The image is always kept: using it up cannot be taken back. */
internal object MacInstall {
    const val INTEL_ONLY = "This version is only for older Macs with Intel processors. A version for Apple silicon is needed."
    /** Left free beside the game, for its saves and shaders. */
    private const val SPARE = 256L shl 20

    /** What an image holds, or why it cannot be read. */
    class Read(val apps: List<DmgInstaller.Found>, val error: String?)

    private class Reading {
        @Volatile var read: Read? = null
        val done = CountDownLatch(1)
    }

    private val readings = LinkedHashMap<String, Reading>()

    /**
     * What [dmg] holds, or null when that is not known within [waitMs]: an image on a slow drive takes longer than a picker may. The
     * reading then goes on by itself, and the next question has its answer.
     */
    fun read(ctx: Context, dmg: File, waitMs: Long): Read? {
        val key = "${dmg.absolutePath}|${dmg.length()}|${dmg.lastModified()}"
        val r = synchronized(readings) {
            readings[key] ?: if (waitMs <= 0) return null else Reading().also { r ->
                if (readings.size >= 4) readings.remove(readings.keys.first())
                readings[key] = r
                val app = ctx.applicationContext
                Thread({
                    val read = try {
                        Read(DmgInstallJob.installer(app).bundlesIn(dmg), null)
                    } catch (t: Throwable) {
                        DmgLog.failed(app, "reading", t, dmg)
                        // Not kept: a drive that was pulled out may be back the next time.
                        synchronized(readings) { readings.remove(key) }
                        Read(emptyList(), words(DmgTrouble.of(t), t.message ?: ""))
                    }
                    r.read = read
                    r.done.countDown()
                }, "mac-dmg-read").apply { isDaemon = true }.start()
            }
        }
        r.done.await(waitMs.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        return r.read
    }

    /** [inside]: the app's path in the image, or null for the only one. */
    fun install(ctx: Context, dmg: File, inside: String?, progress: Progress): AddResult {
        if (DmgInstallJob.running) return AddResult.failed("Another game is being installed. Wait until it is done, then try again.")
        progress.step("Reading the disk image", -1)
        var read: Read? = null
        while (read == null) {
            if (progress.cancelled()) return AddResult.cancelled()
            read = read(ctx, dmg, 250)
        }
        read.error?.let { return AddResult.failed(it) }
        val app = when {
            inside != null -> read.apps.firstOrNull { it.volumePath.trimStart('/') == inside }
            read.apps.size > 1 -> return AddResult.failed("This disk image holds several programs. Pick it again and choose one.")
            else -> read.apps.firstOrNull()
        } ?: return AddResult.failed("There is no Mac game in this disk image.")
        if (app.foreignCpu != null) return AddResult.failed(INTEL_ONLY)

        val base = DmgInstallUi.defaultInstallDir(ctx)
        DmgInstallUi.folderProblem(base)?.let {
            return AddResult.failed("The game can't be installed in ${base.path}: $it. Choose another folder in Settings, under Storage.")
        }
        val title = app.name.dropLast(".app".length)
        val home = homeFor(base, title, app.name)
            ?: return AddResult.failed("$title is already in ${base.path}. Pick that folder to add it, or remove it first.")
        val free = DmgInstallUi.freeBytes(base)
        if (free < app.bytes + SPARE) {
            return AddResult.failed("There is not enough free space. The game needs ${sizeText(app.bytes + SPARE)}, and ${sizeText(free)} is free.")
        }

        val installer = DmgInstallJob.installer(ctx)
        installer.abandon()  // one that was cut off on a drive that is gone; everything else was tidied up at the start of the app
        val made = !home.exists()
        home.mkdirs()
        var added = false
        try {
            val plan = try {
                installer.plan(dmg, app.volumePath, home, keepImage = true)
            } catch (e: Exception) {
                DmgLog.failed(ctx, "planning", e, dmg)
                return AddResult.failed(words(DmgTrouble.of(e), e.message ?: ""))
            }
            val stopped = run(ctx, plan, title, progress)
            val error = DmgInstallJob.error
            val done = DmgInstallJob.finished == plan.dest
            DmgInstallJob.error = null
            DmgInstallJob.finished = null
            DmgInstallJob.notice = null
            if (!done) {
                installer.abandon()
                return if (stopped && error == null) AddResult.cancelled()
                    else AddResult.failed((error ?: "").substringAfter("\n\n", error ?: "").let { words(DmgTrouble.of(it), it) })
            }
            val e = GameLibrary.load(ctx).firstOrNull { File(it.appDir).absolutePath == plan.dest.absolutePath }
            if (e == null) {
                GameRemoval.deleteTree(plan.dest)
                return AddResult.failed("The game was unpacked, but it can't be read. The disk image may be damaged.")
            }
            added = true
            MacPrefs.migrate(ctx, e)
            return AddResult.added(MacBridge.ref(ctx, e))
        } finally {
            if (!added && made) home.delete()  // goes only when it is empty
        }
    }

    /** Runs the job to its end. True when the person stopped it. */
    private fun run(ctx: Context, plan: DmgInstaller.Plan, title: String, progress: Progress): Boolean {
        var stopped = false
        DmgInstallJob.start(ctx, plan)
        while (DmgInstallJob.running) {
            if (!stopped && progress.cancelled()) {
                stopped = true
                DmgInstallJob.requestPause()
                progress.step("Stopping", -1)
            }
            if (!stopped) {
                val total = DmgInstallJob.total
                progress.step(if (DmgInstallJob.phase == DmgInstaller.PHASE_VERIFY) "Checking the disk image" else "Unpacking $title",
                    if (total > 0) (DmgInstallJob.done * 100 / total).toInt().coerceIn(0, 100) else -1)
            }
            Thread.sleep(200)
        }
        return stopped
    }

    /** A folder of its own for the game: removing the game deletes all of it. Null when this very app lies there already. */
    fun homeFor(base: File, title: String, appName: String): File? {
        val name = title.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), " ").trim(' ', '.').ifEmpty { "Game" }
        for (n in 1..50) {
            val d = File(base, if (n == 1) name else "$name $n")
            if (File(d, appName).exists()) return null
            if (!d.exists() || d.isDirectory && d.list()?.isEmpty() == true) return d
        }
        return null
    }

    /** An installation the end of the app cut off: what it unpacked goes, unless only its last step was missing. */
    fun afterRestart(ctx: Context) {
        val installer = DmgInstallJob.installer(ctx)
        val p = installer.pending() ?: return
        if (StoragePaths.missingVolume(p.dest.path) != null) return
        val s = installer.readState()
        if (s.finished || s.cutStarted && !p.keepImage) {
            DmgInstallJob.start(ctx, p)
        } else {
            installer.abandon()
            p.dest.parentFile?.delete()
        }
    }

    fun words(t: DmgTrouble, message: String): String = when {
        "hashes their publisher signed" in message && "no checksum of its own" !in message ->
            "Some files were changed after the game's maker signed them: this is not the original. Get the disk image again from where you bought the game."
        t == DmgTrouble.DRIVE -> "The drive could not be read or written. Check its cable, and check the drive on a computer if it happens again."
        t == DmgTrouble.GONE -> "The disk image is not there any more. Was its drive disconnected?"
        t == DmgTrouble.REFUSED -> "Allulator may not read or write there. The drive may be connected for reading only."
        t == DmgTrouble.ROOM -> "There is no free space left where the game goes."
        t == DmgTrouble.FILE_TOO_LARGE -> "That drive can't hold files over 4 GB. Format it as exFAT, or choose another folder for games in Settings, under Storage."
        t == DmgTrouble.CUT_SHORT -> "This is not a disk image, or its end is missing. Copy it again."
        t == DmgTrouble.ENCRYPTED -> "This disk image is locked with a password. Those can't be opened."
        t == DmgTrouble.UNSUPPORTED -> "This kind of disk image can't be opened yet. Open it on a Mac and copy the .app to the phone instead."
        t == DmgTrouble.DAMAGED -> "The disk image is damaged. Copy it again."
        t == DmgTrouble.MEMORY -> "There was not enough memory to open the disk image. Close other apps and try again."
        else -> "The disk image could not be installed. Copy it again, or open it on a Mac and copy the .app to the phone."
    }
}
