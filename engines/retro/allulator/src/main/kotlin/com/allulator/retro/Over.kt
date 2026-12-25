package com.allulator.retro

import android.app.Activity
import android.app.GameManager
import android.app.GameState
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.allulator.core.GameMenuSource
import com.allulator.core.PadFeel
import com.allulator.core.Pads
import com.allulator.core.SharedDefaults
import com.allulator.ui.GameMenu
import com.allulator.ui.SideButton
import com.allulator.ui.SideKey
import com.allulator.ui.SideView
import java.io.File
import kotlin.math.roundToInt

/**
 * What lies over the picture of a console's game, the same for every console: the panel beside it, the touch buttons, the numbers, a line
 * of text and the menu, with everything that feeds them. The window ([RetroActivity], [VitaActivity]) brings the picture and the core.
 */
internal abstract class Over(val a: Activity, val game: Game, sink: PadSink) : PadView.Out {
    val values = Values(a, game.console, game.id)
    val main = Handler(Looper.getMainLooper())
    val controllers = Controllers(a, game.console, sink)
    val side: SideView by lazy { Side(a) }
    val pad = PadView(a, game.console, this)
    val numbers: TextView
    val words: TextView
    val view: FrameLayout
    lateinit var menu: GameMenu
        private set
    private val readings = Readings(a)

    /** The core has the game. */
    var started = false
    /** The game runs. */
    var ready = false
    var front = false
    var stopped = false
        private set
    /** What Android was told last: [LOADING], [PLAYING] or [RESTING]. */
    var phase = RESTING
        private set

    /** Pictures a second, and how fast the console runs, in percent: -1 when its core does not say. */
    var fps = 0f
    var pace = -1

    // ---- what the core does ----

    protected abstract fun pause(on: Boolean)
    /** How and where the picture is. [beside] a panel is at its left. */
    protected abstract fun look(beside: Boolean)
    /** Sound, speed, and whatever else follows a setting of Allulator's own. */
    protected abstract fun follow()
    /** Reads [fps] and [pace] for the last [seconds]. */
    protected abstract fun count(seconds: Float)
    protected abstract fun gpu(): String

    /** The round touch button in the middle, and the panel's third one: what it does is the console's. */
    abstract var middle: Boolean
    protected abstract fun middleButton(): SideButton

    /** A finger on the console's own screen. @param finger 0 for the first one, @param action down, move or up, @param x from 0 to 1 over the picture */
    protected open fun touched(finger: Int, action: Int, x: Float, y: Float) = Unit

    // ---- the window ----

    init {
        PadFeel.platform(game.console.look.color)
        val dp = a.resources.displayMetrics.density
        numbers = TextView(a).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setShadowLayer(3 * dp, 0f, 0f, Color.BLACK)
            setPadding((10 * dp).toInt(), (6 * dp).toInt(), (10 * dp).toInt(), 0)
        }
        words = TextView(a).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), (8 * dp).toInt())
            background = GradientDrawable().apply { setColor(0xC0101218.toInt()); cornerRadius = 18 * dp }
        }
        view = FrameLayout(a)
    }

    /** Once, when the window has its picture. */
    fun open(source: GameMenuSource) {
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        a.window.attributes = a.window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        a.window.setDecorFitsSystemWindows(false)
        val whole = { FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
        val small = { at: Int -> FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, at) }
        view.addView(side, whole())
        view.addView(pad, whole())
        view.addView(numbers, small(Gravity.TOP or Gravity.START))
        view.addView(words, small(Gravity.CENTER))
        a.addContentView(view, whole())
        menu = GameMenu.attach(a, source)
        say("${game.shown}\nis starting", stay = true)
        a.getSystemService(InputManager::class.java).registerInputDeviceListener(devices, main)
        applyAll()
        phase(LOADING)
        main.post(tick)
    }

    /** Android, and the phone maker's own power rules, hold back an app that does not say that a game is being played in it. */
    private fun phase(now: Int) {
        if (now == phase) return
        phase = now
        runCatching { a.getSystemService(GameManager::class.java)?.setGameState(GameState(now == LOADING, if (now == PLAYING) GameState.MODE_GAMEPLAY_UNINTERRUPTIBLE else GameState.MODE_NONE)) }
    }

    fun close() {
        phase(RESTING)
        main.removeCallbacksAndMessages(null)
        a.getSystemService(InputManager::class.java).unregisterInputDeviceListener(devices)
    }

    fun focus(on: Boolean) {
        if (!on) { if (started) letGo(); return }
        a.window.insetsController?.run {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }

    fun resumed() { front = true; if (started) { controllers.reread(); applyAll(); pauseNow() }; follows() }
    fun paused() { front = false; if (started) { letGo(); pauseNow() }; follows() }

    private val hush = Runnable { words.visibility = View.GONE }
    fun say(text: String, stay: Boolean = false) {
        main.removeCallbacks(hush)
        words.text = text
        (words.layoutParams as FrameLayout.LayoutParams).gravity = if (stay) Gravity.CENTER else Gravity.TOP or Gravity.CENTER_HORIZONTAL
        words.requestLayout()
        words.visibility = View.VISIBLE
        if (!stay) main.postDelayed(hush, 3_500)
    }

    fun stop(on: Boolean) { stopped = on; pauseNow(); side.refreshState() }
    private fun waits() = !front || stopped || pad.editing || menu.isOpen && values.on(Values.MENU_PAUSES)
    fun pauseNow() { if (started) pause(waits()); follows() }
    private fun follows() = phase(if (!front) RESTING else if (!ready) LOADING else if (waits()) RESTING else PLAYING)

    fun menuShown() { letGo(); controllers.reread(); pauseNow() }
    private fun letGo() { pad.letGo(); for (id in fingers.keys.toList()) finger(id, MotionEvent.ACTION_UP, -1f, -1f); controllers.letGo(); controllers.stop() }

    // ---- what the settings do ----

    /** The phone's keyboard needs the place of the touch buttons. */
    var typing = false; set(on) { field = on; touchLook() }

    /** A panel with buttons of its own waits while the touch buttons are there: they would lie on top of each other. */
    private fun mode() = Rows.sides(a, values).let { if (pad.visibility == View.VISIBLE && SideView.beside(it)) SideView.PATTERN else it }

    fun applyAll() {
        touchLook(); pad.fastOn = middle
        val sides = mode()
        look(SideView.beside(sides)); follow()
        side.setMode(sides)
        (side as Side).under(pad.visibility == View.VISIBLE)
        numbers.visibility = if (Rows.numbers(a, values)) View.VISIBLE else View.GONE
        a.window.attributes = a.window.attributes.apply {
            preferredDisplayModeId = if (!SharedDefaults.maxRefresh(a)) 0 else runCatching { a.display }.getOrNull()?.run { supportedModes.filter { it.physicalWidth == mode.physicalWidth }.maxByOrNull { it.refreshRate }?.modeId } ?: 0
        }
    }

    private fun touchLook() {
        val on = when (values[Values.TOUCH]) { "on" -> true; "off" -> false; else -> Pads.connected().isEmpty() }
        pad.visibility = if ((on || pad.editing) && !typing) View.VISIBLE else View.GONE
        pad.strength = values.int(Values.TOUCH_SEEN) / 100f
        pad.size = values.int(Values.TOUCH_SIZE) / 100f
        pad.tick = values.on(Values.TOUCH_TICK)
    }

    /** What [middle] says has changed. */
    fun middleChanged() { pad.fastOn = middle; side.refreshState() }

    fun editTouch() { menu.close(); pad.edit(); applyAll(); pauseNow() }

    /** Where the picture is in the window, in its pixels. */
    fun picture(x: Float, y: Float, w: Float, h: Float) {
        place = floatArrayOf(x, y, w, h)
        side.setPictureRect(x, y, w, h)
        numbers.translationX = x   // beside a panel the numbers are over the picture
        numbers.translationY = y
        numbers.visibility = if (Rows.numbers(a, values)) View.VISIBLE else View.GONE
    }

    // ---- touch, keys ----

    override fun pad(buttons: Int, sticks: FloatArray) { if (started) controllers.touch(Buttons.onScreen(values, buttons), sticks) }
    override fun beside(x: Float, y: Float): Boolean = side.tap(x, y)
    override fun fast() { middle = !middle }

    private var place = FloatArray(4)
    /** The system's number of each finger on the picture, and ours. */
    private val fingers = HashMap<Int, Int>()

    override fun finger(id: Int, action: Int, x: Float, y: Float) {
        if (!started) return
        val (px, py, w, h) = place
        // One that begins beside the picture is no touch; one that slides off it ends at its edge
        if (action == MotionEvent.ACTION_DOWN) {
            if (x < px || y < py || x >= px + w || y >= py + h) return
            fingers[id] = generateSequence(0) { it + 1 }.first { it !in fingers.values }
        }
        val ours = fingers[id] ?: return
        if (action == MotionEvent.ACTION_UP) fingers -= id
        touched(ours, action, ((x - px) / w).coerceIn(0f, 1f), ((y - py) / h).coerceIn(0f, 1f))
    }

    /** Fingers while the touch buttons are away. The buttons of the panel and the console's own screen can still be touched. */
    fun touch(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (!side.tap(e.getX(i), e.getY(i))) finger(e.getPointerId(i), MotionEvent.ACTION_DOWN, e.getX(i), e.getY(i))
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) finger(e.getPointerId(p), MotionEvent.ACTION_MOVE, e.getX(p), e.getY(p))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> finger(e.getPointerId(i), MotionEvent.ACTION_UP, e.getX(i), e.getY(i))
            MotionEvent.ACTION_CANCEL -> for (id in fingers.keys.toList()) finger(id, MotionEvent.ACTION_UP, e.x, e.y)
        }
        return true
    }

    /** From the menu: presses buttons of the console for a moment, once the game runs again. */
    fun tap(bits: Int) { menu.close(); main.postDelayed({ controllers.also { it.touch(bits, FloatArray(4)) }; main.postDelayed({ controllers.touch(0, FloatArray(4)) }, 120) }, 300) }
    override fun edited() { applyAll(); pauseNow() }

    /** @return whether the key was the menu's or a controller's, else what the window should do with it */
    fun key(event: KeyEvent): KeyEvent? {
        if (menu.key(event)) return null
        val e = Pads.event(a, event)
        if (Pads.isNothing(e)) return null
        return if (!menu.isOpen && started && controllers.key(e)) null else e
    }

    fun motion(event: MotionEvent): Boolean = menu.motion(event) || !menu.isOpen && started && controllers.motion(Pads.motion(a, event))

    fun back() { if (pad.editing) pad.done() else menu.back() }

    private val devices = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = applyAll()
        override fun onInputDeviceRemoved(id: Int) = applyAll()
        override fun onInputDeviceChanged(id: Int) = Unit
    }

    // ---- numbers ----

    private var asked = 0L

    private val tick = object : Runnable {
        override fun run() {
            main.postDelayed(this, 1000)
            if (!ready) return
            val now = System.nanoTime()
            val s = (now - asked) / 1e9f
            asked = now
            count(s)
            if (s > 5f || s < 0.2f) return
            if (numbers.visibility == View.VISIBLE) numbers.text = status().joinToString("   ")
            if (SideView.beside(side.getMode())) (side as Side).read()
            slow()
        }
    }

    private var behind = 0
    private var advised = false

    /** Ten seconds too slow with a GPU that has nothing left: said once, with what helps. A game that waits for the processor gets no wrong advice. */
    private fun slow() {
        val size = Resolution.NATIVE.keys.firstOrNull { it.startsWith(game.console.option) }
        if (advised || phase != PLAYING || size == null || values[size] == Resolution.NATIVE[size]) return
        behind = if (pace in 1..92 && readings.gpuPercent() >= 93) behind + 1 else 0
        if (behind < 10) return
        advised = true
        say("This phone can't draw the game fast enough.\nChoose a lower resolution in the menu.")
    }

    fun status(): List<String> = listOfNotNull("${fps.roundToInt()} FPS", if (pace < 0) null else "$pace%", readings.batteryC()?.let { "${it.roundToInt()} °C" })

    companion object {
        const val RESTING = 0
        const val LOADING = 1
        const val PLAYING = 2
    }

    private inner class Side(ctx: Context) : SideView(ctx, game.console.look) {
        init {
            art.hints = listOf("Menu, up here", "Back on the phone", "Home on a controller")
            art.keys = Buttons.keys(game.console).map { (xbox, what) -> SideKey(Pads.cap(xbox), what) }
            setGameTitle(game.shown)
            Dirs.icon(ctx, game.id).takeIf(File::isFile)?.let { icon(BitmapFactory.decodeFile(it.path)) }
        }
        private fun icon(b: Bitmap?) { art.icon = b; invalidate() }
        override fun buttons() = listOf(MENU, pause(stopped), middleButton(), SIDE)
        override fun pressed(button: Int) {
            when (button) {
                0 -> menu.open()
                1 -> stop(!stopped)
                2 -> middle = !middle
                else -> { values[Values.SIDES] = "${(getMode() + 1) % COUNT}"; applyAll() }
            }
        }
        fun under(buttons: Boolean) { if (art.emblems == buttons) { art.emblems = !buttons; invalidate() } }
        fun read() {
            readings.fill(art.readings)
            art.readings.fps = fps
            art.readings.frameMs = if (fps > 0) 1000 / fps else 0f
            art.readings.driver = gpu()
            art.readings.fresh = true
            art.advance()
            refreshState()
        }
    }
}
