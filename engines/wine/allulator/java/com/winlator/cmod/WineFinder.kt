package com.winlator.cmod

import android.content.Context
import android.util.Log
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.winlator.cmod.WineFiles.lower
import com.winlator.cmod.container.Container
import java.io.File

/** Finds Windows games in what the person picked. Looks at names and sizes, and at the first bytes of the programs it lists. */
internal class WineFinder(private val containers: List<Container>, private val maxMillis: Long = 1_800) {
    companion object {
        private const val TAG = "WineFinder"
        private const val MAX_DEPTH = 5
        private const val MAX_ENTRIES = 30_000
        private const val MAX_FOUND = 60
        private const val MAX_BESIDE = 6

        fun find(ctx: Context, picked: File): List<Found> = try {
            WineFinder(WineLibrary.containers(ctx)).find(picked)
        } catch (t: Throwable) {
            Log.w(TAG, "find", t)
            emptyList()
        }

        /** Never a game, wherever they lie. */
        private val NEVER = Regex(
            "^(unins|uninst)|uninstall|^(vc_?redist|vcredist|dxsetup|dxwebsetup|dotnet|ndp\\d|oalinst|openal|physx|xnafx|vulkanrt|vulkan-?runtime|" +
                "windowsdesktop-runtime|aspnetcore|gfwlive|webview2|microsoftedge|directx|ue\\d?prereq|ueprereq|prereq)|redist|" +
                "crash[ _-]?(report|handler|pad|dump|send|upload|server|monitor|client|catcher)|(bug|error|issue)[ _-]?report|" +
                "createdump|sentry|easyanticheat|^eac|^be(service|client)|battleye|start_protected_game|notification_helper|wow_helper|" +
                "subprocess|cefprocess|elevation|^(7z|7za|unrar|ffmpeg|ffprobe|python\\w*|node|curl|wget|quicksfv|touchup|cleanup|dowser|" +
                "steamcmd|steamservice|gameoverlayui|dxdiag|dosbox_debug)$|(helper|updater|webhelper)$",
        )
        private val INSTALLER = Regex("setup|install")
        private val LAUNCHER = Regex("launch|^start|^play$|^run$|boot")
        private val TOOL = Regex(
            "config|settings|options|benchmark|editor|dedicated|server$|modmanager|modloader|trainer|register|readme|viewer|converter|patch|" +
                "language|keygen|profiler|diagnos|toolkit|^tool|tool$|test$|debug$|^fix|fix$|redeem|activat",
        )
        private val SKIPPED_FOLDERS = setOf(
            "_commonredist", "commonredist", "_redist", "redist", "redistributable", "redistributables", "directx", "vcredist", "dotnet", "prerequisites",
            "prereqs", "__installer", "easyanticheat", "easyanticheat_eos", "battleye", "\$recycle.bin", "system volume information", "android", "__macosx",
            "crashreporter", "crashreportclient", "soundtrack", "internet explorer", "windows media player", "windows nt", "common files", "windowsapps",
            "windowspowershell", "lost.dir",
        )

        /** Plain files by their ending: asking the storage what each is takes most of the time. */
        private val DATA = setOf(
            "dll", "pak", "txt", "png", "jpg", "jpeg", "gif", "bmp", "ini", "cfg", "xml", "json", "ogg", "wav", "mp3", "mp4", "webm", "bik", "dds", "bin", "dat",
            "zip", "rar", "7z", "pdf", "html", "htm", "ico", "bank", "bundle", "assets", "ress", "resource", "lua", "js", "css", "ttf", "otf", "log", "url",
            "ucas", "utoc", "sig", "bdt", "bhd", "vpk", "bsa", "ba2", "esm", "esp", "pck", "win", "manifest", "pdb", "md", "lang", "loc", "wem", "bnk",
            "apk", "iso", "heic", "mkv", "avi", "mov", "srt", "docx", "xlsx", "pptx", "epub",
        )
        private val ONLY_PART = setOf("win64", "win32", "x64", "x86", "bin", "bin32", "bin64", "binaries", "shipping", "retail", "release", "game", "windows", "windowsnoeditor", "win", "pc", "app", "system")
        private val SAYS_NOTHING = Regex("^(game|setup|install|installer|launcher|start|play|run|main|app|application|client|boot|loader|autorun)$")
    }

    private class Dir(val file: File, val depth: Int, val broad: Boolean) {
        val programs = ArrayList<File>()
        val dirs = ArrayList<Dir>()
        val names = HashSet<String>()
        fun all(): List<Pair<File, Dir>> = programs.map { it to this } + dirs.flatMap(Dir::all)
    }

    /** One game: the programs that belong to it. [folder] is null for a program that lies alone among other things. */
    private class Group(val folder: File?, val programs: List<Pair<File, Dir>>)

    fun find(picked: File): List<Found> {
        if (!picked.canRead()) return emptyList()
        if (picked.isFile) return if (WineFiles.isProgram(picked)) listOf(ofFile(picked)) else emptyList()
        val out = ArrayList<Found>()
        for (g in groups(scan(picked) ?: return emptyList())) {
            if (out.size >= MAX_FOUND) break
            out += listed(g, picked)
        }
        return out.sortedBy { it.rank }
    }

    /** False when [folder] holds a second game, of any engine, or a loose collection of programs. For the question what may be deleted. */
    fun isOneGame(folder: File): Boolean {
        val top = scan(folder) ?: return false
        if (others) return false
        fun own(d: Dir): Boolean = lower(d.file.name) !in ONLY_PART && d.programs.any { isMain(it) && score(it, d, d.file) >= 40 } || d.dirs.any(::own)
        if (top.dirs.any(::own)) return false
        val main = top.programs.filter(::isMain)
        return main.size < 3 || main.any { score(it, top, folder) >= 25 }
    }

    private fun ofFile(file: File): Found {
        val folder = WineFiles.gameFolder(file, containers)?.takeIf { !WineFiles.isBroad(it, containers) }
        val all = folder?.let(::scan)?.let(::groups).orEmpty().flatMap { listed(it, folder!!, check = false) }
        val title = all.firstOrNull { File(it.path) == file }?.title ?: titleOf(folder, file)
        return Found(EngineId.WINDOWS, file.absolutePath, title, if (isInstaller(file)) "Installer" else "", 0, WineFiles.problem(file))
    }

    // ---- looking ----

    /** The last [scan] met a folder of another engine's game. */
    private var others = false

    private fun scan(root: File): Dir? {
        val end = System.nanoTime() + maxMillis * 1_000_000
        var entries = 0
        others = false
        val top = Dir(root, 0, WineFiles.isBroad(root, containers))
        val queue = ArrayDeque(listOf(top))
        while (queue.isNotEmpty() && entries < MAX_ENTRIES && System.nanoTime() < end) {
            val dir = queue.removeFirst()
            val files = dir.file.listFiles() ?: continue
            files.mapTo(dir.names) { lower(it.name) }
            if (isOther(dir)) {
                others = true
                if (dir === top) return null
                continue
            }
            for (f in files.sortedBy { lower(it.name) }) {
                if (++entries > MAX_ENTRIES) break
                val ext = lower(f.extension)
                if (ext in WineFiles.PROGRAMS && f.isFile) {
                    if (!isNever(f, dir.file)) dir.programs += f
                } else if (ext !in DATA && dir.depth < MAX_DEPTH && enters(f) && f.isDirectory) {
                    // among many games only the folder's own name tells what it is; inside a game nothing is broad
                    val sub = Dir(f, dir.depth + 1, dir.broad && WineFiles.isBroad(f, containers))
                    dir.dirs += sub
                    queue += sub
                }
            }
        }
        return top
    }

    private fun enters(f: File): Boolean {
        val name = lower(f.name)
        if (name.endsWith(".app")) others = true
        return !name.startsWith(".") && name !in SKIPPED_FOLDERS && !name.endsWith(".app") && !(name == "windows" && File(f, "system32").isDirectory)
    }

    /** A folder that another engine knows: a Switch 2 or PS4 dump, or one with a Mac program. */
    private fun isOther(dir: Dir): Boolean {
        val n = dir.names
        if ("sce_sys" in n || "eboot.bin" in n || "exefs" in n || "romfs" in n) return true
        if (dir.broad) return false
        if (n.any { it.endsWith(".app") && File(dir.file.listFiles().orEmpty().first { f -> lower(f.name) == it }, "Contents").isDirectory }) return true
        if (n.any { it.endsWith(".nup") || it.endsWith(".nca") || it.endsWith(".nsp") || it.endsWith(".xci") }) return true
        fun hasCode(d: File) = File(d, "exefs").isDirectory || File(d, "romfs").isDirectory
        return listOf("base", "updates", "update").any { part ->
            part in n && File(dir.file, part).let { b -> hasCode(b) || b.listFiles().orEmpty().take(20).any(::hasCode) }
        }
    }

    private fun isNever(program: File, dir: File): Boolean {
        val name = lower(program.nameWithoutExtension)
        if (!NEVER.containsMatchIn(name)) return false
        if (name.startsWith("unins")) return true
        val own = WineNames.plain(WineNames.clean(dir.name))   // a game that is called like a helper
        return own.length < 4 || !WineNames.plain(name).contains(own)
    }

    private fun isInstaller(f: File) = lower(f.extension) == "msi" || INSTALLER.containsMatchIn(lower(f.nameWithoutExtension))
    private fun isMain(f: File) = lower(f.nameWithoutExtension).let { !INSTALLER.containsMatchIn(it) && !LAUNCHER.containsMatchIn(it) && !TOOL.containsMatchIn(it) }

    // ---- which programs are one game ----

    private fun groups(dir: Dir): List<Group> {
        if (!dir.broad && (dir.programs.any(::isMain) || holdsParts(dir))) return listOf(Group(dir.file, dir.all()))
        val below = dir.dirs.flatMap(::groups)
        if (dir.programs.isEmpty()) return below
        if (dir.broad) return dir.programs.map { Group(null, listOf(it to dir)) } + below
        return if (below.size <= 1) listOf(Group(dir.file, dir.all())) else below + Group(dir.file, dir.programs.map { it to dir })
    }

    /** Its programs are in Binaries/Win64, bin, Game and the like, or it is laid out as Unreal does. */
    private fun holdsParts(dir: Dir): Boolean =
        dir.dirs.any { lower(it.file.name) in ONLY_PART && (it.programs.isNotEmpty() || holdsParts(it)) } ||
            ("engine" in dir.names && dir.dirs.any { d -> d.dirs.any { lower(it.file.name) == "binaries" } })

    private fun listed(group: Group, picked: File, check: Boolean = true): List<Found> {
        val exes = group.programs.filter { lower(it.first.extension) == "exe" }
        val all = exes.ifEmpty { group.programs }.sortedWith(
            compareByDescending<Pair<File, Dir>> { score(it.first, it.second, group.folder) }.thenBy { it.first.path.length }.thenBy { it.first.path },
        )
        val title = titleOf(group.folder, all.firstOrNull()?.first ?: return emptyList())
        return all.take(1 + MAX_BESIDE).mapIndexed { i, (f, _) ->
            val own = WineNames.clean(f.nameWithoutExtension)
            val name = if (i == 0) title else if (WineNames.plain(own) == WineNames.plain(title)) "$title (${f.name})" else "$title - $own"
            val place = f.parentFile?.let { WineFiles.unix(it).removePrefix(WineFiles.unix(picked)).trim('/') }.orEmpty()
            val note = listOfNotNull("Installer".takeIf { isInstaller(f) }, place.ifEmpty { null }).joinToString(" · ")
            val rank = if (i > 0) 10 + i else if (lower(f.extension) == "bat") 5 else 0
            Found(EngineId.WINDOWS, f.absolutePath, name, note, rank, if (check) WineFiles.problem(f) else null)
        }
    }

    private fun titleOf(folder: File?, program: File): String {
        val own = WineNames.clean(program.nameWithoutExtension)
        if (isInstaller(program) && own.isNotEmpty() && !SAYS_NOTHING.matches(lower(own))) return own   // it lies where it was downloaded to
        val named = (folder ?: program.parentFile.takeIf { SAYS_NOTHING.matches(lower(own)) })?.let { named(it) }
        return named?.let { WineNames.clean(it.name) }?.ifEmpty { null } ?: own.ifEmpty { program.nameWithoutExtension }
    }

    /** The nearest folder from [dir] up whose name says something, or null. */
    private fun named(dir: File): File? = WineFiles.gameFolder(File(dir, "x"), containers, forName = true)?.takeIf { !WineFiles.isBroad(it, containers) }

    /** How likely [f] is the game itself among the programs of its [folder]. */
    private fun score(f: File, dir: Dir, folder: File?): Int {
        val raw = lower(f.nameWithoutExtension)
        val exe = WineNames.plain(raw.replace(Regex("-?(win64|win32)-?(shipping)?$"), "").replace(Regex("[_-]?(x64|x86)$"), ""))
        val title = folder?.let { named(it)?.name }?.let(WineNames::clean).orEmpty()
        val name = WineNames.plain(title)
        val words = lower(title).split(' ', '-').filter(String::isNotEmpty)
        val initials = words.joinToString("") { w -> if (w.all(Char::isDigit)) w else w.take(1) }
        var s = when {
            exe.isEmpty() || name.isEmpty() -> 0
            exe == name -> 60
            exe.length >= 3 && name.contains(exe) || name.length >= 3 && exe.contains(name) -> 45
            initials.length >= 2 && exe.startsWith(initials) -> 30
            words.any { it.length >= 4 && exe.contains(WineNames.plain(it)) } -> 25
            else -> 0
        }
        s += when (f.length()) {
            in 50L * MB..Long.MAX_VALUE -> 18
            in 10L * MB..50L * MB -> 14
            in 2L * MB..10L * MB -> 10
            in MB / 2..2L * MB -> 5
            in 0..60_000 -> -8
            else -> 0
        }
        if ("${raw}_data" in dir.names) s += 40        // Unity
        if ("$raw.pck" in dir.names) s += 30           // Godot
        if ("data.win" in dir.names) s += 10           // GameMaker
        var d: File? = f.parentFile
        while (d != null && folder != null && d != folder) {
            s -= if (lower(d.name) in ONLY_PART) 1 else 6
            d = d.parentFile
        }
        fun marked(word: Regex) = word.containsMatchIn(raw) && !word.containsMatchIn(lower(title))
        if (marked(INSTALLER)) s -= 80
        if (marked(LAUNCHER)) s -= 45
        if (marked(TOOL)) s -= 70
        return s
    }

    private val MB = 1L shl 20
}
