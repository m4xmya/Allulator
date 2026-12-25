package dev.nxnative.android

import android.content.Context
import android.os.Environment
import com.allulator.core.PhoneSearch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/** "Ready-made shaders": what the game has, the files on the phone that fit it, and its own as a file for another phone. Nothing is downloaded. */
internal object NxReadyShaders {
    fun section(ctx: Context, key: String, g: Game) = SettingsSection(Topic.PERFORMANCE, "Shaders", listOf(
        Setting.Page("nx.shaders.ready", "Ready-made shaders", "Less stutter in new places", state(ctx, g).value) { sections(it, key) },
    ))

    // ---- What the game has ----

    private enum class State(val value: String, val title: String, val note: String) {
        ALL("All ready", "All shaders are ready", "The game has every shader that is known for it."),
        WHOLE("All ready", "All shaders are ready", "They are from an earlier version of Allulator, and none is missing."),
        OLDER("Most are ready", "Most shaders are ready", "They are from an earlier version of Allulator. What changed since is made while you play."),
        PLAYING("Made while playing", "Shaders are made while you play", "The game may stutter where it needs a new one. It gets better as you play."),
        NONE("None", "The game has no shaders yet", "It needs them before it can show anything."),
        UNPREPARED("None", "The game is not prepared yet", "Its shaders are made when it is prepared, or while you play."),
    }

    private fun state(ctx: Context, g: Game): State {
        val dir = File(g.packDir)
        return when {
            NxLibrary.pack(dir) == null -> State.UNPREPARED
            Pack.libraryProblem(dir, g.titleId) == null -> State.ALL
            NxLibrary.wholeOlder(dir, g.titleId) != null -> State.WHOLE
            Pack.playableLibrary(dir, g.titleId) != null || Pack.legacyLibrary(dir, g.titleId) != null -> State.OLDER
            Pack.shadersOnDemand(dir, g.titleId, Prefs.layerEnv(ctx, g.titleId)) -> State.PLAYING
            else -> State.NONE
        }
    }

    private fun sections(ctx: Context, key: String): List<SettingsSection> {
        val g = NxLibrary.of(ctx, key) ?: return emptyList()
        val state = state(ctx, g)
        val dump = File(g.gameDir)
        val now = mutableListOf<Setting>(Setting.Info("nx.shaders.now", state.title, state.note))
        val working = NxPrepare.running(ctx)?.takeIf { NxPrepare.isFor(it, g) }
        if (working != null) now += Setting.Info("nx.shaders.working", NxPrepare.workingText(working), "It goes on while you do something else.")
        else if (NxPrepare.waits(ctx, dump)) now += Setting.Info("nx.shaders.working", "Waiting to be prepared", "More about it is under Storage.")
        else if (NxPrepare.unfinished(dump, g.titleId) != null) now += Setting.Info("nx.shaders.working", "Preparing has stopped", "Go on with it under Storage.")
        else if (state != State.ALL && Pack.isDump(dump)) now += NxPrepareRows.prepare(
            key, "Make all shaders now", "On this phone, from the game itself",
            "It takes ${NxPrepareRows.time(g.titleId, true)} in the background, best on the charger. You can play meanwhile when the game is ready.", shaders = true,
        )
        val files = mutableListOf(NxPacks.importShadersRow(key, "Use a shader file"), NxPacks.importRow(key, "Use a prepared data file"))
        if (state != State.UNPREPARED) files += NxPacks.exportRow(key, "Share this game's prepared data and shaders")
        return listOf(
            SettingsSection(Topic.PERFORMANCE, "What the game has now", now),
            SettingsSection(Topic.PERFORMANCE, "Found on the phone", found(ctx, key, g, state)),
            SettingsSection(Topic.PERFORMANCE, "Files", files),
        )
    }

    // ---- What lies on the phone ----

    /** @param problem why it does not fit, null when it does. @param data prepared data, else a shader file alone. @param current its shaders are of this version */
    private class Hit(val file: File, val title: String, val problem: String?, val note: String, val data: Boolean, val current: Boolean = false)

    private fun found(ctx: Context, key: String, g: Game, state: State): List<Setting> {
        if (!NxLibrary.mayRead(ctx, Environment.getExternalStorageDirectory())) return listOf(Setting.Info("nx.shaders.none", "The phone was not searched", NxLibrary.NO_ACCESS))
        val fit = Fit(ctx, g, state)
        val r = NxSearch.find(ctx, "shaders of $key|${g.packDir}|$state", fit::look)
        val mine = r.hits.filter { it.title.equals(g.titleId, true) && it.file.exists() }.sortedWith(compareBy<Hit> { it.problem != null }.thenByDescending { it.file.lastModified() })
        val rows = mine.map { row(ctx, key, it) }.toMutableList()
        val others = r.hits.count { !it.title.equals(g.titleId, true) }
        if (others > 0) rows += Setting.Info("nx.shaders.others", "Files for other games", if (others == 1) "1 file with shaders on this phone is for another game." else "$others files with shaders on this phone are for other games.")
        NxSearch.cut("nx.shaders.cut", r, "use \"Use a shader file\" or \"Use a prepared data file\" below")?.let { rows += it }
        if (mine.isEmpty()) rows.add(0, Setting.Info("nx.shaders.none", "Nothing was found", "There is no file with shaders for ${g.name} on this phone or its memory card."))
        return rows
    }

    private fun row(ctx: Context, key: String, h: Hit): Setting {
        val f = h.file
        val what = "${if (h.data) "Prepared data with shaders" else "A shader file"} in ${NxSearch.where(ctx, f)}, ${SaveStore.size(if (f.isDirectory) StorageScan.size(f) else f.length())}"
        if (h.problem != null) return Setting.Info("nx.shaders.found." + f.path, f.name, "$what. ${h.problem}")
        return Setting.Task("nx.shaders.found." + f.path, f.name, "$what. ${h.note}") { c, _, p ->
            NxRows.alone(c, key) {
                p.step(if (h.data) "Checking the file" else "Importing the shaders", -1)
                if (!f.exists()) TaskResult.failed("It is not there any more.")
                else if (h.data) NxPacks.importData(c, key, f) { p.step(it, -1) } else NxPacks.importShaders(c, key, f)
            }
        }
    }

    /** The best prepared data for the game in a folder the person picked, or a shader file when only shaders are missing */
    fun take(ctx: Context, key: String, folder: File, progress: Progress): TaskResult {
        val g = NxLibrary.of(ctx, key) ?: return TaskResult.failed(NxPrepareRows.GONE)
        val dump = File(g.gameDir)
        if (NxPrepare.isFor(NxPrepare.running(ctx), g)) return TaskResult.failed("The game is being prepared. Pause that first.")
        val state = state(ctx, g)
        if (NxLibrary.plays(ctx, g) && (state == State.ALL || state == State.WHOLE)) return TaskResult.done("${g.name} is ready already. Nothing was changed.")
        progress.step("Looking in ${folder.name}", -1)
        val fit = Fit(ctx, g, state, codeAlone = true)
        val own = setOf(dump.path, g.packDir)
        val look = { f: File -> if (progress.cancelled() || f.path in own) null else fit.look(f) }
        val r = look(folder)?.let { PhoneSearch.Result(listOf(it), true) }
            ?: PhoneSearch.find(listOf(folder), enter = { it.path !in own && it.name !in GAME && !progress.cancelled() }, look = look)
        if (progress.cancelled()) return TaskResult.failed("Stopped. Nothing was changed.")
        val mine = r.hits.filter { it.title.equals(g.titleId, true) }
        val best = mine.filter { it.problem == null }.sortedWith(compareByDescending<Hit> { it.data }.thenByDescending { it.current }.thenByDescending { it.file.lastModified() }).firstOrNull()
        if (best != null) return if (best.data) NxPacks.importData(ctx, key, best.file) { progress.step(it, -1) } else {
            progress.step("Importing the shaders", -1)
            NxPacks.importShaders(ctx, key, best.file)
        }
        val near = mine.firstOrNull { it.data } ?: mine.firstOrNull()
        return TaskResult.failed(when {
            near != null -> "${near.file.name} is for ${g.name}, but it cannot be used. ${near.problem}"
            r.complete -> "There is no prepared data for ${g.name} in ${folder.name}."
            else -> "Nothing was found for ${g.name}, but ${folder.name} is too big to search all of it. Pick the folder inside it that has the prepared data."
        })
    }

    /** The insides of an unpacked game: many thousand files, and no prepared data */
    private val GAME = setOf("romfs", "exefs")

    /** Whether a file fits: read from its own header and lists, never told by its name */
    private class Fit(private val ctx: Context, private val g: Game, private val state: State, private val codeAlone: Boolean = false) {
        private val id = g.titleId
        private val dump = File(g.gameDir)
        private val prof = Profile.of(id)

        fun look(f: File): Hit? = try {
            when {
                f.isDirectory -> if (File(f, "pack.tsv").isFile) folder(f) else null
                f.name.endsWith(".lib", true) -> shaders(f)
                f.name.endsWith(".zip", true) -> zip(f)
                else -> null
            }
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            null
        }

        /** A shader library names its game, the version it was made for and the tables it was made from (ShaderLibs.importProblem, which the import asks again) */
        private fun shaders(f: File): Hit? {
            val h = ShaderLibs.header(f) ?: return null   // other programs have .lib files too
            if (h.game != id) return Hit(f, h.game, "", "", false)
            val problem = problem(h, f.length()) ?: if (state == State.UNPREPARED) "Prepare the game first. Then it can be used." else null
            return Hit(f, id, problem, note(h), false, h.vkChain == BuildConfig.NX_DMSH_VK_CHAIN)
        }

        private fun problem(h: ShaderLibs.Header, size: Long): String? {
            val current = h.vkChain == BuildConfig.NX_DMSH_VK_CHAIN
            return when {
                ShaderLibs.importProblem(h, size, id, BuildConfig.NX_DMSH_VK_CHAIN, BuildConfig.NX_DMSH_VK_ABI, BuildConfig.NX_DMSH_VK_ABI_COMPAT, prof?.shaderInputs) != null ->
                    if (h.entryCount == 0L || h.blobOff < 128 || ShaderLibs.tableProblem(h, size) != null) "It is empty, damaged or not copied completely." else "It was made for another version of Allulator."
                ShaderLibs.requiresPreparation(id) && (h.entryCount < (prof?.shaderTotal ?: 0) || h.abi != BuildConfig.NX_DMSH_VK_ABI || h.inputs != prof?.shaderInputs) -> "It does not hold all the shaders this game needs."
                state == State.ALL || state == State.WHOLE && !current -> "The game has all its shaders already."
                else -> null
            }
        }

        private fun note(h: ShaderLibs.Header) = if (h.vkChain == BuildConfig.NX_DMSH_VK_CHAIN) "It fits this version of the game and of Allulator" else "It fits, and the shaders that are new since then are made while you play"

        private fun folder(f: File): Hit? {
            val lib = Pack.libraryOf(f) ?: File(f, "shaders").listFiles().orEmpty().map { File(it, "dmsh_vk.lib") }.filter { it.isFile }.maxByOrNull { it.lastModified() }
            return data(f, PackZip.titleOf(f), Pack.read(f), lib?.let { ShaderLibs.header(it) }, lib?.length() ?: 0) { File(f, it).isFile }
        }

        /** The lists and the shader header are read out of the .zip; the rest stays packed until it is used */
        private fun zip(f: File): Hit? {
            val at = File(ctx.cacheDir, "look").apply { deleteRecursively(); mkdirs() }
            try {
                ZipFile(f).use { z ->
                    val top = try { PackZip.prefix(z) } catch (e: IOException) { return null }   // some other .zip
                    val libs = z.entries().asSequence().filter { it.name.startsWith(top + "shaders/v-") && it.name.endsWith("/dmsh_vk.lib") }.toList()
                    val lib = libs.firstOrNull { it.name == "${top}shaders/v-${BuildConfig.NX_DMSH_VK_CHAIN}/dmsh_vk.lib" } ?: libs.maxByOrNull { it.time }
                    copy(z.getInputStream(z.getEntry(top + "pack.tsv")), File(at, "pack.tsv"), 1L shl 24)
                    for (e in z.entries()) if (e.name.startsWith(top) && CODE.matches(e.name.substring(top.length))) File(at, e.name.substring(top.length)).createNewFile()   // Pack.read asks whether they are there
                    val head = lib?.let { e -> File(at, "head").also { copy(z.getInputStream(e), it, 128) } }
                    return data(f, PackZip.titleOf(at), Pack.read(at), head?.let { ShaderLibs.header(it) }, lib?.size ?: 0) { z.getEntry(top + it) != null }
                }
            } finally {
                at.deleteRecursively()
            }
        }

        private val CODE = Regex("[A-Za-z0-9_-]+\\.patched\\.bin")

        private fun copy(from: InputStream, to: File, most: Long) = from.use { i ->
            to.outputStream().use { o ->
                val b = ByteArray(1 shl 14)
                var left = most
                while (left > 0) {
                    val n = i.read(b, 0, minOf(b.size.toLong(), left).toInt())
                    if (n < 0) break
                    o.write(b, 0, n)
                    left -= n
                }
            }
        }

        /** The code in it must be of the very build of the game that is in the library (BuildCheck), and its shaders must fit as a shader file must */
        private fun data(f: File, title: String, p: Pack, h: ShaderLibs.Header?, size: Long, has: (String) -> Boolean): Hit? {
            if (title != id) return Hit(f, title, "", "", true)
            val problem = when {
                p.simulated || p.modules.any { !has("$it.android.key") } -> "It is not complete."
                !BuildCheck.build(p, dump).ok() -> "It was made for another version of the game."
                h == null -> if (codeAlone && state == State.UNPREPARED && !ShaderLibs.requiresPreparation(id)) null else "It holds no shaders that can be read."
                h.game != id -> "The shaders in it are for another game."
                else -> problem(h, size)
            }
            return Hit(f, id, problem, h?.let { note(it) }.orEmpty(), true, h?.vkChain == BuildConfig.NX_DMSH_VK_CHAIN)
        }
    }
}
