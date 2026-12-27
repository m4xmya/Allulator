package com.allulator.retro

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.Process
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import com.allulator.ui.Glyph
import com.allulator.ui.SideButton
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** The window of a running game whose core runs on the host (host/), in a process of its own that ends with the game. */
class RetroActivity : Activity(), SurfaceHolder.Callback, ConsoleHost.Listener {
    private lateinit var game: Game
    internal lateinit var over: Over
        private set
    private val values get() = over.values
    private val main get() = over.main
    private val worker = Executors.newSingleThreadExecutor()

    private var leaving = false
    internal var fast = false
        private set
    private var goOn = false

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val g = intent.getStringExtra(GAME)?.let { Library.find(this, it) }
        if (g == null) { finish(); window.decorView.postDelayed({ Process.killProcess(Process.myPid()) }, 250); return }
        game = g
        goOn = intent.getBooleanExtra(PLACE, false)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(SurfaceView(context).also { it.holder.addCallback(this@RetroActivity) }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        })
        over = Hosted(g)
        over.open(RetroMenu(this, g))
    }

    /** What is over the picture, with the host's core behind it. */
    private inner class Hosted(g: Game) : Over(this@RetroActivity, g, ConsoleHost::nativePad) {
        override fun pause(on: Boolean) = ConsoleHost.nativePause(on)
        override fun look(beside: Boolean) {
            if (started) ConsoleHost.nativeLook(values.int(Values.FILTER), values[Values.SHAPE].toFloatOrNull() ?: 0f, values.on(Values.WHOLE), if (beside) 1f else 0.5f, 0.5f, values.lines())
        }
        override fun follow() { turned(); speed(); if (started) ConsoleHost.nativeSound(values.int(Values.VOLUME) / 100f, values.int(Values.LATENCY)) }
        override fun count(seconds: Float) {
            turned()
            val counts = ConsoleHost.nativeCounts()
            if (seconds > 5f || seconds < 0.2f) return
            fps = (counts shr 32).toInt() / seconds
            pace = ((counts and 0xFFFFFFFFL).toInt() / seconds / ConsoleHost.nativeRate() * 100).roundToInt()
        }
        override fun gpu(): String = ConsoleHost.nativeGpu()
        override var middle: Boolean get() = fast; set(on) { fast(on) }
        override fun middleButton() = if (fast) SLOW else FASTER
        override fun touched(finger: Int, action: Int, x: Float, y: Float) =
            ConsoleHost.nativeTouch(finger, ((x * 2 - 1) * 32767).roundToInt(), ((y * 2 - 1) * 32767).roundToInt(), action != MotionEvent.ACTION_UP)

        /** Android says nothing when the phone is turned from one long side to the other. */
        private fun turned() {
            val now = runCatching { display?.rotation }.getOrNull() ?: return
            if (over.started && now != quarters) { quarters = now; ConsoleHost.nativeTurned(now) }
        }
        private var quarters = -1
    }

    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (::over.isInitialized) over.focus(focus) }
    override fun onResume() { super.onResume(); if (::over.isInitialized) over.resumed() }
    override fun onPause() { super.onPause(); if (::over.isInitialized) over.paused() }

    override fun onStop() {
        super.onStop()
        // Android may end the process while another app is in front.
        if (::over.isInitialized && over.ready && !leaving && values.on(Values.KEEP_PLACE)) worker.execute { keepPlace() }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (!::over.isInitialized) return
        over.close()
        if (over.started && !leaving) { leaving = true; ConsoleHost.nativeQuit() }
    }

    // ---- the game ----

    override fun surfaceCreated(holder: SurfaceHolder) = Unit
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        surface = holder.surface
        if (over.started) { ConsoleHost.nativeSurface(surface); return }
        if (starting) return
        starting = true
        if (!StartFile.packed(game)) { begin(StartFile.of(this, game)); return }
        worker.execute {
            val file = runCatching { StartFile.of(this, game) }.onFailure { note("unpacking ${game.path}: $it") }.getOrNull()
            main.post { if (file != null) begin(file) else if (!leaving) failed("The game could not be unpacked. Is there free space?".toByteArray()) }
        }
    }
    private var surface: Surface? = null
    private var starting = false

    private fun begin(file: File) {
        if (leaving || isFinishing) return
        over.started = true
        // Everything that takes its time is on the game's own thread.
        val c = game.console
        Cheats.write(this, game, values)
        val system = Dirs.system(this, c).apply { mkdirs() }
        val own = Saves(this, game)
        try { Home(this, game).turn() } catch (e: IOException) {
            note("the folder of ${game.id}: $e")
            failed("The game's folder can't be used. Is its storage in the phone, and does it have free space?".toByteArray())
            return
        }
        // These cores put a file of their own beside the save; the others have a whole tree there, with a way to the game's folder in it
        val saves = (if (c in Saves.ONE_FILE) own.base else Dirs.saves(this, c)).apply { mkdirs() }
        val driver = Drivers.of(this, values[Values.DRIVER])
        val libraries = applicationInfo.nativeLibraryDir
        ConsoleHost.nativeStart(this, arrayOf("$libraries/${c.library}", file.path, system.path, saves.path, own.card.path, driver?.first?.path.orEmpty(), driver?.second.orEmpty(),
            libraries, Dirs.log(this).path), values.forCore(), IntArray(c.players) { c.device }, surface)
        over.applyAll()
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) { surface = null; if (over.started) ConsoleHost.nativeSurface(null) }

    override fun ready() {
        val place = States(this, game.id).place
        val load = goOn && place.isFile
        main.post {
            over.ready = true
            over.words.visibility = View.GONE
            cheats()
            over.pauseNow()
            if (load) worker.execute {
                Thread.sleep(300)   // the first pictures: some cores take a state only after them
                val answer = ConsoleHost.nativeLoadState(place.path)
                if (answer.isNotEmpty()) message(answer.toByteArray())
            }
        }
    }

    override fun failed(why: ByteArray) { val text = why.toString(Charsets.UTF_8); main.post {
        if (isFinishing) return@post
        leaving = true
        over.words.visibility = View.GONE
        AlertDialog.Builder(this).setTitle("${game.shown} could not start").setMessage(text).setPositiveButton("OK", null).setOnDismissListener { RetroEnd.noteLeft(this); finish(); end() }.show()
    } }

    /** The core has written everything. A game that ended itself is told like one that was left. */
    override fun ended() { main.post { RetroEnd.noteLeft(this); finish(); end() } }

    /** A core cannot be started twice in one process. */
    private fun end() { main.postDelayed({ Process.killProcess(Process.myPid()) }, 250) }

    override fun message(text: ByteArray) { val t = text.toString(Charsets.UTF_8).trim(); if (t.isNotEmpty()) main.post { over.say(t) } }
    override fun rumble(port: Int, heavy: Int, light: Int) = over.controllers.rumble(port, heavy, light)
    override fun picture(x: Float, y: Float, w: Float, h: Float) { main.post { over.picture(x, y, w, h) } }

    /** Asked when a game begins to listen, and once. Until then, and after a no, it hears nothing. */
    override fun microphone() { main.post {
        if (asked || isFinishing || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return@post
        asked = true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    } }
    private var asked = false

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, answers: IntArray) {
        super.onRequestPermissionsResult(code, permissions, answers)
        if (answers.firstOrNull() == PackageManager.PERMISSION_DENIED) over.say("The game hears nothing. The permission is in Android's settings for Allulator.")
    }

    private fun keepPlace(): Boolean {
        val f = States(this, game.id).place.apply { parentFile?.mkdirs() }
        return ConsoleHost.nativeSaveState(f.path).isEmpty()
    }

    internal fun leave() {
        if (leaving) return
        leaving = true
        RetroEnd.noteLeft(this)
        over.menu.close()
        over.say("Saving", stay = true)
        worker.execute {
            if (over.ready) if (values.on(Values.KEEP_PLACE)) keepPlace() else States(this, game.id).place.delete()
            if (over.started) ConsoleHost.nativeQuit() else main.post { finish(); end() }
            main.postDelayed({ finish(); end() }, 8_000)   // a core that hangs does not hold the person
        }
    }

    internal fun restart() { ConsoleHost.nativeReset() }

    /** A setting was changed in the menu. */
    internal fun told(key: String) {
        when {
            !key.startsWith("al_") -> {
                if (game.console == Console.N3DS) over.applyAll()   // its screens may lie in another way
                ConsoleHost.nativeOptions(values.forCore())
            }
            key == Values.CHEATS || key == Values.GECKO -> cheats()
            else -> over.applyAll()
        }
    }

    private fun speed() { if (over.started) ConsoleHost.nativeSpeed(if (fast) values.int(Values.FAST).toFloat() else 1f) }
    internal fun fast(on: Boolean) { fast = on; speed(); over.middleChanged() }

    private fun cheats() {
        if (game.console.cheatFiles) return
        val text = values[Values.CHEATS]
        val all = if (game.console == Console.PS1 || game.console == Console.PSP) text.lines().map { it.trim() }.filter { it.isNotEmpty() } else Cheats.joined(text)
        if (all.isNotEmpty() || cheated) ConsoleHost.nativeCheats(all.toTypedArray())
        cheated = all.isNotEmpty()
    }
    private var cheated = false

    // ---- touch, keys ----

    override fun onTouchEvent(e: MotionEvent): Boolean = if (::over.isInitialized) over.touch(e) else super.onTouchEvent(e)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = if (!::over.isInitialized) super.dispatchKeyEvent(event) else over.key(event)?.let { super.dispatchKeyEvent(it) } ?: true
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = ::over.isInitialized && over.motion(event) || super.dispatchGenericMotionEvent(event)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (::over.isInitialized) over.back() else finish() }

    companion object {
        const val GAME = "game"
        const val PLACE = "place"
        private val FASTER = SideButton(Glyph.BOLT, "Fast")
        private val SLOW = SideButton(Glyph.BOLT, "Normal")
    }
}
