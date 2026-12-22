package com.allulator.shell

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.allulator.ui.AllulatorTheme
import com.allulator.shell.ui.HomeGame
import com.allulator.shell.ui.Pictures
import com.allulator.ui.Accent
import com.allulator.ui.ThemeChoice
import com.allulator.core.EngineId
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Tests that draw Allulator's screens on the build machine, with no phone and no engine code (a plain Application). Each picture is
 * written to build/screens, to look at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34], qualifiers = PHONE)
abstract class ScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before fun readPicturesAtOnce() { Pictures.reader = Dispatchers.Unconfined }

    protected fun show(theme: ThemeChoice = ThemeChoice.DARK, accent: Accent = Accent.DEFAULT, content: @Composable () -> Unit) =
        compose.setContent { AllulatorTheme(theme, accent, content) }

    /** The window as it is now. Compose's own captureToImage waits for a redraw that never comes on the build machine. */
    protected fun picture(name: String) {
        val file = File("build/screens/$name.png")
        file.parentFile!!.mkdirs()
        val view = compose.activity.window.decorView
        compose.runOnUiThread {
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            // smaller than the phone's own size: large enough to read, quick to look at
            val small = Bitmap.createScaledBitmap(bitmap, view.width * 2 / 5, view.height * 2 / 5, true)
            file.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}

const val PHONE = "w411dp-h914dp-xxhdpi"
const val PHONE_WIDE = "w914dp-h411dp-xxhdpi"

/** A library with a game of each kind and state, and drawn covers for some. */
object Samples {
    private fun art(name: String, w: Int, h: Int, from: Int, to: Int): File {
        val file = File("build/screens/art/$name.png")
        file.parentFile!!.mkdirs()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.shader = android.graphics.LinearGradient(0f, 0f, w * 0.6f, h.toFloat(), from, to, android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = 0x40FFFFFF
        canvas.drawCircle(w * 0.7f, h * 0.35f, w * 0.28f, paint)
        paint.color = 0x55000000
        canvas.drawRect(0f, h * 0.72f, w.toFloat(), h.toFloat(), paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun game(engine: EngineId, title: String, colors: Pair<Long, Long>?, status: GameStatus = GameStatus.READY) = HomeGame(
        GameRef(engine, title, title, "Storage", 0, status),
        colors?.let { art("$title-cover", 600, 900, it.first.toInt(), it.second.toInt()) },
        colors?.let { art("$title-banner", 920, 430, it.first.toInt(), it.second.toInt()) },
    )

    fun games() = listOf(
        game(EngineId.SWITCH2, "Elden Ring", 0xFFC9A24B to 0xFF1C1408),
        game(EngineId.WINDOWS, "Hollow Harbor", 0xFF3E7CB1 to 0xFF0B1B2B),
        game(EngineId.MACOS, "Paper Lanterns", 0xFFE4572E to 0xFF3A0F16),
        game(EngineId.SWITCH2, "Donkey Kong Bananza", 0xFFF2B705 to 0xFF7A2E0E, GameStatus.NEEDS_SETUP),
        game(EngineId.WINDOWS, "The Long Quiet Road Home", null),
        game(EngineId.WINDOWS, "Orbital", 0xFF5B5F97 to 0xFF14142B, GameStatus.MISSING),
        game(EngineId.ANDROID, "Night Ferry", 0xFF1B998B to 0xFF06231F),
        game(EngineId.SWITCH2, "Pokopia", 0xFF9BC53D to 0xFF1F3A0D, GameStatus.BUSY),
        game(EngineId.MACOS, "Glass Garden", null),
    )
}
