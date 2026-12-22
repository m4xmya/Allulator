package com.allulator.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import com.allulator.shell.AllulatorUi
import com.allulator.shell.ui.isDark

/** Allulator's one window. Everything in it is drawn by :shell; what it shows is the [com.allulator.shell.Model] of the process. */
class MainActivity : ComponentActivity() {
    private val model get() = (application as AllulatorApp).model

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.activity = this
        setContent {
            val dark = model.prefs.theme.isDark()
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            AllulatorUi(model, refuse = ::finishAndRemoveTask)
        }
        if (savedInstanceState == null) shown(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        shown(intent)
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
        if (model.agreed) model.running.any { it.homeShown(this, opened) }
    }
}
