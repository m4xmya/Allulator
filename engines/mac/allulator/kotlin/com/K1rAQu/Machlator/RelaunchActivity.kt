package com.K1rAQu.Machlator

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.allulator.core.Launch
import java.io.File
import kotlin.concurrent.thread

/**
 * Invisible: a game that quit asked for another program of its own ([Relaunch]). Waits for that game's process to end, then starts the
 * program with the asker's data folder and logs folder. MainActivity did this in the original app.
 */
class RelaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A screen the system rebuilt has started its program already.
        if (savedInstanceState != null) finish() else serve(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        serve(intent)
    }

    private fun serve(asked: Intent) {
        val exe = asked.getStringExtra(Relaunch.EXTRA_EXE) ?: return finish()
        val app = applicationContext
        thread(name = "mac-relaunch") {
            val launch = try {
                prepare(app, exe, asked)
            } catch (e: Exception) {
                StoreLog.i("MLR_STORE", "relaunch of $exe failed: $e")
                Launch.Blocked("The game's other program could not be started.")
            }
            runOnUiThread {
                if (!isDestroyed) when (launch) {
                    is Launch.Start -> launch.run.run(this)
                    is Launch.Blocked -> Toast.makeText(this, launch.reason, Toast.LENGTH_LONG).show()
                    else -> Unit
                }
                finish()
            }
        }
    }

    private fun prepare(app: android.content.Context, exe: String, asked: Intent): Launch {
        L10n.english(this)
        // The game may still be saving: up to 30 s.
        var tries = 0
        while (GameRemoval.gameRunning(app) && tries++ < 100) Thread.sleep(300)
        val e = GameLibrary.forProgram(app, exe, asked.getStringExtra(Relaunch.EXTRA_FROM))
            ?: return Launch.Blocked("The game asked for ${File(exe).name}, which can't be opened.")
        val from = MacLaunch.Asked(File(exe), asked.getStringArrayExtra(Relaunch.EXTRA_ARGS) ?: emptyArray(),
            asked.getStringExtra(Relaunch.EXTRA_DATA_DIR)?.takeIf { it.isNotEmpty() }?.let { File(it) },
            asked.getStringExtra(Relaunch.EXTRA_LOG_DIR)?.takeIf { it.isNotEmpty() }?.let { File(it) }?.takeIf { it.isDirectory })
        StoreLog.i("MLR_STORE", "relaunch: ${e.name} (${e.appDir}) with ${from.args.size} arguments, data ${from.data ?: "its own"}")
        return MacBridge.withGame(app, e.id) { MacLaunch.play(app, it, asked = from) } ?: Launch.Blocked("The game asked for another program, which can't be opened.")
    }
}
