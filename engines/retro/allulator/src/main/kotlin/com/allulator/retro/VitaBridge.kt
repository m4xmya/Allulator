package com.allulator.retro

import android.content.Context
import com.allulator.core.AddResult
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import java.io.File

/**
 * The PS Vita's games. They are installed, as on the console: adding one copies it into the console's own folders, and what was picked is
 * not needed any more. The game of the library is then its program there.
 */
internal class VitaBridge : ConsoleBridge(Console.VITA) {
    // ---- the library ----

    override fun find(ctx: Context, picked: File): List<Found> = super.find(ctx, picked).map { f ->
        val all = VitaFiles.of(File(f.path))
        val main = all.firstOrNull() ?: return@map f
        val also = all.drop(1).map { it.kind }.toSet()
        val note = listOf(main.id, sizeText(all.sumOf { it.size }), what(main.kind), if (VitaContent.Kind.UPDATE in also) "with its update" else "", if (VitaContent.Kind.EXTRA in also) "with extra content" else "")
        val problem = problem(ctx, all)
        Found(f.engine, f.path, f.title, note.filter { it.isNotEmpty() }.joinToString(), if (problem == null) f.rank else 20, problem)
    }

    private fun what(kind: VitaContent.Kind) = when (kind) { VitaContent.Kind.GAME -> ""; VitaContent.Kind.UPDATE -> "an update"; VitaContent.Kind.EXTRA -> "extra content" }

    private fun problem(ctx: Context, all: List<VitaContent>): String? = all.firstNotNullOfOrNull { it.problem }
        ?: all.firstOrNull { c -> c.kind != VitaContent.Kind.GAME && all.none { it.kind == VitaContent.Kind.GAME && it.id == c.id } && !program(ctx, c.id).isFile }
            ?.let { "This is ${what(it.kind)} for a game that is not here yet. Add the game first." }

    override fun add(ctx: Context, found: Found, progress: Progress): AddResult = try { install(ctx, File(found.path), progress) } catch (e: Exception) {
        note("adding ${found.path}: $e")
        AddResult.failed("The game could not be added. Check that its files can be read and try again.")
    }

    /** The console wants its games installed: the file that was picked is what goes into the game's folder. An update of a game that is here goes along with it ([install]). */
    override fun filesOf(ctx: Context, found: Found): List<File> {
        val from = File(found.path)
        val all = VitaFiles.of(from)
        return if (all.isEmpty() || Library.all(ctx).any { g -> g.console == console && all.any { it.id == g.serial } }) emptyList() else listOf(from)
    }
    override fun filesOf(ctx: Context, game: GameRef): List<File> = emptyList()

    /** The file of an update or of extra content goes to the game it is for. */
    private fun keep(ctx: Context, from: File, game: String) {
        val dir = GameFolders.of(ctx, Home.uid(game), GameFolders.GAME) ?: return
        if (from.absoluteFile.toPath().startsWith(dir.absoluteFile.toPath()) || File(dir, from.name).exists()) return
        runCatching { GameFolders.move(from, File(dir, from.name)) }.onFailure { note("$from stays where it is: $it") }
    }

    private fun full(dir: File) = !dir.list().isNullOrEmpty()

    private fun install(ctx: Context, from: File, progress: Progress): AddResult {
        val all = VitaFiles.of(from)
        val main = all.firstOrNull() ?: return AddResult.failed("${from.name} could not be read. The file may be damaged.")
        problem(ctx, all)?.let { return AddResult.failed(it) }
        if (RetroEnd.running(ctx)) return AddResult.failed("Quit the running game first.")
        val need = all.sumOf { it.size } + SPARE
        val free = Dirs.root(ctx).apply { mkdirs() }.usableSpace
        if (free < need) return AddResult.failed("There is not enough free space: it needs ${sizeText(need)}, and ${sizeText(free)} are free.")
        putBack(ctx)
        // The core leaves alone what is there. Homebrew often changes without a new version, so the program counts too
        for (c in all) folder(ctx, c).takeIf { c.kind != VitaContent.Kind.EXTRA && it.isDirectory && (VitaFiles.about(it)["APP_VER"].orEmpty() != c.version || VitaFiles.program(it) != c.program) }?.let {
            val to = File(Dirs.vitaReplaced(ctx), "${it.parentFile!!.name}/${c.id}")
            to.parentFile!!.mkdirs()
            if (!it.renameTo(to)) return AddResult.failed("The version that is here already could not be replaced. Restart the phone and try again.")
        }
        val new = all.filter { !folder(ctx, it).isDirectory }
        val answer = VitaTool.run(ctx, VitaTool.GAME, from, "Installing ${main.title.ifEmpty { main.id }}", progress)
        if (answer.isNullOrEmpty() || !program(ctx, main.id).isFile) {
            // Half of a game is none
            for (c in new) if (c.kind != VitaContent.Kind.EXTRA) folder(ctx, c).deleteRecursively()
            putBack(ctx)
            return if (progress.cancelled()) AddResult.cancelled() else AddResult.failed("${main.title.ifEmpty { from.name }} could not be installed. The file may be damaged, or it is a kind that the PS Vita engine can't read.")
        }
        done(ctx)
        val game = list(ctx, main.id)
        keep(ctx, from, game.id)
        return AddResult.added(ref(ctx, game))
    }

    /** What a new version takes the place of is kept until that one is complete. One that broke off, even with the app, gives it back. */
    private fun putBack(ctx: Context) {
        Dirs.vitaReplaced(ctx, true).deleteRecursively()
        for (old in Dirs.vitaReplaced(ctx).listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }) {
            val place = File(Dirs.vitaDrives(ctx), "ux0/${old.parentFile!!.name}/${old.name}")
            place.deleteRecursively()
            place.parentFile!!.mkdirs()
            if (!old.renameTo(place)) note("could not put back $place")
        }
    }

    /** Renamed first, so that a half deleted one is never put back. */
    private fun done(ctx: Context) {
        val old = Dirs.vitaReplaced(ctx, true)
        old.deleteRecursively()
        if (Dirs.vitaReplaced(ctx).renameTo(old)) old.deleteRecursively()
    }

    private fun folder(ctx: Context, c: VitaContent) = File(Dirs.vitaDrives(ctx), "ux0/${when (c.kind) { VitaContent.Kind.GAME -> "app"; VitaContent.Kind.UPDATE -> "patch"; VitaContent.Kind.EXTRA -> "addcont" }}/${c.id}")
    private fun program(ctx: Context, id: String) = File(Dirs.vitaApps(ctx), "$id/eboot.bin")

    /** Puts the installed game [id] into the library, or what is new about it. */
    private fun list(ctx: Context, id: String): Game {
        val app = File(Dirs.vitaApps(ctx), id)
        val title = VitaFiles.about(app)["TITLE"].orEmpty().replace(Regex("\\s+"), " ").trim().ifEmpty { id }
        val key = "${console.key}-$id"
        val game = Game(key, console, program(ctx, id).path, title, id, Library.find(ctx, key)?.name.orEmpty())
        runCatching { Dirs.icon(ctx, key).writeSafely(File(app, "sce_sys/icon0.png").readBytes()) }
        Library.put(ctx, game)
        return game
    }

    /** Everything that is installed for it but its saves. */
    private fun installed(ctx: Context, id: String) = listOf("app", "patch", "addcont").map { File(Dirs.vitaDrives(ctx), "ux0/$it/$id") }.filter { it.isDirectory }
    private fun size(files: List<File>) = sizeText(files.sumOf { f -> f.walkTopDown().filter { it.isFile }.sumOf { it.length() } })

    override fun removableFiles(ctx: Context, game: GameRef): String? =
        Library.find(ctx, game.key)?.let { installed(ctx, it.serial) }?.takeIf { it.isNotEmpty() }?.let { "The installed game with its updates and extra content, ${size(it)}. Its saves stay." }

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? {
        val g = Library.find(ctx, game.key) ?: return null
        if (RetroEnd.running(ctx) && Starts.last(ctx) == g.id) return "This game is running. Quit it first, then remove it."
        Library.remove(ctx, g.id)
        Dirs.icon(ctx, g.id).delete()
        if (!deleteFiles) return null
        Values.forget(ctx, g.id)
        Starts.forget(ctx, g.id)
        Dirs.vitaCheats(ctx, g.serial).delete()
        return if (installed(ctx, g.serial).count { !it.deleteRecursively() } == 0) null else "The game was removed, but some of its files could not be deleted. Restart the phone and add it again to try once more."
    }

    override fun missing(ctx: Context, g: Game): String? = if (File(g.path).isFile) null else "The installed files of this game are gone. Add the game again."

    // ---- a start ----

    override fun before(ctx: Context, g: Game): Launch.Blocked? {
        missing(ctx, g)?.let { return Launch.Blocked(it) }
        // Homebrew brings what it needs along
        if (g.serial.startsWith("PCS") && !VitaSystem.complete(ctx)) return Launch.Blocked("PS Vita games need the console's own system files. Allulator needs two of them, the system and its fonts: files that end with .PUP.", addSystem())
        return null
    }

    // ---- settings ----

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> {
        val g = Library.find(ctx, game.key) ?: return emptyList()
        val v = Values(ctx, console, g.id)
        val r = Rows(ctx, v)
        return sections(r, driver = true) + listOf(
            SettingsSection(Topic.SAVES, "Saves", Saves(ctx, g).rows()),
            SettingsSection(Topic.SYSTEM, "Cheats", r.cheats()),
            SettingsSection(Topic.PICTURE, "Textures", textures(ctx, g)),
            SettingsSection(Topic.STORAGE, "Files", listOf(
                more(g),
                Setting.Task("vita_licence", "Add a licence file", "For games that ask for one: work.bin, or a file that ends with .rif", pick = FilePick("Pick the licence", false, listOf(".rif", ".bin"))) { c, input, p ->
                    val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
                    if (VitaTool.run(c, VitaTool.LICENCE, from, "Adding the licence", p).isNullOrEmpty()) TaskResult.failed("This file is not a licence that can be used.") else TaskResult.done("Added")
                },
                Setting.Info("file", "Installed", "${g.serial}, ${size(installed(ctx, g.serial))}"),
            )),
            SettingsSection(Topic.ADVANCED, "Everything", listOf(everything(r)) + listOfNotNull(reset(v))),
        ).filter { it.items.isNotEmpty() }
    }

    private fun more(g: Game) = Setting.Task("vita_more", "Add an update or extra content", "",
        pick = FilePick("Pick the file", false, listOf(".vpk", ".zip"))) { c, input, p ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        val all = VitaFiles.of(from)
        if (all.isNotEmpty() && all.none { it.id == g.serial }) return@Task TaskResult.failed("This is for another game: ${all[0].title.ifEmpty { all[0].id }}.")
        install(c, from, p).let { if (it.error != null) TaskResult.failed(it.error!!) else if (it.cancelled) TaskResult.failed("Cancelled") else TaskResult.done("Added") }
    }

    /** Textures of the person's own, and the game's, as files. The switches for both are with the graphics settings. */
    private fun textures(ctx: Context, g: Game): List<Setting> {
        val out = Dirs.vitaTextures(ctx, "export", g.serial)
        val own = Dirs.vitaTextures(ctx, "import", g.serial)
        return listOfNotNull(
            Setting.Task("vita_textures_in", "Add your own textures", "Turn on Your own textures too.", if (full(own)) size(listOf(own)) else "", pick = FilePick("Pick the folder with the textures", true)) { _, input, p ->
                copy(input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a folder."), own, "Copying the textures", p, "Added") },
            if (!full(own)) null else Setting.Task("vita_textures_delete", "Delete your own textures", "", danger = true, confirm = "Delete the textures that were brought in for this game? The folder you picked stays.") { _, _, _ ->
                if (own.deleteRecursively()) TaskResult.done("Deleted") else TaskResult.failed("Some could not be deleted.") },
            if (out.list().isNullOrEmpty()) null else Setting.Task("vita_textures_out", "Save the game's textures", "What was kept while Export Textures was on.", size(listOf(out)), pick = FilePick("Pick a folder for them", true)) { _, input, p ->
                copy(out, File(input.path ?: return@Task TaskResult.failed("Pick a folder."), "${g.serial} textures"), "Copying the textures", p, "Saved as ${g.serial} textures") },
        )
    }

    private fun copy(from: File, to: File, say: String, p: Progress, done: String): TaskResult = runCatching {
        val files = from.walkTopDown().filter { it.isFile }.toList()
        for ((i, f) in files.withIndex()) {
            if (p.cancelled()) return TaskResult.failed("Cancelled")
            p.step(say, i * 100 / files.size)
            f.copyTo(File(to, f.relativeTo(from).path), overwrite = true)
        }
        if (files.isEmpty()) TaskResult.failed("There are no files in this folder.") else TaskResult.done(done)
    }.getOrElse { note("copy to $to: $it"); TaskResult.failed("Not everything could be copied. Is there free space?") }

    override fun own(ctx: Context): List<Setting> = VitaSystem.parts(ctx).map { (name, there) -> Setting.Info("vita_$name", name, if (there) "Installed" else "Not there yet") } + listOfNotNull(
        addSystem(),
        if (VitaSystem.parts(ctx).none { it.second }) null else Setting.Task("vita_system_delete", "Delete the system files", "", danger = true, confirm = "Delete the PS Vita's system files from Allulator? Your games and saves stay, but games need these files.") { c, _, _ ->
            if (RetroEnd.running(c)) TaskResult.failed("Quit the running game first.")
            else if (listOf("vs0", "sa0", "pd0").count { !File(Dirs.vitaDrives(c), it).deleteRecursively() } == 0) TaskResult.done("Deleted") else TaskResult.failed("Some files could not be deleted.") },
        picture("front"), picture("back"),
        unlisted(ctx).takeIf { it.isNotEmpty() }?.let { Setting.Page("vita_unlisted", "Installed, but not in the library", "", "${it.size}") { c -> unlisted(c).map { id -> kept(c, id) } } },
    )

    private fun addSystem(): Setting.Task = Setting.Task("vita_system", "Add the system files", "PS Vita games need the system and the fonts of the console: PSVUPDAT.PUP and PSP2UPDAT.PUP. Add one after the other.",
        pick = FilePick("Pick a file that ends with .PUP", false, listOf(".pup"))) { ctx, input, progress ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        if (RetroEnd.running(ctx)) return@Task TaskResult.failed("Quit the running game first.")
        val head = runCatching { from.inputStream().use { s -> ByteArray(5).also { s.read(it) } }.toString(Charsets.ISO_8859_1) }.getOrDefault("")
        if (head != "SCEUF") return@Task TaskResult.failed("This is no file of system files of a PS Vita.")
        val version = VitaTool.run(ctx, VitaTool.FIRMWARE, from, "Installing the system files", progress)
        val missing = VitaSystem.parts(ctx).filter { !it.second }.joinToString(" and ") { it.first.lowercase() }
        when {
            progress.cancelled() -> TaskResult.failed("Cancelled")
            version.isNullOrEmpty() -> TaskResult.failed("The files could not be installed. The file may be damaged.")
            missing.isEmpty() -> TaskResult.done("Everything is there now")
            else -> TaskResult.done("Installed. Still missing: $missing")
        }
    }

    /** What a game sees when a camera is set to a picture. */
    private fun picture(side: String) = Setting.Task("vita_camera_$side", "Picture for the $side camera", "For games that look through the camera. Set that camera to Static Image, under Every setting of the console.",
        pick = FilePick("Pick a picture", false, listOf(".png", ".jpg", ".jpeg", ".bmp"))) { c, input, _ ->
        val from = input.path?.let(::File) ?: return@Task TaskResult.failed("Pick a file.")
        if (from.length() > 32 shl 20) return@Task TaskResult.failed("This picture is too large.")
        runCatching { Dirs.vitaCamera(c, side).writeSafely(from.readBytes()) }.fold({ TaskResult.done("Added") }, { TaskResult.failed("The picture could not be copied.") })
    }

    private fun unlisted(ctx: Context): List<String> {
        val listed = Library.all(ctx).filter { it.console == console }.map { it.serial }.toSet()
        return Dirs.vitaApps(ctx).listFiles().orEmpty().filter { File(it, "eboot.bin").isFile && it.name !in listed }.map { it.name }.sorted()
    }

    private fun kept(ctx: Context, id: String): SettingsSection {
        val files = installed(ctx, id)
        return SettingsSection(Topic.STORAGE, VitaFiles.about(File(Dirs.vitaApps(ctx), id))["TITLE"].orEmpty().ifEmpty { id }, listOf(
            Setting.Task("vita_back $id", "Put it back into the library", "") { c, _, _ -> list(c, id); TaskResult.done("It is in the library again") },
            Setting.Task("vita_delete $id", "Delete its files", "Its saves stay.", size(files), danger = true, confirm = "Delete this installed game? It cannot be undone. Its saves stay.") { _, _, _ ->
                if (files.count { !it.deleteRecursively() } == 0) TaskResult.done("Deleted") else TaskResult.failed("Some files could not be deleted.") },
        ))
    }

    private companion object { const val SPARE = 200L shl 20 }
}
