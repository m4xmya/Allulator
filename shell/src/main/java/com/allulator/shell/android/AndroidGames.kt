package com.allulator.shell.android

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.core.graphics.drawable.toBitmap
import com.allulator.core.ActivityAction
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEngine
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.core.Launch
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.Topic
import java.io.File

/**
 * The Android games on the phone, in the one library with the others. Android runs them, so there is nothing to emulate: Allulator
 * starts them, and gets out of their way ([Rest]). What calls itself a game is there by itself. The person can take any out, and
 * put any other app in.
 */
object AndroidGames : GameEngine {
    override val id = EngineId.ANDROID

    private const val HIDDEN = "hidden"
    private const val SHOWN = "shown"
    private const val NAME = "name "
    private const val PLAYED = "played "

    private fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences("android_games", Context.MODE_PRIVATE)
    private fun SharedPreferences.names(key: String): Set<String> = getStringSet(key, null).orEmpty()

    private class App(val info: ApplicationInfo, val name: String, val game: Boolean)

    /**
     * Every app with an icon in the launcher, but Allulator. (Android shows an app that targets 28 all of them.) Allulator can be there twice, under two names
     * (app/build.gradle.kts): what its icon opens tells it, not the name, which is also that of a benchmark.
     */
    private fun apps(ctx: Context): List<App> {
        val pm = ctx.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { !it.activityInfo.name.startsWith("com.allulator.app.") }
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }.filter { it.packageName != ctx.packageName }
            .map { App(it, it.loadLabel(pm).toString().trim().ifEmpty { it.packageName }, isGame(it)) }
    }

    @Suppress("DEPRECATION")   // older games only have the flag
    private fun isGame(info: ApplicationInfo) = info.category == ApplicationInfo.CATEGORY_GAME || info.flags and ApplicationInfo.FLAG_IS_GAME != 0

    override fun games(ctx: Context): List<GameRef> {
        val prefs = prefs(ctx)
        val hidden = prefs.names(HIDDEN)
        val shown = prefs.names(SHOWN)
        val apps = apps(ctx).filter { val p = it.info.packageName; p !in hidden && (it.game || p in shown) }
        val icons = File(ctx.filesDir, "android_icons").apply { mkdirs() }
        val kept = HashSet<String>()
        val games = apps.map { app ->
            val p = app.info.packageName
            val icon = File(icons, "$p-${File(app.info.sourceDir.orEmpty()).lastModified()}.png")
            kept += icon.name
            if (!icon.isFile) runCatching { draw(ctx, app.info, icon) }.onFailure { icon.delete() }
            GameRef(id, p, prefs.getString(NAME + p, null) ?: app.name, "", prefs.getLong(PLAYED + p, 0), GameStatus.READY, icon.takeIf { it.isFile })
        }
        icons.listFiles().orEmpty().filter { it.name !in kept }.forEach { it.delete() }
        return games
    }

    private fun draw(ctx: Context, info: ApplicationInfo, to: File) {
        val picture = info.loadIcon(ctx.packageManager).toBitmap(432, 432, Bitmap.Config.ARGB_8888)
        to.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** An app comes from its shop or its installer, not from here. */
    override fun find(ctx: Context, picked: File): List<Found> = emptyList()
    override fun add(ctx: Context, found: Found, progress: Progress) = AddResult.failed("Install the game first. It is here by itself then.")

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? { show(ctx, game.key, false); return null }

    private fun show(ctx: Context, name: String, on: Boolean) {
        val prefs = prefs(ctx)
        prefs.edit().putStringSet(HIDDEN, prefs.names(HIDDEN).let { if (on) it - name else it + name })
            .putStringSet(SHOWN, prefs.names(SHOWN).let { if (on) it + name else it - name }).commit()
    }

    override fun rename(ctx: Context, game: GameRef, name: String): String? {
        prefs(ctx).edit().putString(NAME + game.key, name.trim().ifEmpty { null }).commit()
        return null
    }

    override fun play(ctx: Context, game: GameRef): Launch {
        val intent = ctx.packageManager.getLaunchIntentForPackage(game.key) ?: return Launch.Blocked("This game is not on the phone any more.")
        val start = ActivityAction { a ->
            prefs(a).edit().putLong(PLAYED + game.key, System.currentTimeMillis()).apply()
            a.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Rest.due = rests(a)
        }
        return if (Rest.otherGame(ctx)) Launch.Ask("Another game is still open in Allulator. It takes memory and speed from this one. For the best speed, leave it from its own menu first.", "Play anyway", start)
        else Launch.Start(start)
    }

    // ---- settings ----

    private fun rests(ctx: Context) = prefs(ctx).getBoolean("rest", true)

    override fun settings(ctx: Context): List<SettingsSection> = listOf(SettingsSection(Topic.SYSTEM, "Android games", listOf(
        Setting.Page("android_apps", "Android games in the library") { appRows(it) },
        Setting.Toggle("android_rest", "Make room for the game", "Allulator closes itself while an Android game is open, and opens again when you come back.", rests(ctx)) {
            prefs(ctx).edit().putBoolean("rest", it).commit()
        },
    )))

    private fun appRows(ctx: Context): List<SettingsSection> {
        val prefs = prefs(ctx)
        val hidden = prefs.names(HIDDEN)
        val shown = prefs.names(SHOWN)
        val (games, others) = apps(ctx).sortedBy { it.name.lowercase() }.partition { it.game }
        fun rows(apps: List<App>) = apps.map { app ->
            val p = app.info.packageName
            Setting.Toggle("android_$p", app.name, "", p !in hidden && (app.game || p in shown)) { on -> show(ctx, p, on) }
        }
        return listOf(SettingsSection(Topic.SYSTEM, "Games", rows(games)), SettingsSection(Topic.SYSTEM, "Other apps", rows(others), "For a game that does not say it is one."))
            .filter { it.items.isNotEmpty() }
    }

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> {
        val version = runCatching { ctx.packageManager.getPackageInfo(game.key, 0).versionName }.getOrNull().orEmpty()
        return listOf(
            SettingsSection(Topic.CONTROLS, "Controller", listOf(Setting.Info("android_pad", "Set in the game", "The game's own menu has its controller settings."))),
            SettingsSection(Topic.SYSTEM, "Game", listOfNotNull(
                Setting.Text("android_name", "Name", "", game.title) { rename(ctx, game, it) },
                if (version.isEmpty()) null else Setting.Info("android_version", "Version", version),
                Setting.Action("android_page", "Android's page for this game", "Storage, permissions, uninstall") { a ->
                    a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", game.key, null)))
                },
            )),
        )
    }
}

/** While an Android game is in front, Allulator is only its launcher: it ends its own processes, so that all of the phone is the game's. */
object Rest {
    /** An Android game was started from here and the person has not come back yet. */
    @Volatile var due = false

    private fun processes(ctx: Context): List<ActivityManager.RunningAppProcessInfo> =
        ctx.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty().filter { it.uid == android.os.Process.myUid() }

    /** The engines' games run in processes of their own, whose names end like this. */
    fun otherGame(ctx: Context) = processes(ctx).any { it.processName.endsWith("_game") }

    /**
     * Ends what nobody needs now. Android keeps Allulator's place in the list of recent apps and opens it again from there.
     *
     * @param busy work goes on that the person asked for: a game is being prepared or copied
     */
    fun now(ctx: Context, busy: Boolean) {
        if (!due || busy || otherGame(ctx) || working(ctx)) return
        val mine = android.os.Process.myPid()
        processes(ctx).filter { it.pid != mine }.forEach { android.os.Process.killProcess(it.pid) }
        android.os.Process.killProcess(mine)
    }

    @Suppress("DEPRECATION")   // it still answers for the app's own services, which is all that is asked
    private fun working(ctx: Context) =
        ctx.getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE).any { it.uid == android.os.Process.myUid() && it.foreground }
}
