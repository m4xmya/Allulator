package com.allulator.retro

import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RelativeLayout
import android.widget.TextView
import com.allulator.ui.Glyph
import com.allulator.ui.SideButton
import com.allulator.vita.VitaCore
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt
import org.vita3k.emulator.Emulator
import org.vita3k.emulator.NativeLib
import org.vita3k.emulator.data.EmulatorConfig
import org.vita3k.emulator.data.NativeImeState

/** The window of a running PS Vita game. Its core brings the window itself ([Emulator]); what lies over the picture is every console's ([Over]). */
class VitaActivity : Emulator() {
    private lateinit var game: Game
    internal lateinit var over: Over
        private set
    private val worker = Executors.newSingleThreadExecutor()

    @Volatile private var leaving = false
    @Volatile private var ran = false
    @Volatile private var since = 0L
    /** Fingers on the picture are on the back of the console. */
    internal var back = false
        private set
    private var picture = floatArrayOf(0f, 0f, 1f, 1f)
    private lateinit var typed: TextView
    private lateinit var typing: View

    override fun onCreate(saved: Bundle?) {
        val g = intent.getStringExtra(RetroActivity.GAME)?.let { Library.find(this, it) }
        // SDL starts its thread as soon as there is a surface: what it asks for must be there before
        if (g != null) game = g
        super.onCreate(saved)
        if (g == null || mBrokenLibraries) { if (g == null) { finish(); end() }; return }
        window.decorView.setBackgroundColor(Color.BLACK)
        VitaCore.listener = VitaCore.Rumble { port, heavy, light -> over.controllers.rumble(port, heavy, light) }
        over = Own(g)
        over.open(VitaMenu(this, g))
        over.view.addView(strip(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        over.view.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) over.main.post { over.applyAll() } }
        over.main.post(wait)
    }

    private inner class Own(g: Game) : Over(this@VitaActivity, g, { port, bits, lx, ly, rx, ry, l2, r2 -> VitaCore.pad(port, bits, lx, ly, rx, ry, l2, r2) }) {
        override fun pause(on: Boolean) { NativeLib.setPauseReasonEnabled(NativeLib.PAUSE_REASON_USER, on) }
        override fun look(beside: Boolean) = place(beside)
        override fun follow() { pad.more = values["vita3k_pstvMode"] == "true" }
        override fun count(seconds: Float) { fps = VitaCore.fps().toFloat() }
        override fun gpu(): String = VitaCore.gpu()
        override var middle: Boolean get() = back; set(on) { back(on) }
        override fun middleButton() = if (back) FRONT else BACK
        override fun touched(finger: Int, action: Int, x: Float, y: Float) = onNativeTouch(TOUCH, finger, action, x, y, 1f)
    }

    // ---- the picture ----

    /** The core fills the surface it gets, so the surface has the picture's shape and place. */
    private fun place(beside: Boolean) {
        val w = over.view.width.toFloat()
        val h = over.view.height.toFloat()
        if (w <= 0 || h <= 0) return
        val r = rectangle(w, h, over.values[Values.SHAPE].toFloatOrNull() ?: 0f, over.values.on(Values.WHOLE), beside)
        if (r.contentEquals(picture)) return
        picture = r
        mSurface.layoutParams = RelativeLayout.LayoutParams(r[2].roundToInt(), r[3].roundToInt()).apply { leftMargin = r[0].roundToInt(); topMargin = r[1].roundToInt() }
        over.picture(r[0], r[1], r[2], r[3])
    }

    // ---- the game ----

    /** SDL's thread. */
    override fun prepare(): Boolean {
        val v = Values(this, Console.VITA, game.id)
        try { Home(this, game).turn() } catch (e: java.io.IOException) {
            note("the folder of ${game.id}: $e")
            fail("could not start", "The game's folder can't be used. Is its storage in the phone, and does it have free space?")
            return false
        }
        if (!NativeLib.init(Dirs.vita(this).apply { mkdirs() }.path)) { fail("could not start", "The PS Vita engine could not get ready. Is there free space on the phone?"); return false }
        NativeLib.prepareFrontend()
        val config = VitaConfig.of(this, v)
        NativeLib.saveSettings(null, config)
        // The core takes another rate of the screen only from the settings of one game.
        if (config.vblankRate != EmulatorConfig().vblankRate) NativeLib.saveSettings(game.serial, config)
        else if (NativeLib.hasCustomConfig(game.serial)) NativeLib.deleteCustomConfig(game.serial)
        writeCheats(v)
        VitaCore.cheats(true)
        return true
    }

    override fun getArguments(): Array<String> = arrayOf("-r", game.serial)

    override fun ended(code: Int) {
        // The core gives no reason for a game that broke off, only its log does. One that is over in seconds was not left by the person
        if (!leaving) {
            if (!ran) fail("could not start", "The PS Vita engine could not start it. Files of the game may be missing, or it needs something that this engine does not have yet.")
            else if (SystemClock.elapsedRealtime() - since < AT_ONCE) fail("closed by itself", "It ended right after it started. It may need something that the PS Vita engine does not have yet.")
        }
        RetroEnd.noteLeft(this)
        runOnUiThread { finish(); end() }
        if (!leaving) Thread.sleep(500)
    }

    /** Tells it and waits until it was read: SDL closes the window when its thread ends. */
    private fun fail(what: String, why: String) {
        val read = CountDownLatch(1)
        runOnUiThread {
            if (isFinishing) { read.countDown(); return@runOnUiThread }
            over.words.visibility = View.GONE
            AlertDialog.Builder(this).setTitle("${game.shown} $what").setMessage(why).setPositiveButton("OK", null).setOnDismissListener { read.countDown() }.show()
        }
        read.await()
        RetroEnd.noteLeft(this)
        runOnUiThread { finish(); end() }
    }

    private val wait = object : Runnable {
        override fun run() {
            if (leaving || isFinishing) return
            if (!VitaCore.running()) { over.main.postDelayed(this, 200); return }
            since = SystemClock.elapsedRealtime()
            ran = true
            over.started = true
            over.ready = true
            over.words.visibility = View.GONE
            VitaCore.back(back)
            over.applyAll()
            over.pauseNow()
        }
    }

    /** One game for each process: its core keeps its state in globals. */
    private fun end() { window.decorView.postDelayed({ Process.killProcess(Process.myPid()) }, 250) }

    internal fun leave() {
        if (leaving) return
        leaving = true
        RetroEnd.noteLeft(this)
        over.menu.close()
        over.say("Closing", stay = true)
        worker.execute { NativeLib.setPauseReasonEnabled(NativeLib.PAUSE_REASON_USER, false); NativeLib.requestAppQuit() }
        over.main.postDelayed({ finish(); end() }, 8_000)   // a core that hangs does not hold the person
    }

    internal fun restart() { over.menu.close(); worker.execute { NativeLib.requestAppRelaunch(game.serial, "", emptyArray(), false) } }

    internal fun back(on: Boolean) { back = on; if (over.started) VitaCore.back(on); over.middleChanged() }

    /** A setting was changed in the menu. */
    internal fun told(key: String) {
        if (key == Values.CHEATS) worker.execute { writeCheats(over.values); if (ran) VitaCore.cheats(true) }
        if (!key.startsWith("al_") || key in VitaConfig.OURS) worker.execute { if (ran) NativeLib.saveSettings(null, VitaConfig.of(this, over.values)) }
        over.applyAll()
    }

    /** The core reads them from a file with the game's number. */
    private fun writeCheats(v: Values) {
        val f = Dirs.vitaCheats(this, game.serial)
        val text = v[Values.CHEATS].trim()
        runCatching { if (text.isEmpty()) f.delete() else f.writeSafely((text + "\n").toByteArray()) }.onFailure { note("cheats: $it") }
    }

    // ---- typing ----

    private fun strip(): View {
        val dp = resources.displayMetrics.density
        typed = TextView(this).apply { setTextColor(Color.WHITE); textSize = 16f; maxLines = 3; setPadding((14 * dp).toInt(), (10 * dp).toInt(), (14 * dp).toInt(), (10 * dp).toInt()) }
        val done = TextView(this).apply {
            text = "Done"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(0xFF14161C.toInt())
            setPadding((18 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply { setColor(game.console.look.color); cornerRadius = 18 * dp }
            setOnClickListener { completeImeFromKeyboard(null) }
        }
        typing = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xE0101218.toInt())
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), (6 * dp).toInt())
            addView(typed, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(done)
            visibility = View.GONE
        }
        return typing
    }

    /** In landscape the phone's keyboard can hide the whole game, so what was typed is shown above it. The game's own dialog shows it itself. */
    override fun typed(state: NativeImeState?) {
        if (!::typing.isInitialized) return
        val there = state != null && state.sceImeActive && !state.dialogActive
        typing.visibility = if (there && !covered()) View.VISIBLE else View.GONE
        if (there) typed.text = state!!.text.let { t -> val at = state.caretIndex.coerceIn(0, t.length); t.substring(0, at) + "|" + t.substring(at) }
    }

    override fun keyboard(there: Boolean) { if (::over.isInitialized) { over.typing = there; if (!there) typing.visibility = View.GONE } }
    override fun covered(): Boolean = ::over.isInitialized && (over.menu.isOpen || over.pad.editing)
    override fun menuWanted() { if (::over.isInitialized) over.menu.open() }

    internal fun menuShown(open: Boolean) { if (open) typingWaits(); over.menuShown(); if (!open) typingGoesOn() }

    // ---- the window ----

    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (::over.isInitialized) over.focus(focus) }
    override fun onResume() { super.onResume(); if (::over.isInitialized) over.resumed() }
    override fun onPause() { if (::over.isInitialized) over.paused(); super.onPause() }
    override fun onDestroy() { if (::over.isInitialized) over.close(); super.onDestroy(); if (::over.isInitialized) Process.killProcess(Process.myPid()) }

    /** With the touch buttons away, the panel's own buttons still work. */
    override fun onTouchEvent(e: MotionEvent): Boolean = ::over.isInitialized && e.actionMasked == MotionEvent.ACTION_DOWN && over.side.tap(e.x, e.y) || super.onTouchEvent(e)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = if (!::over.isInitialized) super.dispatchKeyEvent(event) else over.key(event)?.let { super.dispatchKeyEvent(it) } ?: true
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean = ::over.isInitialized && over.motion(event) || super.dispatchGenericMotionEvent(event)

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (::over.isInitialized) over.back() else finish() }

    companion object {
        /** A number for the touch screen that no real one has. */
        private const val TOUCH = 7001
        private const val AT_ONCE = 15_000L
        private val BACK = SideButton(Glyph.POCKET, "Back")
        private val FRONT = SideButton(Glyph.POCKET, "Front")

        /** Left, top, width and height of the picture. @param shape 0 as the console has it, -1 the whole window, else width by height */
        internal fun rectangle(w: Float, h: Float, shape: Float, whole: Boolean, beside: Boolean): FloatArray {
            val aspect = if (shape < 0) w / h else if (shape == 0f) 960f / 544 else shape
            var ph = min(h, w / aspect)
            var pw = ph * aspect
            if (whole && shape >= 0) (ph / 544).toInt().takeIf { it >= 1 }?.let { ph = 544f * it; pw = ph * aspect }
            return floatArrayOf(if (beside) w - pw else ((w - pw) / 2).roundToInt().toFloat(), ((h - ph) / 2).roundToInt().toFloat(), pw.roundToInt().toFloat(), ph.roundToInt().toFloat())
        }
    }
}
