package com.allulator.app

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import com.allulator.core.PadWatch
import com.allulator.shell.AllulatorUi
import com.allulator.shell.Model
import com.allulator.shell.android.Rest
import com.allulator.ui.Cue
import com.allulator.ui.isDark
import com.allulator.ui.scheme

/** Allulator's one window. Everything in it is drawn by :shell; what it shows is the [com.allulator.shell.Model] of the process. */
class MainActivity : ComponentActivity() {
    private val model get() = (application as AllulatorApp).model
    private val player get() = (application as AllulatorApp).sounds

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before the window is there: afterwards Android has already placed it beside the camera
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        window.setDecorFitsSystemWindows(false)
        model.activity = this
        volumeControlStream = AudioManager.STREAM_MUSIC   // the volume buttons move the app's sounds, also while none plays
        StartWindow.leave(this) { model.opening }
        setContent {
            val dark = model.prefs.theme.isDark()
            val accent = model.prefs.accent
            LaunchedEffect(dark, accent) {
                this@MainActivity.dark = dark
                StartWindow.follow(this@MainActivity, accent, opens = true, dark)
                window.setBackgroundDrawable(ColorDrawable(accent.scheme(dark).background.toArgb()))   // seen while the window opens or turns
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            val sounds = model.prefs.sounds
            LaunchedEffect(sounds) { player.set(sounds, hear = Cue.SELECT) }   // onStart has set the first one
            AllulatorUi(model, refuse = ::finishAndRemoveTask)
        }
        if (savedInstanceState == null) shown(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shown(intent)
    }

    /** The whole screen is Allulator's. A swipe from the edge shows the clock and the system's buttons for a moment. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.insetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }

    /** While the controller test is open, it has everything a controller does. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = model.padTest?.key(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = model.padTest?.motion(event) == true || super.dispatchGenericMotionEvent(event)

    private var dark = true
    private val rest = Handler(Looper.getMainLooper())
    private val pads by lazy { PadWatch(this) { model.engage(it.id, it.name.orEmpty()) } }

    override fun onStart() {
        super.onStart()
        rest.removeCallbacksAndMessages(null)
        Rest.due = false
        player.loud(model.prefs.loud)
        player.set(model.prefs.sounds)
        pads.start()
    }

    /** An Android game that was started from here is in front now. */
    override fun onStop() {
        super.onStop()
        pads.stop()
        model.disengage()
        player.leave()
        StartWindow.follow(this, model.prefs.accent, opens = !model.prefs.away, dark)
        if (!isChangingConfigurations) LauncherIcon.follow(this)
        if (Rest.due) rest.postDelayed({ Rest.now(applicationContext, busy = model.work != null || model.anyBusy) }, 3000)
    }

    override fun onResume() {
        super.onResume()
        model.activity = this
        model.prepare()
        shown(null)
    }

    override fun onDestroy() {
        if (model.activity === this) model.activity = null
        super.onDestroy()
    }

    /** The app's icon while a game runs leads back to the game. */
    private fun shown(opened: Intent?) {
        if (!model.agreed) return
        if (model.running.any { it.homeShown(this, opened) }) return
        opened?.getStringExtra(Model.EXTRA_GAME)?.let(model::playFromOutside)
    }
}
