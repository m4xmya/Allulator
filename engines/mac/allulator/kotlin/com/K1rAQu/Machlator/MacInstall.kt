package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Progress
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Installs a game from a disk image. The image is always kept: using it up cannot be taken back.
 *
 * [DmgInstallJob] unpacks on a thread of its own and [InstallService] keeps the process alive for it. "add" waits for a short while, enough for
 * a small game, and then answers with a game that is still being installed. From there on the job is alone: the library shows how far it is,
 * and what goes wrong is told by a notification and by [MacBridge.ended].
 */
internal object MacInstall {
    const val INTEL_ONLY = "This version is only for older Macs with Intel processors. A version for Apple silicon is needed."
    /** Left free beside the game, for its saves and shaders. */
    private const val SPARE = 256L shl 20
    const val INSTALLING = "Installing"
    /** Before the title, in the key of a game that is being installed. */
    private const val KEY = "installing:"
    /** How long "add" waits for the whole installation. */
    @Volatile internal var waitMs = 3_000L

    /** @param alone nobody waits for its result */
    class Job(val plan: DmgInstaller.Plan, val made: Boolean, var alone: Boolean) {
        val title = plan.dest.name.removeSuffix(".app")
        val key = KEY + title
        @Volatile var stopping = false
        val done = CountDownLatch(1)
        var result: AddResult? = null

        /** What it does now, and how far it is (-1: not known). */
        fun state(): Pair<String, Int> = when {
            stopping -> "Stopping" to -1
            !plan.keepImage && DmgInstallJob.phase == DmgInstaller.PHASE_VERIFY -> "Checking the disk image" to percent()
            else -> INSTALLING to percent()
        }

        private fun percent(): Int = DmgInstallJob.total.let { if (it > 0) (DmgInstallJob.done * 100 / it).toInt().coerceIn(0, 100) else -1 }
    }

    /** The one installation at work. */
    @Volatile var job: Job? = null
        private set
    /** The key the last one had while it was at work, and the game's own: a screen may still show the first. */
    @Volatile private var last: Pair<String, String>? = null

    fun at(key: String): Job? = job?.takeIf { it.key == key }
    fun keyOf(shown: String): String = last?.takeIf { it.first == shown }?.second ?: shown

    /** The game as the library shows it meanwhile. */
    fun ref(job: Job): GameRef {
        val (what, percent) = job.state()
        return GameRef(EngineId.MACOS, job.key, job.title, job.plan.dest.parent ?: "", 0L, GameStatus.BUSY, null, if (percent < 0) what else "$what $percent%")
    }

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
        if (job != null || DmgInstallJob.running) return AddResult.failed("Another game is being installed. Wait until it is done, then try again.")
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
        val home = homeFor(ctx, base, title, app.name)
            ?: return AddResult.failed("$title is already in ${base.path}. Pick that folder to add it, or remove it first.")
        val free = DmgInstallUi.freeBytes(base)
        if (free < app.bytes + SPARE) {
            return AddResult.failed("There is not enough free space. The game needs ${sizeText(app.bytes + SPARE)}, and ${sizeText(free)} is free.")
        }

        val installer = DmgInstallJob.installer(ctx)
        installer.abandon()  // one that was cut off on a drive that is gone; everything else was tidied up at the start of the app
        val made = !home.exists()
        home.mkdirs()
        fun undo() { if (made) tidy(home) }
        val plan = try {
            installer.plan(dmg, app.volumePath, home, keepImage = true)
        } catch (e: Exception) {
            DmgLog.failed(ctx, "planning", e, dmg)
            undo()
            return AddResult.failed(words(DmgTrouble.of(e), e.message ?: ""))
        }
        if (progress.cancelled()) { undo(); return AddResult.cancelled() }
        return follow(begin(ctx, Job(plan, made, alone = false)), progress)
    }

    private fun begin(ctx: Context, job: Job): Job {
        val app = ctx.applicationContext
        this.job = job
        DmgInstallJob.start(app, job.plan)
        InstallService.start(app)
        thread(name = "mac-install") {
            while (DmgInstallJob.running) {
                // Asked again: a stop that comes before the work has begun would be forgotten.
                if (job.stopping) DmgInstallJob.requestPause()
                Thread.sleep(100)
            }
            val result = try {
                settle(app, job)
            } catch (e: Exception) {
                StoreLog.i("MLR_STORE", "end of the installation of ${job.title}: $e")
                AddResult.failed("The game could not be installed.")
            }
            if (synchronized(job) { job.result = result; job.alone }) tell(app, job.title, result)
            this.job = null
            job.done.countDown()
        }
        return job
    }

    /** Shows [job] until it ends or has taken [waitMs]. */
    private fun follow(job: Job, progress: Progress): AddResult {
        val until = System.currentTimeMillis() + waitMs
        do {
            if (!job.stopping && progress.cancelled()) stop(job)
            val (what, percent) = job.state()
            progress.step(if (what == INSTALLING) "$what ${job.title}" else what, percent)
            // From here on nobody waits for the answer: the thread that ends it tells the person.
            if (!job.stopping && System.currentTimeMillis() >= until && synchronized(job) { (job.result == null).also { if (it) job.alone = true } })
                return AddResult.added(ref(job))
        } while (!job.done.await(100, TimeUnit.MILLISECONDS))
        return job.result!!
    }

    fun stop(job: Job) {
        job.stopping = true
        DmgInstallJob.requestPause()
    }

    /** After the work: the game is in the library, or nothing of it is left. */
    private fun settle(ctx: Context, job: Job): AddResult {
        val dest = job.plan.dest
        val error = DmgInstallJob.error
        val done = DmgInstallJob.finished == dest
        DmgInstallJob.error = null
        DmgInstallJob.finished = null
        DmgInstallJob.notice = null
        fun tidy() { if (job.made) dest.parentFile?.let(::tidy) }
        if (!done) {
            DmgInstallJob.installer(ctx).abandon()
            tidy()
            return if (job.stopping && error == null) AddResult.cancelled()
                else AddResult.failed((error ?: "").substringAfter("\n\n", error ?: "").let { words(DmgTrouble.of(it), it) })
        }
        val e = GameLibrary.load(ctx).firstOrNull { File(it.appDir).absolutePath == dest.absolutePath }
        if (e == null || job.stopping) {  // stopped in its last moment: the person does not want it
            e?.let { GameLibrary.remove(ctx, it.id, deleteData = false) }
            GameRemoval.deleteTree(dest)
            tidy()
            return if (job.stopping) AddResult.cancelled() else AddResult.failed("The game was unpacked, but it can't be read. The disk image may be damaged.")
        }
        last = job.key to e.id
        MacPrefs.migrate(ctx, e)
        val ref = MacBridge.ref(ctx, e)
        dest.parentFile?.takeIf { it.name == GameFolders.GAME }?.parentFile?.let { GameFolders.settle(ctx, MacBridge, ref, it) }
        return AddResult.added(ref)
    }

    private fun tell(ctx: Context, title: String, result: AddResult) {
        val error = result.error
        if (error != null) {
            MacPrefs.setInstallFailure(ctx, title, error)
            InstallService.say(ctx, "$title could not be installed", error)
        } else if (result.game != null) InstallService.say(ctx, "$title is installed", "It is in your library.")
    }

    /** The place of the game in a folder of its own ([GameFolders]). Null when this very app lies there already. */
    fun homeFor(ctx: Context, base: File, title: String, appName: String): File? {
        val d = File(base, GameFolders.safe(title))
        if (File(d, appName).exists() || File(d, "${GameFolders.GAME}/$appName").exists()) return null
        return try { File(GameFolders.make(ctx, EngineId.MACOS, title, emptyList(), base), GameFolders.GAME) } catch (e: java.io.IOException) { null }
    }

    /** Each goes only when it is empty: saves of an earlier time stay. */
    private fun tidy(home: File) { home.delete(); home.parentFile?.let { GameFolders.unmake(it) } }

    /** An installation that the end of the app cut off goes on where it was. One that had not unpacked anything yet is taken back. */
    fun afterRestart(ctx: Context) {
        if (job != null || DmgInstallJob.running) return
        val installer = DmgInstallJob.installer(ctx)
        val p = installer.pending() ?: return
        if (StoragePaths.missingVolume(p.dest.path) != null) return
        val s = installer.readState()
        val begun = s.finished || s.cutStarted && !p.keepImage || s.watermark != Long.MAX_VALUE
        when {
            begun && (s.finished || p.image.isFile) -> begin(ctx, Job(p, made = true, alone = true))
            begun && StoragePaths.missingVolume(p.image.path) != null -> Unit  // the drive with the image is only not connected: the next start looks again
            else -> {
                installer.abandon()
                p.dest.parentFile?.let(::tidy)
                MacPrefs.setInstallFailure(ctx, p.dest.name.removeSuffix(".app"),
                    if (p.image.isFile) "The installation was cut off at its start. Add the disk image again." else words(DmgTrouble.GONE, ""))
            }
        }
    }

    fun words(t: DmgTrouble, message: String): String = when {
        "hashes their publisher signed" in message && "no checksum of its own" !in message ->
            "Some files are not the ones the game's maker signed: the disk image was changed, or it is damaged. Get it again from where you bought the game. If you trust it as it is, " +
                "turn on \"Install even if files differ from the signature\" in Settings, under Storage."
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
