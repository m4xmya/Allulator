package com.winlator.cmod

import android.content.Context
import android.util.Log
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.TaskResult
import com.allulator.core.Topic
import com.winlator.cmod.components.Component
import com.winlator.cmod.components.ComponentCatalog
import com.winlator.cmod.components.ComponentUndo
import com.winlator.cmod.components.OfflineComponentInstaller
import com.winlator.cmod.container.Container
import java.util.concurrent.CancellationException

/** Visual C++, .NET and the like: put into an environment's files without running their installers, and taken out again. */
internal object WineAddOns {
    private const val TAG = "WineAddOns"
    private const val PREFS = "component_installs"   // the engine's own list, which its installer reads

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun entry(id: Int) = "c$id"

    private fun installed(ctx: Context, container: Container): Set<String> =
        prefs(ctx).getStringSet(entry(container.id), emptySet()).orEmpty() + ComponentUndo.installedNames(container.rootDir).map { it.removeSuffix("_dll") }

    /** A new environment can get the number of a deleted one. */
    fun forget(ctx: Context, id: Int) = prefs(ctx).edit().remove(entry(id)).apply()
    fun copy(ctx: Context, from: Int, to: Int) = prefs(ctx).edit().putStringSet(entry(to), prefs(ctx).getStringSet(entry(from), emptySet()).orEmpty().toSet()).apply()

    fun page(container: Container): Setting.Page {
        val id = container.id
        return Setting.Page("win_addons_$id", "Windows add-ons", "Visual C++, .NET and other parts that some games ask for") { ctx ->
            val now = WineLibrary.containers(ctx).firstOrNull { it.id == id }
            if (now == null) emptyList() else sections(ctx, now)
        }
    }

    private fun sections(ctx: Context, container: Container): List<SettingsSection> {
        val have = installed(ctx, container)
        val all = ComponentCatalog.byName.values.toList().ifEmpty { ComponentCatalog.load() }.filter { !it.name.endsWith("_dll") }
        val note = "Every game in ${container.name} gets them."
        val known = all.associateBy { it.name }
        val here = have.sorted().map { name ->
            Setting.Task("win_addon_$name", name, listOf(known[name]?.description.orEmpty(), "Tap to delete").filter(String::isNotBlank).joinToString(" · "), danger = true,
                confirm = "Take $name out of ${container.name} and put the files back that were there before?", run = { c, _, progress -> remove(c, container.id, name, progress) })
        }
        val there = all.filter { it.name !in have && OfflineComponentInstaller.canInstall(it) }.sortedBy { it.name.lowercase() }.map { part ->
            Setting.Task("win_addon_${part.name}", part.name, part.description, run = { c, _, progress -> install(c, container.id, part, progress) })
        }
        return listOf(
            SettingsSection(Topic.ADVANCED, "Installed", here, note),
            SettingsSection(Topic.ADVANCED, "Can be downloaded", there.ifEmpty {
                listOf(Setting.Info("win_addon_none", "Nothing to download", if (all.isEmpty()) "The list could not be loaded. Check the connection and open this page again." else "Everything on the list is installed."))
            }),
        ).filter { it.items.isNotEmpty() }
    }

    private fun work(ctx: Context, id: Int, progress: Progress, what: (Container) -> TaskResult): TaskResult {
        val container = WineLibrary.containers(ctx).firstOrNull { it.id == id } ?: return TaskResult.failed("This environment is not there any more.")
        return try {
            WineLibrary.editing(id) { what(container) } ?: TaskResult.failed(WineLibrary.BUSY)
        } catch (e: Exception) {
            Log.w(TAG, "add-on", e)
            TaskResult.failed(if (progress.cancelled()) "Cancelled." else "It did not work. Try again.")
        }
    }

    private fun install(ctx: Context, id: Int, part: Component, progress: Progress) = work(ctx, id, progress) { container ->
        var stage = "Installing ${part.name}"
        val problem = OfflineComponentInstaller.install(ctx, container, part,
            onProgress = {
                if (progress.cancelled()) throw CancellationException()
                progress.step(stage, (it * 100).toInt().coerceIn(0, 100))
            },
            onStage = { stage = it; progress.step(it, -1) })
        if (problem == null) {
            prefs(ctx).edit().putStringSet(entry(id), prefs(ctx).getStringSet(entry(id), emptySet()).orEmpty() + part.name).commit()
            TaskResult.done("${part.name} was installed.")
        } else {
            Log.w(TAG, problem)
            TaskResult.failed(if (progress.cancelled()) "Cancelled." else if ("no Wine prefix" in problem) "Start a game in this environment once, then try again."
            else "${part.name} could not be installed. Check the connection and the free space, and try again.")
        }
    }

    private fun remove(ctx: Context, id: Int, name: String, progress: Progress) = work(ctx, id, progress) { container ->
        val have = installed(ctx, container)
        val needed = ComponentCatalog.byName.values.filter { it.name in have && it.name != name && name in it.dependencies }.map { it.name }
        if (needed.isNotEmpty()) return@work TaskResult.failed("${needed.joinToString()} needs it. Delete that first.")
        val journals = ComponentUndo.journalsFor(container.rootDir, name)
        if (journals.isEmpty()) return@work TaskResult.failed("It is not known which files it brought. Install it again first, then delete it.")
        progress.step("Putting the old files back", -1)
        journals.forEach { ComponentUndo.revert(container.rootDir, it) }
        prefs(ctx).edit().putStringSet(entry(id), prefs(ctx).getStringSet(entry(id), emptySet()).orEmpty() - setOf(name, "${name}_dll")).commit()
        TaskResult.done("$name was deleted.")
    }
}
