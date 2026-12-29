package com.winlator.cmod

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.preference.PreferenceManager
import com.allulator.core.Progress
import com.winlator.cmod.container.Container
import com.winlator.cmod.contents.ContentProfile
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.ContainerSessionGate
import com.winlator.cmod.core.DefaultVersion
import com.winlator.cmod.core.FileUtils
import com.winlator.cmod.core.OpenGLDriverDefaults
import com.winlator.cmod.core.ProtonPackageManager
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.core.WineRuntimeGuard
import com.winlator.cmod.services.NotificationService
import com.winlator.cmod.ui.UiStrings
import com.winlator.cmod.ui.library.formatBinarySize
import com.winlator.cmod.ui.toast.ForegroundActivityTracker
import com.winlator.cmod.xenvironment.ImageFs
import com.winlator.cmod.xenvironment.ImageFsInstaller
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Puts the system image, Wine and the drivers in place, and makes the one Windows environment that games run in. */
internal object WineSetup {
    private const val TAG = "WineSetup"
    private const val STEP = "Setting up Windows support"
    private const val CREATE_MINUTES = 10L

    fun needed(ctx: Context): Boolean = !imageReady(ctx) || !hasEnvironment(ctx)

    fun imageReady(ctx: Context): Boolean {
        val image = ImageFs.find(ctx)
        // a broken version file counts as none
        return image.isValid && runCatching { image.version }.getOrDefault(0) >= ImageFsInstaller.LATEST_VERSION
    }

    /** Without reading the environments: this is asked on any thread. */
    private fun hasEnvironment(ctx: Context): Boolean = File(ImageFs.find(ctx).rootDir, "home").listFiles().orEmpty().any {
        it.name.matches(Regex("${ImageFs.USER}-\\d+")) && File(it, ".container").length() > 0
    }

    /** @param again also when the files are there already (a repair). @return why it did not work, or null */
    fun setUp(ctx: Context, progress: Progress, again: Boolean = false): String? {
        if (!ContainerSessionGate.maintain()) return WineLibrary.BUSY
        try {
            progress.step(STEP, 0)
            if (again || !imageReady(ctx)) install(ctx, progress)?.let { return it }
            if (!hasEnvironment(ctx)) {
                progress.step("Creating the Windows environment", 99)
                val runtime = runtime(ctx) ?: return "The Windows files are incomplete. Try again."
                val made = create(ctx, "Environment 1", runtime)
                    ?: return "The Windows environment could not be created. Check that the phone has free space and try again."
                WineLibrary.setDefaultContainer(ctx, made.id)
            }
            PreferenceManager.getDefaultSharedPreferences(ctx).edit().putBoolean(OnboardingActivity.PREF_ONBOARDING_COMPLETE, true).apply()
            progress.step(STEP, 100)
            return null
        } catch (_: CancellationException) {
            return "The setup was stopped. It starts again the next time."
        } finally {
            ContainerSessionGate.maintained()
        }
    }

    private fun install(ctx: Context, progress: Progress): String? {
        if (!ImageFs.find(ctx).isValid) {
            val packed = (listOf("imagefs") + ctx.resources.getStringArray(R.array.wine_entries)).sumOf { FileUtils.getSize(ctx, "$it.tar.zst") }
            val needed = packed * 5   // they unpack to four or five times their size
            val free = ctx.filesDir.usableSpace
            if (free in 1 until needed) return "Not enough free space: about ${formatBinarySize(needed)} is needed. Free up some space and try again."
        }
        val done = ImageFsInstaller.installBlocking(ctx, object : ImageFsInstaller.InstallationProgressListener {
            override fun onProgress(percent: Int) {
                if (progress.cancelled()) throw CancellationException()
                progress.step(STEP, percent)
            }
            override fun onFinished(success: Boolean) = Unit
        })
        return if (done) null else "The Windows files could not be unpacked. Check that the phone has free space and try again."
    }

    /** The Wine that new environments use: the one that comes with the app, else any that is installed. */
    private fun runtime(ctx: Context): String? {
        if (WineRuntimeGuard.isBundledMainInstalled(ctx)) return WineInfo.MAIN_WINE_VERSION.identifier()
        val contents = ContentsManager(ctx).apply { syncContents() }
        for (type in listOf(ContentProfile.ContentType.CONTENT_TYPE_PROTON, ContentProfile.ContentType.CONTENT_TYPE_WINE))
            contents.getInstalledProfiles(type).orEmpty().firstOrNull()?.let { return ContentsManager.getEntryName(it) }
        return ProtonPackageManager.getInstalledIdentifiers(ctx).firstOrNull()
    }

    /** The values that the engine's own first start gives the first container, but for the faster ones of [WineSpeed]. */
    fun defaults(name: String, runtime: String, arm64ec: Boolean): JSONObject = JSONObject()
        .put("name", name)
        .put("screenSize", Container.DEFAULT_SCREEN_SIZE)
        .put("envVars", Container.DEFAULT_ENV_VARS)
        .put("graphicsDriver", Container.DEFAULT_GRAPHICS_DRIVER)
        .put("graphicsDriverConfig", Container.DEFAULT_GRAPHICSDRIVERCONFIG)
        .put("rendererNative", false)
        .put("rendererPresentMode", WineSpeed.NOW.getValue("rendererPresentMode"))
        .put("dxwrapper", Container.DEFAULT_DXWRAPPER)
        .put("dxwrapperConfig", Container.DEFAULT_DXWRAPPERCONFIG)
        .put("audioDriver", Container.DEFAULT_AUDIO_DRIVER)
        .put("emulator", if (arm64ec) "FEXCore" else "Box64")
        .put("wincomponents", Container.DEFAULT_WINCOMPONENTS)
        .put("drives", Container.DEFAULT_DRIVES)
        .put("box64Version", if (arm64ec) DefaultVersion.WOWBOX64 else DefaultVersion.BOX64)
        .put("box64Preset", WineSpeed.NOW.getValue("box64Preset"))
        .put("fexcoreVersion", DefaultVersion.FEXCORE)
        .put("fexcorePreset", WineSpeed.NOW.getValue("fexcorePreset"))
        .put("wineVersion", runtime)

    /** Makes an environment. Blocking, never on the main thread. @return null when it did not work */
    fun create(ctx: Context, name: String, runtime: String): Container? {
        val contents = ContentsManager(ctx).apply { syncContents() }
        val wine = WineInfo.fromIdentifier(ctx, contents, runtime)
        if (wine.path.isNullOrEmpty() || !File(wine.path).isDirectory) return null
        val data = defaults(name, runtime, wine.isArm64EC)
        OpenGLDriverDefaults.initialize(ctx, data)
        val manager = WineLibrary.manager(ctx)
        val made = arrayOfNulls<Container>(1)
        val done = CountDownLatch(1)
        // the engine answers on the looper of the thread that asks
        Handler(Looper.getMainLooper()).post {
            manager.createContainerAsync(data, contents) { made[0] = it; done.countDown() }
        }
        if (!done.await(CREATE_MINUTES, TimeUnit.MINUTES)) Log.e(TAG, "no answer from createContainer")
        return made[0]
    }

    /** What the engine's own home screen did at every start and games still count on. */
    fun started(ctx: Context) {
        val app = ctx.applicationContext
        WineLaunch.restore(app)
        val prefs = PreferenceManager.getDefaultSharedPreferences(app)
        if (!prefs.contains("dark_mode")) prefs.edit().putBoolean("dark_mode", true).apply()
        UiStrings.install(app)
        NotificationService.createChannel(app)
        (app as? Application)?.let { a -> Handler(Looper.getMainLooper()).post { ForegroundActivityTracker.install(a) } }
        File(SettingsFragment.DEFAULT_WINLATOR_PATH).mkdirs()
        WineLibrary.cleanUp(app)
        WineSpeed.once(app)
        WineSpeed.asyncOnce(app)
        WineSpeed.overlayOnce(app)
    }
}
