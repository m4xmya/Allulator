package com.K1rAQu.Machlator

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.Progress
import java.io.File

/** Recognises Mac apps (.app folders) and disk images (.dmg) in what was picked, and puts them into the library. */
internal object MacFinder {
    /** All of [find] together; a slow card or a folder with thousands of others in it gives what was found until then. */
    private const val FIND_MS = 1_600L
    private const val MAX_IMAGES = 12
    /** Between a disk image's path and an app inside it, in [Found.path]. */
    private const val INSIDE = "!/"

    private val TOOLS = listOf("crash", "report", "updat", "helper", "uninstall", "install", "setup", "diagnos", "config", "editor", "server", "benchmark")

    fun find(ctx: Context, picked: File): List<Found> {
        val until = System.currentTimeMillis() + FIND_MS
        appAround(picked)?.let { app -> return listOfNotNull(MacBundles.inspect(app)?.let { found(it, app) }) }
        if (picked.isFile) return if (isImage(picked)) image(ctx, picked, until) else emptyList()
        if (!picked.isDirectory) return emptyList()
        val apps = MacBundles.scan(picked) { System.currentTimeMillis() > until }.map { found(it, picked) }
        val images = picked.listFiles { f -> f.isFile && isImage(f) }.orEmpty().sortedBy { it.name.lowercase() }.take(MAX_IMAGES)
        return apps.sortedBy { it.rank } + images.flatMap { image(ctx, it, until) }
    }

    private fun isImage(f: File) = f.name.endsWith(".dmg", ignoreCase = true) && !f.name.startsWith(".")

    /** The .app that [f] is, or that it is the program or a folder of. Another file inside one (a Windows program in a wrapper) is not ours. */
    private fun appAround(f: File): File? {
        val app = generateSequence(f.absoluteFile) { it.parentFile }.firstOrNull { it.name.endsWith(".app", ignoreCase = true) } ?: return null
        if (!MacBundles.isAppDir(app)) return null
        val ours = f.isDirectory || f.name.equals("Info.plist", ignoreCase = true) ||
            f.parentFile?.name.equals("MacOS", ignoreCase = true) && !f.name.endsWith(".exe", ignoreCase = true)
        return app.takeIf { ours }
    }

    private fun found(b: MacBundle, under: File): Found {
        val inside = b.appDir.absolutePath.removePrefix(under.absolutePath).replace('\\', '/').trim('/')
        val problem = b.problem?.let { MacLaunch.plain(it) }
        val rank = inside.count { it == '/' } + (if (isTool(b.name) || isTool(b.appDir.name)) 10 else 0) + (if (problem != null) 20 else 0)
        // Where it lies tells two of them apart; a bundle picked itself needs no such line.
        val note = listOf(b.version.let { if (it.isEmpty()) "" else "Version $it" }, inside).filter { it.isNotEmpty() }.joinToString(" · ")
        return Found(EngineId.MACOS, b.appDir.absolutePath, b.name, note, rank, problem)
    }

    private fun isTool(name: String): Boolean = name.lowercase().let { n -> TOOLS.any { it in n } }

    /** What the image holds when it can be read in time; until then its own name stands for it. */
    private fun image(ctx: Context, dmg: File, until: Long): List<Found> {
        fun one(title: String, note: String = "", problem: String? = null, path: String = dmg.absolutePath, rank: Int = 0) =
            Found(EngineId.MACOS, path, title, note, rank + (if (problem != null) 20 else 0), problem)
        val name = title(dmg.name)
        val read = MacInstall.read(ctx, dmg, until - System.currentTimeMillis()) ?: return listOf(one(name, "Disk image · ${sizeText(dmg.length())}"))
        read.error?.let { return listOf(one(name, "Disk image", it)) }
        if (read.apps.isEmpty()) return listOf(one(name, "Disk image", "There is no Mac game in this disk image."))
        return read.apps.map { a ->
            one(a.name.dropLast(".app".length), "Disk image · ${sizeText(a.bytes)}", a.foreignCpu?.let { MacInstall.INTEL_ONLY },
                if (read.apps.size == 1) dmg.absolutePath else dmg.absolutePath + INSIDE + a.volumePath.trimStart('/'),
                if (isTool(a.name)) 10 else 0)
        }.sortedBy { it.rank }
    }

    /** "Some_Game-1.2.3-arm64.dmg" -> "Some Game". */
    fun title(file: String): String {
        val base = file.dropLast(".dmg".length).replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val cut = base.replace(Regex("(?i)[ -]+(v?\\d+([.]\\d+)+.*|(mac ?os|osx|arm64|apple ?silicon|universal|x86_64)\\b.*)$"), "").trim(' ', '-', '.')
        return cut.ifEmpty { base.ifEmpty { file } }
    }

    // ---- adding ----

    fun add(ctx: Context, found: Found, progress: Progress): AddResult {
        val picked = File(found.path)
        if (picked.isFile && isImage(picked)) return MacInstall.install(ctx, picked, null, progress)
        val at = found.path.lastIndexOf(".dmg$INSIDE", ignoreCase = true)
        if (at > 0 && !picked.exists()) {
            val dmg = File(found.path.substring(0, at + ".dmg".length))
            if (!dmg.isFile) return AddResult.failed("${dmg.name} is not there any more. Pick it again.")
            return MacInstall.install(ctx, dmg, found.path.substring(at + ".dmg$INSIDE".length), progress)
        }
        if (!picked.exists()) return AddResult.failed("${picked.name} is not there any more. Pick it again.")
        progress.step("Reading the game", -1)
        val b = picked.takeIf { MacBundles.isAppDir(it) }?.let { MacBundles.inspect(it) }
            ?: return AddResult.failed("${picked.name} is not a Mac app Allulator can read.")
        if (b.problem != null) return AddResult.failed(MacLaunch.plain(b.problem))
        if (progress.cancelled()) return AddResult.cancelled()
        val e = GameLibrary.add(ctx, b, beside = keep(ctx))
        MacPrefs.migrate(ctx, e)
        return AddResult.added(MacBridge.ref(ctx, e))
    }

    /**
     * The library's games that a new one with the same bundle id must not replace: those whose files are there, or on a drive that is
     * only not connected. One whose files are gone is the same game moved: the new place takes over its settings and saves.
     */
    fun keep(ctx: Context): List<File> = GameLibrary.load(ctx).filter { !it.isNet }.map { File(it.appDir) }
        .filter { it.isDirectory || StoragePaths.missingVolume(it.path) != null }
}
