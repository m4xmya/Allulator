package com.allulator.core

import android.content.Context
import android.content.SharedPreferences
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/**
 * Controllers, set once for every game, whatever runs it. A game's window sends each key through [event] and each movement through
 * [motion] before its engine sees them, so what a button does is the same everywhere; [deadZone] and [rumble] are read where the
 * engine uses its own numbers. Nothing here is chosen: every engine works as it does by itself.
 *
 * Android names buttons by their place, as an Xbox controller has them: BUTTON_A is the bottom one.
 */
object Pads {
    /** "96=97,97=96": the button that is pressed, and the one the game gets. */
    const val MAP = "pad_map"
    /** Percent, or [STANDARD]. */
    const val DEAD_ZONE = "pad_dead_zone"
    /** Percent of what the game asks for. */
    const val RUMBLE = "pad_rumble"
    const val EXCHANGE = "pad_exchange_sticks"
    const val INVERT = "pad_invert_right"
    /** Buttons beyond the usual ones that were pressed in the controller test. */
    const val EXTRA = "pad_extra"

    const val STANDARD = -1
    const val NOTHING = KeyEvent.KEYCODE_UNKNOWN

    /** In the scan code of a key that was changed here. */
    private const val MARK = 0x0A11

    /** @param sony its name on a PlayStation controller, @param cap the same for a small place */
    private class Button(val code: Int, val name: String, val sony: String = name, val cap: String = sony)

    /** The usual buttons that are keys. The triggers are not among them: they are axes. */
    private val USUAL = listOf(
        Button(KeyEvent.KEYCODE_BUTTON_A, "A", "Cross", "\u2715"), Button(KeyEvent.KEYCODE_BUTTON_B, "B", "Circle", "\u25CB"),
        Button(KeyEvent.KEYCODE_BUTTON_X, "X", "Square", "\u25A1"), Button(KeyEvent.KEYCODE_BUTTON_Y, "Y", "Triangle", "\u25B3"),
        Button(KeyEvent.KEYCODE_BUTTON_L1, "LB", "L1"), Button(KeyEvent.KEYCODE_BUTTON_R1, "RB", "R1"),
        Button(KeyEvent.KEYCODE_BUTTON_THUMBL, "Left stick, pressed"), Button(KeyEvent.KEYCODE_BUTTON_THUMBR, "Right stick, pressed"),
        Button(KeyEvent.KEYCODE_BUTTON_SELECT, "View", "Create"), Button(KeyEvent.KEYCODE_BUTTON_START, "Menu", "Options", "\u2630"),
    )
    /** What only a changed button can be, besides the usual ones. */
    private val MORE = listOf(
        Button(KeyEvent.KEYCODE_BUTTON_L2, "LT", "L2"), Button(KeyEvent.KEYCODE_BUTTON_R2, "RT", "R2"),
        Button(KeyEvent.KEYCODE_DPAD_UP, "D-pad up"), Button(KeyEvent.KEYCODE_DPAD_DOWN, "D-pad down"),
        Button(KeyEvent.KEYCODE_DPAD_LEFT, "D-pad left"), Button(KeyEvent.KEYCODE_DPAD_RIGHT, "D-pad right"),
        Button(KeyEvent.KEYCODE_BUTTON_MODE, "Logo button", "PS button"),
    )
    @JvmStatic val usual: List<Int> get() = USUAL.map { it.code }

    // ---- the buttons ----

    /** The number of a pressed button. Android has no name for some extra buttons: those are their scan code, below zero. */
    @JvmStatic fun button(e: KeyEvent): Int = if (e.keyCode == KeyEvent.KEYCODE_UNKNOWN) -e.scanCode else e.keyCode

    /** The names on what is connected: a PlayStation controller's when there is no other kind, else an Xbox controller's. */
    @JvmStatic fun names(): PadNames = connected().map(PlayStation::names).distinct().singleOrNull() ?: PadNames.XBOX

    private fun Button.name(names: PadNames) = when {
        names == PadNames.XBOX -> name
        names == PadNames.DUALSHOCK && code == KeyEvent.KEYCODE_BUTTON_SELECT -> "Share"
        else -> sony
    }

    /** For a small place, such as a picture of the button: the sign on a PlayStation controller. @param xbox "A", "LB" */
    @JvmStatic fun cap(xbox: String): String = names().let { n -> (USUAL + MORE).firstOrNull { it.name == xbox && n != PadNames.XBOX }?.run { if (cap == sony) name(n) else cap } ?: xbox }

    /** The two small buttons in the middle: "View and Menu". */
    @JvmStatic @JvmOverloads fun middle(names: PadNames = names()): String =
        listOf(KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START).joinToString(" and ") { b -> USUAL.first { it.code == b }.name(names) }

    /** In a sentence: "the logo button". */
    @JvmStatic @JvmOverloads fun logo(names: PadNames = names()): String = if (names == PadNames.XBOX) "logo button" else "PS button"

    @JvmStatic @JvmOverloads fun name(ctx: Context, button: Int, names: PadNames = names()): String =
        (USUAL + MORE).firstOrNull { it.code == button }?.name(names) ?: "Extra button ${extra(ctx).indexOf(button).let { if (it < 0) "" else "${it + 1}" }}".trim()

    @JvmStatic fun extra(ctx: Context): List<Int> = SharedDefaults.prefs(ctx).getString(EXTRA, null).orEmpty().split(',').mapNotNull { it.toIntOrNull() }

    /** A button that was pressed in the test. One that is not usual can be set from now on. */
    @JvmStatic fun met(ctx: Context, button: Int) {
        val known = extra(ctx)
        if (button == 0 || button in known || (USUAL + MORE).any { it.code == button } || button == KeyEvent.KEYCODE_BACK || known.size >= 24) return
        SharedDefaults.prefs(ctx).edit().putString(EXTRA, (known + button).joinToString(",")).commit()
    }

    fun parse(text: String): Map<Int, Int> = text.split(',').mapNotNull { pair ->
        val (from, to) = pair.split('=').map { it.trim().toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
        if (from == null || to == null || from == 0 || from == to) null else from to to
    }.toMap()

    fun write(map: Map<Int, Int>): String = map.entries.filter { it.key != it.value }.joinToString(",") { "${it.key}=${it.value}" }

    @Volatile private var read: Pair<String, Map<Int, Int>> = "" to emptyMap()

    @JvmStatic fun map(ctx: Context): Map<Int, Int> {
        val text = SharedDefaults.prefs(ctx).getString(MAP, null).orEmpty()
        val last = read
        return if (last.first == text) last.second else parse(text).also { read = text to it }
    }

    private fun set(ctx: Context, change: (MutableMap<Int, Int>) -> Unit) {
        SharedDefaults.prefs(ctx).edit().putString(MAP, write(map(ctx).toMutableMap().also(change))).commit()
    }

    private fun ofPad(e: KeyEvent) = e.isFromSource(InputDevice.SOURCE_GAMEPAD) || e.isFromSource(InputDevice.SOURCE_JOYSTICK) || KeyEvent.isGamepadButton(e.keyCode)

    /** The key the game gets for this one: the same object when the button was not changed. */
    @JvmStatic fun event(ctx: Context, e: KeyEvent): KeyEvent {
        val map = map(ctx)
        if (map.isEmpty() || isMapped(e) || !ofPad(e)) return e
        val to = map[button(e)] ?: return e
        return KeyEvent(e.downTime, e.eventTime, e.action, to, e.repeatCount, e.metaState, e.deviceId, MARK, e.flags, e.source)
    }

    /** Whether this key was changed here. A trigger made of a button has no axis: only its key says that it is pressed. */
    @JvmStatic fun isMapped(e: KeyEvent): Boolean = e.scanCode == MARK

    /**
     * Whether the button was made to do nothing. The window has to say that it took the key: Android turns a B that nobody took into Back,
     * and that opens the menu.
     */
    @JvmStatic fun isNothing(e: KeyEvent): Boolean = isMapped(e) && e.keyCode == NOTHING

    /** Whether the button was made the logo button, which opens the menu. */
    @JvmStatic fun opensMenu(ctx: Context, e: KeyEvent): Boolean = ofPad(e) && map(ctx)[button(e)] == KeyEvent.KEYCODE_BUTTON_MODE

    // ---- the sticks ----

    /** The movement the game gets for this one: the same object when nothing was changed. */
    @JvmStatic fun motion(ctx: Context, e: MotionEvent): MotionEvent {
        if (!e.isFromSource(InputDevice.SOURCE_JOYSTICK) || e.action != MotionEvent.ACTION_MOVE) return e
        val shared = SharedDefaults.prefs(ctx)
        val exchange = shared.getBoolean(EXCHANGE, false)
        val invert = shared.getBoolean(INVERT, false)
        if (!exchange && !invert) return e
        val device = e.device
        val (rx, ry) = right(device, e.source)
        val at = MotionEvent.PointerCoords().also { e.getPointerCoords(0, it) }
        val who = MotionEvent.PointerProperties().also { e.getPointerProperties(0, it) }
        if (exchange) {
            for ((l, r) in listOf(MotionEvent.AXIS_X to rx, MotionEvent.AXIS_Y to ry)) {
                val left = at.getAxisValue(l)
                at.setAxisValue(l, at.getAxisValue(r))
                at.setAxisValue(r, left)
            }
        }
        if (invert) at.setAxisValue(ry, -at.getAxisValue(ry))
        return MotionEvent.obtain(e.downTime, e.eventTime, e.action, 1, arrayOf(who), arrayOf(at), e.metaState, e.buttonState, e.xPrecision, e.yPrecision, e.deviceId, e.edgeFlags, e.source, e.flags)
    }

    /** The right stick: Z and RZ on most controllers, RX and RY on the rest. */
    @JvmStatic fun right(device: InputDevice?, source: Int): Pair<Int, Int> {
        fun has(axis: Int) = device?.getMotionRange(axis, source) != null
        val other = device != null && !(has(MotionEvent.AXIS_Z) && has(MotionEvent.AXIS_RZ)) && has(MotionEvent.AXIS_RX) && has(MotionEvent.AXIS_RY)
        return if (other) MotionEvent.AXIS_RX to MotionEvent.AXIS_RY else MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ
    }

    /** From 0 to 0.5. [standard]: the engine's own. */
    @JvmStatic fun deadZone(ctx: Context, standard: Float): Float = chosenDeadZone(ctx)?.div(100f) ?: standard

    /** Percent, or null: every engine's own. */
    @JvmStatic fun chosenDeadZone(ctx: Context): Int? = SharedDefaults.prefs(ctx).getInt(DEAD_ZONE, STANDARD).takeIf { it in 0..50 }

    /** One axis of a stick after a dead zone. It still reaches 1 at the edge, and starts at 0 where the dead zone ends. */
    @JvmStatic fun axis(value: Float, zone: Float): Float =
        if (abs(value) <= zone) 0f else ((abs(value) - zone) / (1f - zone)).coerceAtMost(1f) * if (value < 0) -1f else 1f

    // ---- vibration ----

    /** How strong, in percent of what the game asks for. 0: none. */
    @JvmStatic fun rumble(ctx: Context): Int = SharedDefaults.prefs(ctx).getInt(RUMBLE, 100).coerceIn(0, 100)

    // ---- what is connected ----

    /** A real controller. Some phones have a made-up one that no one can hold: its name starts with uinput. */
    @JvmStatic fun isController(d: InputDevice?): Boolean = d != null && !d.isVirtual && !d.name.orEmpty().startsWith("uinput", ignoreCase = true) &&
        (d.supportsSource(InputDevice.SOURCE_GAMEPAD) || d.supportsSource(InputDevice.SOURCE_JOYSTICK) && !d.supportsSource(InputDevice.SOURCE_MOUSE))

    @JvmStatic fun connected(): List<InputDevice> = InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice).filter(::isController)

    // ---- the rows: the same in Allulator's settings and in the menu of every game ----

    @JvmStatic fun settings(ctx: Context): List<Setting> {
        val shared = SharedDefaults.prefs(ctx)
        fun put(change: SharedPreferences.Editor.() -> Unit) { shared.edit().apply(change).commit() }
        val names = names()
        val logo = "The ${logo(names)}"
        return listOf(
            Setting.Page("pad_buttons", "Buttons", "What each button does", if (map(ctx).isEmpty()) "As they are" else "Changed") { listOf(buttons(it)) },
            Setting.Choice(DEAD_ZONE, "Dead zone of the sticks", "How far a stick has to move before the game notices. More of it helps when something moves by itself",
                listOf(Option("$STANDARD", "Standard", "What suits the game's system")) + listOf(0, 5, 10, 15, 20, 25, 30, 40).map { Option("$it", if (it == 0) "None" else "$it %") },
                "${chosenDeadZone(ctx) ?: STANDARD}") { put { putInt(DEAD_ZONE, it.toInt()) } },
            Setting.Toggle(INVERT, "Right stick upside down", "Up looks down, and down looks up", shared.getBoolean(INVERT, false)) { put { putBoolean(INVERT, it) } },
            Setting.Toggle(EXCHANGE, "Exchange the sticks", "The left stick does what the right one does", shared.getBoolean(EXCHANGE, false)) { put { putBoolean(EXCHANGE, it) } },
            Setting.Choice(RUMBLE, "Vibration", "", listOf(Option("0", "Off"), Option("40", "Weak"), Option("70", "Medium"), Option("100", "Full")), "${rumble(ctx)}") { put { putInt(RUMBLE, it.toInt()) } },
            PadFeel.page(),
            Setting.Choice(SharedDefaults.MENU_BUTTON, "Opens the menu in a game", "Back on the phone opens it too", listOf(
                Option("${SharedDefaults.MENU_BOTH}", "$logo, or ${middle(names)} held together"),
                Option("${SharedDefaults.MENU_HOME}", logo),
                Option("${SharedDefaults.MENU_HELD}", "${middle(names)}, held together"),
            ), "${SharedDefaults.menuButton(ctx)}") { put { putInt(SharedDefaults.MENU_BUTTON, it.toInt()) } },
        )
    }

    private val FACE = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_B to KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_X to KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_Y to KeyEvent.KEYCODE_BUTTON_X,
    )

    /** One row for each button, and one that turns the four letters around. */
    @JvmStatic fun buttons(ctx: Context): SettingsSection {
        val map = map(ctx)
        val extra = extra(ctx)
        val face = map.filterKeys { it in FACE }
        val names = names()
        val (a, b, x, y) = USUAL.take(4).map { it.name(names) }
        val what = (USUAL + MORE).map { Option("${it.code}", if (it.code == KeyEvent.KEYCODE_BUTTON_MODE) "Allulator's menu" else it.name(names)) } + Option("$NOTHING", "Nothing")
        return SettingsSection(Topic.CONTROLS, "Buttons", listOf(
            Setting.Choice("pad_face", "$a, $b, $x and $y", if (names == PadNames.XBOX) "For controllers that have the letters in the other places" else "",
                listOf(Option("0", "As they are"), Option("1", "$a with $b, $x with $y")) + if (face.isEmpty() || face == FACE) emptyList() else listOf(Option("2", "Each as set below")),
                if (face.isEmpty()) "0" else if (face == FACE) "1" else "2") { v ->
                when (v) { "0" -> set(ctx) { it.keys -= FACE.keys }; "1" -> set(ctx) { it += FACE } }
            },
        ) + (USUAL.map { it.code } + extra).map { code ->
            // an extra button that was not set does nothing in most games, and Android's own name for it would say nothing
            val own = if (code in extra) listOf(Option("$code", "As it is")) else emptyList()
            Setting.Choice("pad_$code", name(ctx, code, names), "", own + what, "${map[code] ?: code}") { v -> set(ctx) { it[code] = v.toInt() } }
        } + (if (map.isEmpty()) emptyList() else listOf(Setting.Task("pad_reset", "All buttons as they were", confirm = "Every button does what it did at first.") { c, _, _ ->
            set(c) { it.clear() }
            TaskResult.done()
        })), "In every game that Allulator runs itself. Extra buttons, such as those on the back, are here after you pressed them once in Try your controller. " +
            "The names are those of ${if (names == PadNames.XBOX) "an Xbox" else "a PlayStation"} controller.")
    }
}
