package dev.nxnative.android

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.allulator.core.AddResult
import com.allulator.core.EngineId
import com.allulator.core.Found
import com.allulator.core.GameEnd
import com.allulator.core.GameEngine
import com.allulator.core.GameFolders
import com.allulator.core.GameRef
import com.allulator.core.GpuDrivers
import com.allulator.core.Launch
import com.allulator.core.LosslessFile
import com.allulator.core.Pads
import com.allulator.core.Preparing
import com.allulator.core.Progress
import com.allulator.core.Setting
import com.allulator.core.SettingsSection
import com.allulator.core.SharedDefaults
import java.io.File

/** Switch 2 games for Allulator. Each part has its own file: NxLibrary, NxFind, NxAdd, NxPrepare, NxLaunch, Nx…Settings. */
object NxBridge : GameEngine {
    override val id get() = EngineId.SWITCH2
    override val drivers: GpuDrivers get() = NxDrivers
    override val lossless: LosslessFile? get() = if (BuildConfig.NX_LSFG) NxLossless else null

    override fun unavailable(ctx: Context): String? =
        if ("arm64-v8a" in Build.SUPPORTED_ABIS) null else "Switch 2 games need a phone with a 64-bit ARM processor."

    override fun started(ctx: Context) {
        quietly("vibration") { vibration(ctx) }
        quietly("GPU") { GpuGl.probe(ctx.applicationContext, null) }
        quietly("list") { Game.collapse(ctx) }
        quietly("games folders") { NxFolders.start(ctx) }
        quietly("preparing") { NxPrepare.pump(ctx) }
    }

    /** Asked every few seconds while a game is prepared: this is also where a finished preparation is taken over and the next one starts */
    override fun games(ctx: Context): List<GameRef> {
        quietly("preparing") { NxPrepare.pump(ctx) }
        return NxLibrary.games(ctx)
    }

    override fun find(ctx: Context, picked: File): List<Found> = NxFind.find(ctx, picked)

    override fun add(ctx: Context, found: Found, progress: Progress): AddResult = NxAdd.add(ctx, found, progress)

    override val hasFolders get() = true

    override fun filesOf(ctx: Context, found: Found): List<File>? = NxHome.files(ctx, File(found.path))

    override fun filesOf(ctx: Context, game: GameRef): List<File> = NxLibrary.of(ctx, game.key)?.let { NxHome.files(ctx, it) }.orEmpty()

    override fun moved(ctx: Context, game: GameRef, moved: GameFolders.Moved): GameRef? = NxLibrary.of(ctx, game.key)?.let { NxHome.moved(ctx, it, moved) }

    override fun settle(ctx: Context, game: GameRef, folder: File, progress: Progress): String? =
        NxHome.settle(ctx, NxLibrary.of(ctx, game.key) ?: return NxPrepareRows.GONE, folder, progress)

    override fun importSave(ctx: Context, game: GameRef, folder: Boolean): Setting.Task? = NxLibrary.of(ctx, game.key)?.let { NxSaves.importRow(ctx, game.key, folder) }

    override fun remove(ctx: Context, game: GameRef, deleteFiles: Boolean): String? =
        NxLibrary.of(ctx, game.key)?.let { NxLibrary.remove(ctx, it, deleteFiles) }   // gone already: nothing is left to do

    override fun removableFiles(ctx: Context, game: GameRef): String? = NxLibrary.of(ctx, game.key)?.let { NxLibrary.removable(ctx, it) }

    override fun rename(ctx: Context, game: GameRef, name: String): String? {
        NxLibrary.rename(ctx, NxLibrary.of(ctx, game.key) ?: return NxPrepareRows.GONE, name)
        return null
    }

    override fun ended(ctx: Context): GameEnd? = NxEnd.take(ctx)

    override fun play(ctx: Context, game: GameRef): Launch = NxLaunch.play(ctx, game)

    override val prepares get() = true
    override fun preparing(ctx: Context, game: GameRef): Preparing? = NxPrepareRows.both(ctx, game.key)

    /** A game that still runs comes back with the app's icon, and Allulator's card is the one Recents shows once no game is left */
    override fun homeShown(home: Activity, opened: Intent?): Boolean {
        GameReturn.homeInRecents(home, true)
        return opened != null && GameReturn.back(home, opened)
    }

    override fun gameSettings(ctx: Context, game: GameRef): List<SettingsSection> = NxGameSettings.sections(ctx, game.key)

    override fun settings(ctx: Context): List<SettingsSection> = NxAppSettings.sections(ctx)

    /** Android's page for access to all files, for Allulator where the phone has one for each app */
    internal fun openFileAccess(a: Activity) {
        try {
            a.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.packageName)))
        } catch (e: ActivityNotFoundException) {
            a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }

    /** Vibration was on or off for Switch 2 games alone. Now it is one setting for every game: an old "off" is taken over once, unless something is chosen there */
    private fun vibration(ctx: Context) {
        val p = Prefs.of(ctx)
        if (!p.contains("rumble")) return
        val shared = SharedDefaults.prefs(ctx)
        if (!p.getBoolean("rumble", true) && !shared.contains(Pads.RUMBLE)) shared.edit().putInt(Pads.RUMBLE, 0).commit()
        p.edit().remove("rumble").commit()
    }

    private fun quietly(what: String, work: () -> Unit) {
        try {
            work()
        } catch (e: Exception) {
            Log.w("nxnative", "start: $what", e)
        } catch (e: LinkageError) {
            Log.w("nxnative", "start: $what", e)
        }
    }
}
