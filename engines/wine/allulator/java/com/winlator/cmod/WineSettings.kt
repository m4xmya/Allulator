package com.winlator.cmod

import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import com.allulator.core.FilePick
import com.allulator.core.Found
import com.allulator.core.Option
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.GameSaveManager
import com.winlator.cmod.inputcontrols.ControlsProfile
import com.winlator.cmod.inputcontrols.ExternalController
import com.winlator.cmod.inputcontrols.InputControlsManager
import com.winlator.cmod.lsfg.LosslessScaling
import com.winlator.cmod.ui.library.formatBinarySize
import com.winlator.cmod.ui.settings.normalizeResolution
import com.winlator.cmod.widget.InputControlsView
import com.winlator.cmod.xenvironment.ImageFs
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import kotlin.math.roundToInt

/** The Windows games' part of Allulator's settings. */
internal object WineSettings {
    private const val FOR = "For Windows games"
    private const val LAYOUT = ".icp"

    fun read(ctx: Context): List<SettingsSection> {
        val app = ctx.applicationContext
        return listOf(
            SettingsSection(Topic.PICTURE, "Added frames", lossless(app)),
            SettingsSection(Topic.PERFORMANCE, "More graphics drivers", listOf(WineComponents.driversPage())),
            SettingsSection(Topic.CONTROLS, "Buttons on the screen", controls(app), FOR),
            SettingsSection(Topic.CONTROLS, "Mouse and controller", mouse(app), FOR),
            SettingsSection(Topic.SAVES, "Copies of saves", saves(app)),
            SettingsSection(Topic.STORAGE, "Windows support", storage(app)),
            SettingsSection(Topic.SYSTEM, "Windows", windows(app)),
            SettingsSection(Topic.ADVANCED, "Windows support", expert(app)),
        )
    }

    // ---- switches in the engine's preferences ----

    private fun prefs(ctx: Context) = PreferenceManager.getDefaultSharedPreferences(ctx)

    private fun toggle(ctx: Context, key: String, title: String, note: String, default: Boolean) =
        Setting.Toggle("win_$key", title, note, prefs(ctx).getBoolean(key, default)) { prefs(ctx).edit().putBoolean(key, it).apply() }

    private fun percent(ctx: Context, key: String, title: String, note: String, min: Int, max: Int, default: Float) =
        Setting.Range("win_$key", title, note, min, max, 5, (prefs(ctx).getFloat(key, default) * 100).roundToInt().coerceIn(min, max), " %") { prefs(ctx).edit().putFloat(key, it / 100f).apply() }

    // ---- picture ----

    private fun lossless(ctx: Context): List<Setting> =
        if (LosslessScaling.getStatus(ctx, true) != LosslessScaling.STATUS_OK) listOf(losslessTask())
        else listOf(Setting.Task("win_lossless_delete", "Delete Lossless.dll", "$FOR. It is ready to be used.", danger = true, confirm = "Games can't use Lossless Scaling's added frames afterwards.", run = { c, _, _ ->
            LosslessScaling.clear(c)
            TaskResult.done("Deleted.")
        }))

    fun losslessTask() = Setting.Task(
        "win_lossless", "Add Lossless.dll", "$FOR. From your own copy of Lossless Scaling: it makes added frames possible.",
        pick = FilePick("Pick Lossless.dll", false, listOf(".dll")), run = { c, picked, progress ->
            progress.step("Reading the file", -1)
            when (picked.path?.let { LosslessScaling.installFrom(c, File(it)) }) {
                LosslessScaling.STATUS_OK -> TaskResult.done("Lossless.dll is ready.")
                null, LosslessScaling.STATUS_UNREADABLE_FILE, LosslessScaling.STATUS_NOT_INSTALLED -> TaskResult.failed("This file can't be read.")
                LosslessScaling.STATUS_CACHE_UNUSABLE -> TaskResult.failed("The file could not be saved. Check that the phone has free space.")
                else -> TaskResult.failed("This is not the Lossless.dll of Lossless Scaling, or it is a version that can't be used here.")
            }
        },
    )

    // ---- controls ----

    private fun controls(ctx: Context): List<Setting> = listOf(
        Setting.Page("win_layouts", "Button layouts", "Make, change and share them. A game chooses its layout in its own settings.") { layoutPages(it) },
        percent(ctx, "overlay_opacity", "How visible the buttons are", "", 10, 100, InputControlsView.DEFAULT_OVERLAY_OPACITY),
        toggle(ctx, "touchscreen_haptics_enabled", "Vibrate when a button is touched", "", true),
    )

    private fun mouse(ctx: Context): List<Setting> = listOf(
        percent(ctx, "cursor_speed", "Mouse speed", "", 10, 200, 1f),
        toggle(ctx, "cursor_lock", "Keep a connected mouse in the game", "Its pointer can't leave the game's picture.", true),
        toggle(ctx, "xinput_toggle", "Mouse and keyboard only", "Games do not see a controller.", false),
    )

    private fun layouts(ctx: Context) = InputControlsManager(ctx).also { it.getProfiles(true) }

    private fun layoutPages(ctx: Context): List<SettingsSection> = listOf(
        SettingsSection(Topic.CONTROLS, "Layouts", layouts(ctx).getProfiles(true).map { p -> Setting.Page("win_layout_${p.id}", p.name) { layoutPage(it, p.id) } }),
        SettingsSection(Topic.CONTROLS, "More", listOf(
            Setting.Task("win_layout_new", "New layout", "Starts empty", input = "Name of the layout", run = { c, input, _ ->
                named(c, input.text) { all, name -> all.createProfile(name) }
            }),
            Setting.Task("win_layout_import", "Add a layout from a file", "A file that ends in .icp", pick = FilePick("Pick a layout", false, listOf(LAYOUT, ".json")), run = { c, picked, _ ->
                importLayout(c, picked.path?.let(::File))
            }),
        )),
    )

    private fun named(ctx: Context, text: String, work: (InputControlsManager, String) -> Unit): TaskResult {
        val name = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        if (name.isEmpty()) return TaskResult.failed("Enter a name.")
        val all = layouts(ctx)
        if (all.getProfiles(true).any { it.name.equals(name, ignoreCase = true) }) return TaskResult.failed("There is a layout with this name already.")
        work(all, name)
        return TaskResult.done()
    }

    fun importLayout(ctx: Context, file: File?): TaskResult {
        val data = try {
            JSONObject(file!!.takeIf { it.length() < 4 shl 20 }!!.readText()).also { it.getJSONArray("elements"); it.getString("name") }
        } catch (_: Exception) {
            return TaskResult.failed("This file is not a button layout.")
        }
        val all = layouts(ctx)
        val taken = all.getProfiles(true).map { WineFiles.lower(it.name) }
        // the engine drops another layout of the same name from its list
        data.put("name", WineNames.unique(data.getString("name").trim().ifEmpty { file.nameWithoutExtension }) { WineFiles.lower(it) in taken })
        data.remove("template")
        data.put("id", 0)
        return if (all.importProfile(data) == null) TaskResult.failed("This file is not a button layout.") else TaskResult.done("The layout was added.")
    }

    private fun layoutPage(ctx: Context, id: Int): List<SettingsSection> {
        val layout = layouts(ctx).getProfile(id) ?: return emptyList()
        fun task(key: String, title: String, note: String = "", danger: Boolean = false, confirm: String? = null, input: String? = null, value: String = "", pick: FilePick? = null, run: (Context, InputControlsManager, ControlsProfile, String) -> TaskResult) =
            Setting.Task("win_layout_$key", title, note, danger = danger, confirm = confirm, input = input, inputValue = value, pick = pick, run = { c, given, _ ->
                val all = layouts(c)
                val now = all.getProfile(id)
                if (now == null) TaskResult.failed("This layout is not there any more.") else run(c, all, now, given.path ?: given.text)
            })
        return listOf(
            SettingsSection(Topic.CONTROLS, layout.name, listOf(
                Setting.Action("win_layout_edit", "Change the buttons", "Move them, add new ones, choose what they do") { a -> a.startActivity(Intent(a, ControlsEditorActivity::class.java).putExtra("profile_id", id)) },
                task("rename", "Rename", input = "Name of the layout", value = layout.name) { c, _, now, text ->
                    if (text.trim() == now.name) TaskResult.done() else named(c, text) { all, name -> all.renameProfile(all.getProfile(id), name) }
                },
                task("copy", "Make a copy") { _, all, now, _ -> all.duplicateProfile(now); TaskResult.done("The copy was made.") },
                task("export", "Save as a file", "To share it or keep it", pick = FilePick("Pick a folder", true)) { c, _, now, folder ->
                    val name = WineNames.unique(WineNames.fileName(now.name)) { File(folder, it + LAYOUT).exists() } + LAYOUT
                    try {
                        ControlsProfile.getProfileFile(c, id).copyTo(File(folder, name))
                        TaskResult.done("Saved as $name.")
                    } catch (_: IOException) { TaskResult.failed("Nothing can be saved in this folder. Pick another one.") }
                },
                task("delete", "Delete", danger = true, confirm = "Games that use \"${layout.name}\" have no buttons on the screen afterwards.") { c, all, now, _ ->
                    all.removeProfile(now)
                    for (e in WineLibrary.containers(c)) for (game in WineLibrary.shortcuts(c, e)) if (game.getExtra("controlsProfile") == "$id") {   // its number is given to a new layout
                        game.putExtra("controlsProfile", null)
                        game.saveData()
                    }
                    TaskResult.done("Deleted.")
                },
            )),
            SettingsSection(Topic.CONTROLS, "Connected controllers", ExternalController.getControllers().distinctBy { it.id }.map { pad ->
                Setting.Action("win_pad_${pad.id}", pad.name, "Choose what its buttons do in this layout") { a ->
                    a.startActivity(Intent(a, ExternalControllerBindingsActivity::class.java).putExtra("profile_id", id).putExtra("controller_id", pad.id))
                }
            }),
        ).filter { it.items.isNotEmpty() }
    }

    // ---- saves ----

    private fun saves(ctx: Context) = listOf(
        toggle(ctx, GameSaveManager.PREF_ALL_SHORTCUTS, "Back up after every game", "$FOR. Keeps a copy of the saves in the phone's storage when a game closes.", false),
    )

    // ---- storage ----

    private fun storage(ctx: Context): List<Setting> = listOf(
        Setting.Page("win_space", "What takes space") { spacePage(it) },
        Setting.Task("win_clean", "Delete temporary files", "What installs and downloads left behind, and logs", confirm = "Games, saves and settings stay.", run = { c, _, _ ->
            if (!ContainerSessionGate.maintain()) TaskResult.failed(WineLibrary.BUSY) else try {
                TaskResult.done("${formatBinarySize(clean(c))} were freed.")
            } finally {
                ContainerSessionGate.maintained()
            }
        }),
    )

    private fun spacePage(ctx: Context): List<SettingsSection> {
        val image = ImageFs.find(ctx).rootDir
        val home = File(image, "home")
        val environments = WineLibrary.containers(ctx)
        val all = WineRemoval.bytes(image)
        val inside = environments.associateWith { WineRemoval.bytes(it.rootDir) }
        val rows = listOf(
            "System files" to (all - WineRemoval.bytes(home)).coerceAtLeast(0),
            "Added versions and drivers" to WineRemoval.bytes(File(ctx.filesDir, "contents")),
        )
        return listOf(
            SettingsSection(Topic.STORAGE, "Environments", inside.map { (e, bytes) -> Setting.Info("win_space_${e.id}", e.name, formatBinarySize(bytes)) }, "Each one holds a Windows and what is installed in it."),
            SettingsSection(Topic.STORAGE, "Shared by all", rows.map { (name, bytes) -> Setting.Info("win_space_$name", name, formatBinarySize(bytes)) }),
        ).filter { it.items.isNotEmpty() }
    }

    /** Only what is known to be left over: the caches in the same folder belong to the whole app. @return the bytes that were freed */
    private fun clean(ctx: Context): Long {
        val logs = listOf(File(ctx.filesDir, "logs"), File(SettingsFragment.DEFAULT_WINLATOR_PATH, "logs")).flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && WineFiles.lower(it.extension) in listOf("txt", "log") }
        val rest = listOf(File(ctx.filesDir, "tmp"), ImageFs.find(ctx).tmpDir).flatMap { it.listFiles().orEmpty().toList() } + WineLibrary.leftovers(ctx)
        return (logs + rest).sumOf { f ->
            val bytes = if (f.isDirectory) WineRemoval.bytes(f) else f.length()
            if (com.winlator.cmod.core.FileUtils.delete(f)) bytes else 0
        }
    }

    // ---- environments ----

    private fun windows(ctx: Context): List<Setting> {
        val now = WineLibrary.defaultContainer(ctx)
        return listOfNotNull(
            if (now == null) null else Setting.Action("win_desktop", "Open the Windows desktop", "To run an installer or change Windows' own settings", run = WineLaunch.desktop(now)),
            if (now == null) null else programsPage(now),
            Setting.Page("win_environments", "Environments", "Each one is a Windows of its own. One is enough for most people.", WineLibrary.containers(ctx).size.toString()) { environmentsPage(it) },
            toggle(ctx, "open_with_android_browser", "Open web links on the phone", "Links in Windows games open in the phone's browser.", false),
            toggle(ctx, "share_android_clipboard", "Share copied text", "Between Windows games and the phone", false),
        )
    }

    /** What the person installed on the environment's C: drive. */
    private fun programsPage(container: Container): Setting.Page {
        val id = container.id
        return Setting.Page("win_programs_$id", "Installed programs", "Games that an installer put into Windows") { ctx ->
            val all = WineLibrary.containers(ctx)
            val here = all.firstOrNull { it.id == id }
            val have = all.flatMap { WineLibrary.shortcuts(ctx, it) }.mapNotNull { WineFiles.program(it) }.mapTo(HashSet(), WineFiles::canonical)
            val found = here?.let { WineFinder.find(ctx, WineFiles.driveC(it)) }.orEmpty().filter { it.problem == null && WineFiles.canonical(File(it.path)) !in have }
            listOf(SettingsSection(Topic.SYSTEM, "Not in the library yet", found.map(::addTask).ifEmpty {
                listOf(Setting.Info("win_programs_none", "Nothing found", "Open the Windows desktop, run the installer there, and look here again."))
            }))
        }
    }

    private fun addTask(found: Found) = Setting.Task("win_add_${found.path}", found.title, found.note, "Add", run = { c, _, progress ->
        val added = WineLibrary.add(c, found, progress)
        added.error?.let(TaskResult::failed) ?: TaskResult.done("${found.title} is in the library.")
    })

    private fun environmentsPage(ctx: Context): List<SettingsSection> {
        val all = WineLibrary.containers(ctx)
        val default = WineLibrary.defaultContainer(ctx, all)
        val runtimes = WineComponents.runtimes(ctx)
        fun new(title: String, runtime: String) = Setting.Task("win_env_new_$runtime", title, "", input = "Name of the environment", inputValue = "Environment ${all.size + 1}", run = { c, input, progress ->
            create(c, input.text, runtime, progress)
        })
        return listOf(
            SettingsSection(Topic.SYSTEM, "Environments", all.map { e ->
                val games = WineLibrary.shortcuts(ctx, e).size
                Setting.Page("win_env_${e.id}", e.name, WineComponents.runtimeName(e.wineVersion.orEmpty()) + if (e.id == default?.id && all.size > 1) " · New games go here" else "", if (games == 1) "1 game" else "$games games") { environmentPage(it, e.id) }
            }),
            SettingsSection(Topic.SYSTEM, "New environment", runtimes.map { new(if (runtimes.size == 1) "New environment" else "With ${it.label}", it.value) },
                "For a game that needs other Windows settings. More versions are under Advanced, Compatibility parts."),
        ).filter { it.items.isNotEmpty() }
    }

    private fun checkName(ctx: Context, text: String, except: Int = 0): String {
        val name = text.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        require(name.isNotEmpty()) { "Enter a name." }
        require(WineLibrary.containers(ctx).none { it.id != except && it.name.equals(name, ignoreCase = true) }) { "There is an environment with this name already." }
        return name
    }

    private fun create(ctx: Context, text: String, runtime: String, progress: Progress): TaskResult {
        val name = try { checkName(ctx, text) } catch (e: IllegalArgumentException) { return TaskResult.failed(e.message!!) }
        if (!ContainerSessionGate.maintain()) return TaskResult.failed(WineLibrary.BUSY)
        try {
            progress.step("Creating $name", -1)
            val made = WineSetup.create(ctx, name, runtime) ?: return TaskResult.failed("The environment could not be created. Check that the phone has free space and try again.")
            WineAddOns.forget(ctx, made.id)
            return TaskResult.done("$name was created.")
        } finally {
            ContainerSessionGate.maintained()
        }
    }

    private fun environmentPage(ctx: Context, id: Int): List<SettingsSection> {
        val all = WineLibrary.containers(ctx)
        val e = all.firstOrNull { it.id == id } ?: return emptyList()
        val games = WineLibrary.shortcuts(ctx, e).size
        fun change(work: Container.() -> Unit) = checkNotNull(WineLibrary.editing(id) {
            val now = checkNotNull(WineLibrary.containers(ctx).firstOrNull { it.id == id }) { "This environment is not there any more." }
            now.work()
            now.saveData()
        }) { WineLibrary.BUSY }
        val lost = when (games) { 0 -> ""; 1 -> "The game in it leaves the library. "; else -> "The $games games in it leave the library. " }
        return listOf(
            SettingsSection(Topic.SYSTEM, e.name, listOfNotNull(
                Setting.Text("win_env_name", "Name", "", e.name) { v -> val name = checkName(ctx, v, id); change { setName(name) } },
                Setting.Info("win_env_runtime", "Runs on", WineComponents.runtimeName(e.wineVersion.orEmpty())),
                if (all.size < 2) null else Setting.Toggle("win_env_default", "New games go here", "", WineLibrary.defaultContainer(ctx, all)?.id == id) { on ->
                    check(on) { "Turn this on in another environment instead." }
                    WineLibrary.setDefaultContainer(ctx, id)
                },
                Setting.Choice("win_env_size", "Resolution for new games", "Games that are in the library keep theirs.", WineGameSettings.sizes(ctx), normalizeResolution(e.screenSize)) { v ->
                    WineLibrary.shortcuts(ctx, e)   // reading a game's file gives it its own copy of the old value
                    change { screenSize = v }
                },
            )),
            SettingsSection(Topic.SYSTEM, "Inside", listOf(
                Setting.Action("win_env_desktop", "Open its Windows desktop", "", run = WineLaunch.desktop(e)),
                programsPage(e),
                WineAddOns.page(e),
            )),
            SettingsSection(Topic.SYSTEM, "More", listOfNotNull(
                Setting.Task("win_env_copy", "Make a copy", "With what is installed in it, without the library's games", input = "Name of the copy", inputValue = "${e.name} 2", run = { c, input, progress -> copy(c, id, input.text, progress) }),
                if (all.size < 2) null else Setting.Task("win_env_delete", "Delete", danger = true,
                    confirm = "${lost}Everything on the C: drive of \"${e.name}\" is deleted, with the programs installed there and the saves of its games. Game folders in the phone's storage stay.", run = { c, _, progress -> delete(c, id, progress) }),
            )),
        )
    }

    private fun delete(ctx: Context, id: Int, progress: Progress): TaskResult {
        val manager = WineLibrary.manager(ctx)
        val e = manager.containers.firstOrNull { it.id == id } ?: return TaskResult.done()
        if (manager.containers.size < 2) return TaskResult.failed("This is the only environment. Create another one first.")
        return WineLibrary.editing(id) {
            progress.step("Deleting ${e.name}", -1)
            manager.removeContainer(e)
            if (e.rootDir.exists()) TaskResult.failed("Not everything could be deleted. Try again.") else {
                WineAddOns.forget(ctx, id)
                TaskResult.done("${e.name} was deleted.")
            }
        } ?: TaskResult.failed(WineLibrary.BUSY)
    }

    /** The engine's own copy forgets half of the settings. */
    private fun copy(ctx: Context, id: Int, text: String, progress: Progress): TaskResult {
        val name = try { checkName(ctx, text) } catch (e: IllegalArgumentException) { return TaskResult.failed(e.message!!) }
        val manager = WineLibrary.manager(ctx)
        val from = manager.containers.firstOrNull { it.id == id } ?: return TaskResult.failed("This environment is not there any more.")
        return WineLibrary.editing(id) {
            progress.step("Copying ${from.name}", -1)
            val next = manager.nextContainerId
            val to = File(from.rootDir.parentFile, "${ImageFs.USER}-$next")
            val part = File(from.rootDir.parentFile, ".copy-$next")   // not an environment until it is complete
            try {
                com.winlator.cmod.core.FileUtils.delete(part)
                copyTree(from.rootDir.toPath(), part.toPath(), to.toPath(), from.desktopDir.toPath(), progress)
                val config = File(part, from.configFile.name)
                config.writeText(JSONObject(config.readText()).put("id", next).put("name", name).toString())
                Files.move(part.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
                WineAddOns.copy(ctx, id, next)
                TaskResult.done("$name was created.")
            } catch (e: Exception) {
                if (e !is IOException && e !is JSONException) throw e
                com.winlator.cmod.core.FileUtils.delete(part)
                TaskResult.failed(if (progress.cancelled()) "Cancelled." else "The copy could not be made. Check that the phone has free space.")
            }
        } ?: TaskResult.failed(WineLibrary.BUSY)
    }

    /** Links stay links. The ones into [from] point into [to] afterwards. The library's entries in [desktop] are left out. */
    private fun copyTree(from: Path, part: Path, to: Path, desktop: Path, progress: Progress) {
        Files.walkFileTree(from, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.createDirectories(part.resolve(from.relativize(dir)))
                return FileVisitResult.CONTINUE
            }
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (progress.cancelled()) throw IOException("cancelled")
                if (file.parent == desktop && WineFiles.lower(file.toFile().extension) in listOf("desktop", "lnk", "bat")) return FileVisitResult.CONTINUE
                val target = part.resolve(from.relativize(file))
                if (attrs.isSymbolicLink) {
                    val link = Files.readSymbolicLink(file)
                    Files.createSymbolicLink(target, if (link.isAbsolute && link.startsWith(from)) to.resolve(from.relativize(link)) else link)
                } else Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES, LinkOption.NOFOLLOW_LINKS)
                return FileVisitResult.CONTINUE
            }
        })
    }

    // ---- for experts ----

    private fun expert(ctx: Context): List<Setting> = listOf(
        WineComponents.page(),
        toggle(ctx, "use_dri3", "Hand pictures over directly (DRI3)", "$FOR. Faster. Turn it off when games stay black.", true),
        toggle(ctx, "remove_loading_bar_when_booting_games", "No loading bar", "$FOR. Shows Windows starting instead.", false),
        Setting.Page("win_logs", "Logs", "To find out why a Windows game does not start") { c ->
            listOf(SettingsSection(Topic.ADVANCED, "Logs of Windows games", listOf(
                toggle(c, "enable_wine_debug", "Windows' messages", "", false),
                Setting.Text("win_wine_debug_channels", "Kinds of messages", "Wine's names for them, with a comma between", prefs(c).getString("wine_debug_channels", null) ?: SettingsFragment.DEFAULT_WINE_DEBUG_CHANNELS) { v ->
                    val names = v.split(Regex("[,\\s]+")).filter(String::isNotEmpty)
                    require(names.all { Regex("[A-Za-z0-9_]+").matches(it) }) { "Write the names with a comma between them, like warn,err." }
                    prefs(c).edit().putString("wine_debug_channels", names.joinToString(",")).apply()
                },
                toggle(c, "enable_box64_logs", "The processor part's messages", "", false),
                toggle(c, "enable_winlator_logs", "The app's messages", "", false),
            ), "They make games slower. Turn them off again afterwards."))
        },
        Setting.Task("win_repair", "Repair Windows support", "Unpacks its files again", confirm = "Games, saves and settings stay. Versions of Wine and Proton that you downloaded must be downloaded again.",
            run = { c, input, progress -> WineLaunch.repair("Repair", again = true).run.run(c, input, progress) }),
    )
}
