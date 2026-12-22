package com.allulator.app

import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.os.Looper
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import com.allulator.core.Setting
import com.allulator.core.Topic
import com.allulator.shell.AppPrefs
import com.allulator.shell.Model
import com.allulator.shell.Screen
import com.allulator.shell.settings.openSettings
import com.allulator.shell.start.AGREEMENT_VERSION
import com.allulator.shell.start.SetupState
import com.winlator.cmod.core.GPUInformation
import com.winlator.cmod.lsfg.LosslessScaling
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowEnvironment

/** The permission to read all files, which Robolectric has no switch for. */
@Implements(Environment::class)
class ShadowAllFiles : ShadowEnvironment() {
    companion object {
        @Implementation @JvmStatic fun isExternalStorageManager(): Boolean = true
    }
}

/** Winlator's two classes that ask native code, as on a phone with an Adreno and without Lossless.dll. */
@Implements(value = GPUInformation::class, isInAndroidSdk = false)
class ShadowGpu {
    companion object {
        @Implementation @JvmStatic fun __staticInitializer__() = Unit
        @Implementation @JvmStatic fun getRenderer(driver: String?, context: Context?): String = "Adreno (TM) 840"
        @Implementation @JvmStatic fun isDriverSupported(driver: String?, context: Context?): Boolean = true
    }
}

@Implements(value = LosslessScaling::class, isInAndroidSdk = false)
class ShadowLossless {
    companion object {
        @Implementation @JvmStatic fun __staticInitializer__() = Unit
        @Implementation @JvmStatic fun getStatus(context: Context?, half: Boolean): Int = LosslessScaling.STATUS_NOT_INSTALLED
    }
}

/**
 * The app as it is installed: its own Application and window, and the three real bridges. No engine's files are there, so nothing is
 * set up or played; what is seen is that it starts, and what the engines put on the settings' pages. Pictures: build/screens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-xxhdpi", shadows = [ShadowAllFiles::class, ShadowGpu::class, ShadowLossless::class])
class WholeAppTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = RuntimeEnvironment.getApplication() as AllulatorApp

    private fun settle(until: () -> Boolean) {
        val end = System.nanoTime() + Duration.ofSeconds(60).toNanos()
        do {
            shadowOf(Looper.getMainLooper()).idle()
            compose.waitForIdle()
            if (until()) return
            Thread.sleep(50)
        } while (System.nanoTime() < end)
        error("nothing happened")
    }

    private fun picture(window: ActivityScenario<MainActivity>, name: String) = window.onActivity {
        val view = it.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(android.graphics.Canvas(bitmap))
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { out -> Bitmap.createScaledBitmap(bitmap, view.width * 2 / 5, view.height * 2 / 5, true).compress(Bitmap.CompressFormat.PNG, 100, out) }
    }

    @Test fun startsAndShowsEverySettingsPage() {
        assumeTrue("run with -Pscreens=true", RuntimeEnvironment.getApplication() is AllulatorApp)
        ShadowBuild.setSupportedAbis(arrayOf("arm64-v8a"))
        AppPrefs(app).agreement = AGREEMENT_VERSION
        ActivityScenario.launch(MainActivity::class.java).use { window ->
            val model = app.model
            assertEquals(3, model.running.size)
            settle { model.setup is SetupState.Failed || model.setup == SetupState.Done }
            println("setup: ${(model.setup as? SetupState.Failed)?.reason ?: "done"}")
            picture(window, "whole_setup")
            window.onActivity { if (model.setup is SetupState.Failed) model.ready() }
            settle { model.games != null && !model.anyBusy }
            picture(window, "whole_home")
            assertNull(model.message)

            // every row an engine has must be on a page that Settings leads to
            for (engine in model.running) assertEquals("${engine.id}", emptyList<String>(), engine.settings(app).filter { it.topic == Topic.SOUND }.map { it.title })
            window.onActivity { model.openSettings(app) }
            settle { page(model)?.sections != null }
            picture(window, "whole_settings")
            for (topic in Topic.entries - Topic.SOUND) {
                val wanted = model.running.sumOf { engine -> engine.settings(app).count { it.topic == topic } }
                compose.onNode(hasScrollAction()).performScrollToNode(hasText(topic.title))
                compose.onNode(hasText(topic.title)).performClick()
                settle { page(model)?.let { it.title == topic.title && it.sections.orEmpty().count { row -> row.engine != null } == wanted } == true }
                println("$topic: " + page(model)!!.sections!!.joinToString("\n    ", "\n    ") { "${it.engine?.id ?: "app"} | ${it.section.title} | ${it.section.items.map(Setting::title)}" })
                picture(window, "whole_settings_${topic.name.lowercase()}")
                window.onActivity { model.screens.removeAt(model.screens.lastIndex) }
                compose.waitForIdle()
            }
        }
    }

    private fun page(model: Model) = (model.screens.lastOrNull() as? Screen.Page)?.page
}
