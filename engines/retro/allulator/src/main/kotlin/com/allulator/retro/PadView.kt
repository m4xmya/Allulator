package com.allulator.retro

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** The buttons of a libretro controller, by their bit. */
internal object Bit {
    const val CROSS = 0; const val SQUARE = 1; const val SELECT = 2; const val START = 3; const val UP = 4; const val DOWN = 5; const val LEFT = 6; const val RIGHT = 7
    const val CIRCLE = 8; const val TRIANGLE = 9; const val L1 = 10; const val R1 = 11; const val L2 = 12; const val R2 = 13; const val L3 = 14; const val R3 = 15
}

/**
 * The touch buttons over the game. Each can be moved, sized and hidden by itself ([edit]); where they are is kept for each console and each
 * shape of the screen.
 */
internal class PadView(ctx: Context, private val console: Console, private val out: Out) : View(ctx) {
    interface Out {
        /** @param sticks left x, left y, right x, right y, -1 to 1 */
        fun pad(buttons: Int, sticks: FloatArray)
        /** A touch that is on no button. @return whether something was there */
        fun beside(x: Float, y: Float): Boolean
        /** A finger that is on nothing, for a console whose own screen can be touched. @param action MotionEvent's: down, move or up */
        fun finger(id: Int, action: Int, x: Float, y: Float) = Unit
        /** The round button in the middle. */
        fun fast()
        fun edited()
    }

    enum class Kind { ROUND, SHOULDER, SMALL, STICK, DPAD, FAST }

    /** @param side -1 from the left edge, 0 from the middle, 1 from the right edge, @param dx [dy] units from there and from the bottom, @param r units */
    class Control(val key: String, val kind: Kind, val bit: Int, val label: String, val side: Int, val dx: Float, val dy: Float, val r: Float) {
        var x = 0f; var y = 0f; var size = 0f
        /** What the person changed: units from its place, a factor, and whether it is there. */
        var mx = 0f; var my = 0f; var scale = 1f; var hidden = false
    }

    private var controls = layoutOf(console)
    /** Whether the second pair of shoulder buttons and the clicks of the sticks are there, on a console that has them only sometimes. */
    var more = true; set(on) { if (field == on) return; field = on; letGo(); controls = layoutOf(console, on); read(); place() }
    private val store = Store.of(ctx, "touch_${console.key}")
    private var shape = ""
    private var unit = 1f
    var strength = 0.6f; set(v) { field = v; invalidate() }
    var size = 1f; set(v) { field = v; place() }
    var tick = true
    var fastOn = false; set(v) { field = v; invalidate() }

    /** Which control each finger holds. */
    private val held = HashMap<Int, Control>()
    private val at = HashMap<Int, Pair<Float, Float>>()
    /** The fingers that are on no button. */
    private val loose = HashSet<Int>()
    private var bits = 0
    private val sticks = FloatArray(4)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val box = RectF()
    private val path = Path()

    // ---- where they are ----

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); place() }

    private fun place() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0 || h <= 0) return
        val dm = resources.displayMetrics
        // 1/135 of an inch where the screen says its size rightly: the same size for the thumbs on every phone
        val inch = (dm.xdpi + dm.ydpi) / 2 / 135f
        val dp = if (inch > dm.density * 0.6f && inch < dm.density * 1.6f) inch else dm.density
        unit = dp * min(1f, h / dp / 360f).coerceAtMost(w / dp / (if (w > h) 640f else 400f)).coerceAtLeast(0.3f)
        val now = "${(w / dp / 40).roundToInt()}x${(h / dp / 40).roundToInt()}"
        if (now != shape) { shape = now; read() }
        for (c in controls) {
            val from = when (c.side) { -1 -> 0f; 0 -> w / 2; else -> w }
            c.size = c.r * unit * size * c.scale
            c.x = (from + (c.dx * (1 + (size - 1) * 0.6f) + c.mx) * unit).coerceIn(c.size * 0.5f, w - c.size * 0.5f)
            c.y = (h - (c.dy * (1 + (size - 1) * 0.6f) - c.my) * unit).coerceIn(c.size * 0.5f, h - c.size * 0.5f)
        }
        invalidate()
    }

    private fun read() { for (c in controls) {
        val v = store["$shape ${c.key}"]?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size == 4 }
        c.mx = v?.get(0) ?: 0f; c.my = v?.get(1) ?: 0f; c.scale = v?.get(2)?.coerceIn(0.4f, 3f) ?: 1f; c.hidden = v?.get(3) == 1f
    } }

    private fun write() = store.put(controls.associate { c ->
        "$shape ${c.key}" to if (c.mx == 0f && c.my == 0f && c.scale == 1f && !c.hidden) null else "${c.mx} ${c.my} ${c.scale} ${if (c.hidden) 1 else 0}"
    })

    // ---- playing ----

    private fun under(x: Float, y: Float): List<Control> = controls.filter { !it.hidden && hypot(x - it.x, y - it.y) <= it.size * reach(it) }
    private fun reach(c: Control) = when (c.kind) { Kind.STICK -> 1.35f; Kind.DPAD -> 1.2f; Kind.SMALL, Kind.FAST -> 1.6f; Kind.SHOULDER -> 1.3f; else -> 1.25f }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editing) return edit(e)
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(i); val y = e.getY(i)
                val c = under(x, y).minByOrNull { hypot(x - it.x, y - it.y) / it.size }
                if (c == null) {
                    if (!out.beside(x, y)) {
                        if (console != Console.VITA) return e.actionMasked != MotionEvent.ACTION_DOWN
                        loose += e.getPointerId(i)
                        out.finger(e.getPointerId(i), MotionEvent.ACTION_DOWN, x, y)
                    }
                } else if (c.kind == Kind.FAST) { buzz(); out.fast() } else { held[e.getPointerId(i)] = c }
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) if (e.getPointerId(p) in loose) out.finger(e.getPointerId(p), MotionEvent.ACTION_MOVE, e.getX(p), e.getY(p))
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(i)
                held.remove(id); at.remove(id)
                if (loose.remove(id)) out.finger(id, MotionEvent.ACTION_UP, e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_CANCEL -> { held.clear(); at.clear(); lift() }
        }
        for (p in 0 until e.pointerCount) if (e.getPointerId(p) in held) at[e.getPointerId(p)] = e.getX(p) to e.getY(p)
        send()
        return true
    }

    private fun send() {
        var now = 0
        sticks.fill(0f)
        for ((id, c) in held) {
            val (x, y) = at[id] ?: continue
            val dx = (x - c.x) / c.size
            val dy = (y - c.y) / c.size
            when (c.kind) {
                Kind.STICK -> {
                    val far = hypot(dx, dy).coerceAtLeast(1f)
                    sticks[c.bit] = dx / far
                    sticks[c.bit + 1] = dy / far
                }
                Kind.DPAD -> if (hypot(dx, dy) > 0.2f) {
                    val turn = ((Math.toDegrees(atan2(dy, dx).toDouble()) + 382.5) % 360 / 45).toInt()   // eight directions, right first
                    if (turn in listOf(7, 0, 1)) now = now or (1 shl Bit.RIGHT)
                    if (turn in 1..3) now = now or (1 shl Bit.DOWN)
                    if (turn in 3..5) now = now or (1 shl Bit.LEFT)
                    if (turn in 5..7) now = now or (1 shl Bit.UP)
                }
                // A thumb between two buttons presses both, and one that slides over takes the next one along.
                else -> for (b in under(x, y)) if (b.kind == c.kind || b == c) now = now or (1 shl b.bit)
            }
        }
        if (tick && now and bits.inv() != 0) buzz()
        if (now != bits || held.values.any { it.kind == Kind.STICK } || moved) out.pad(now, sticks)
        moved = held.values.any { it.kind == Kind.STICK }
        bits = now
        invalidate()
    }

    private var moved = false
    private fun buzz() { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }

    /** Every button is let go of. */
    fun letGo() { held.clear(); at.clear(); lift(); send() }
    private fun lift() { val all = loose.toList(); loose.clear(); for (id in all) out.finger(id, MotionEvent.ACTION_UP, -1f, -1f) }

    override fun onVisibilityChanged(view: View, visibility: Int) { super.onVisibilityChanged(view, visibility); if (visibility != VISIBLE) letGo() }

    // ---- moving them ----

    var editing = false
        private set
    private var chosen: Control? = null
    private var grab = 0f to 0f
    private var apart = 0f
    private var before = 1f
    private var pressed = -1
    private val tools = List(TOOLS.size) { RectF() }

    fun edit() { letGo(); editing = true; chosen = null; invalidate() }

    private fun edit(e: MotionEvent): Boolean {
        val c = chosen
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = tools.indexOfFirst { it.contains(e.x, e.y) }
                if (pressed < 0) {
                    chosen = controls.filter { hypot(e.x - it.x, e.y - it.y) <= it.size * 1.3f }.minByOrNull { hypot(e.x - it.x, e.y - it.y) }
                    chosen?.let { grab = e.x - it.x to e.y - it.y }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (c != null) { apart = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); before = c.scale }
            MotionEvent.ACTION_MOVE -> if (c != null && pressed < 0) {
                if (e.pointerCount > 1 && apart > 0) c.scale = (before * hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)) / apart).coerceIn(0.4f, 3f)
                else if (apart == 0f) {
                    c.mx += (e.x - grab.first - c.x) / unit
                    c.my += (e.y - grab.second - c.y) / unit
                }
                place()
            }
            MotionEvent.ACTION_UP -> {
                if (pressed >= 0 && tools[pressed].contains(e.x, e.y)) tool(pressed)
                pressed = -1
                apart = 0f
                write()
            }
            MotionEvent.ACTION_CANCEL -> { pressed = -1; apart = 0f; write() }
        }
        invalidate()
        return true
    }

    private fun tool(i: Int) {
        val c = chosen
        when (i) {
            0 -> c?.run { scale = (scale - 0.1f).coerceAtLeast(0.4f) }
            1 -> c?.run { scale = (scale + 0.1f).coerceAtMost(3f) }
            2 -> c?.run { hidden = !hidden }
            3 -> (if (c != null) listOf(c) else controls).forEach { it.mx = 0f; it.my = 0f; it.scale = 1f; it.hidden = false }
            4 -> done()
        }
        place()
    }

    fun done() { if (!editing) return; editing = false; chosen = null; write(); invalidate(); out.edited() }

    // ---- how they look ----

    override fun onDraw(canvas: Canvas) {
        for (c in controls) if (!c.hidden || editing) draw(canvas, c)
        if (editing) drawTools(canvas)
    }

    private fun shade(of: Float) = ((if (editing) maxOf(strength, 0.6f) else strength) * of * 255).toInt().coerceIn(0, 255)

    private fun draw(k: Canvas, c: Control) {
        val on = when (c.kind) { Kind.STICK, Kind.DPAD -> held.containsValue(c); Kind.FAST -> fastOn; else -> bits shr c.bit and 1 == 1 }
        val dim = if (c.hidden) 0.35f else 1f
        val r = c.size
        fill.color = if (on) argb(shade(0.55f * dim), 0xFFFFFF) else argb(shade(0.42f * dim), 0x14161C)
        line.color = argb(shade(0.85f * dim), if (editing && c == chosen) console.look.color else 0xFFFFFF)
        line.strokeWidth = unit * (if (editing && c == chosen) 3f else 1.6f)
        when (c.kind) {
            Kind.SHOULDER -> { box.set(c.x - r * 1.15f, c.y - r * 0.68f, c.x + r * 1.15f, c.y + r * 0.68f); k.drawRoundRect(box, r * 0.45f, r * 0.45f, fill); k.drawRoundRect(box, r * 0.45f, r * 0.45f, line) }
            Kind.DPAD -> dpad(k, c, dim)
            else -> { k.drawCircle(c.x, c.y, r, fill); k.drawCircle(c.x, c.y, r, line) }
        }
        when (c.kind) {
            Kind.STICK -> {
                val far = r * 0.62f
                val x = c.x + (if (held.containsValue(c)) sticks[c.bit] else 0f) * far
                val y = c.y + (if (held.containsValue(c)) sticks[c.bit + 1] else 0f) * far
                fill.color = argb(shade(0.5f * dim), 0xFFFFFF)
                k.drawCircle(x, y, r * 0.42f, fill)
            }
            Kind.DPAD -> Unit
            Kind.ROUND -> face(k, c, dim)
            else -> {
                text.color = argb(shade(dim), if (on) 0x14161C else 0xFFFFFF)
                text.textSize = r * (if (c.label.length > 2) 0.62f else 0.8f)
                k.drawText(c.label, c.x, c.y - (text.ascent() + text.descent()) / 2, text)
            }
        }
    }

    private fun dpad(k: Canvas, c: Control, dim: Float) {
        val r = c.size
        val a = r * 0.34f
        path.rewind()
        for ((x, y) in listOf(-a to -r, a to -r, a to -a, r to -a, r to a, a to a, a to r, -a to r, -a to a, -r to a, -r to -a, -a to -a)) if (path.isEmpty) path.moveTo(c.x + x, c.y + y) else path.lineTo(c.x + x, c.y + y)
        path.close()
        fill.color = argb(shade(0.42f * dim), 0x14161C)
        k.drawPath(path, fill)
        fill.color = argb(shade(0.6f * dim), 0xFFFFFF)
        for ((bit, x, y) in listOf(Triple(Bit.UP, 0f, -1f), Triple(Bit.DOWN, 0f, 1f), Triple(Bit.LEFT, -1f, 0f), Triple(Bit.RIGHT, 1f, 0f)))
            if (bits shr bit and 1 == 1 && held.containsValue(c)) k.drawCircle(c.x + x * r * 0.66f, c.y + y * r * 0.66f, a * 0.8f, fill)
        k.drawPath(path, line)
    }

    /** Four plain shapes, each in a color of its own. */
    private fun face(k: Canvas, c: Control, dim: Float) {
        val s = c.size * 0.42f
        line.color = argb(shade(dim), when (c.bit) { Bit.CROSS -> 0x9DB8FF; Bit.CIRCLE -> 0xFF9A9A; Bit.SQUARE -> 0xF2A8E0; else -> 0x8FE3B4 })
        line.strokeWidth = c.size * 0.1f
        when (c.bit) {
            Bit.CROSS -> { k.drawLine(c.x - s * 0.8f, c.y - s * 0.8f, c.x + s * 0.8f, c.y + s * 0.8f, line); k.drawLine(c.x + s * 0.8f, c.y - s * 0.8f, c.x - s * 0.8f, c.y + s * 0.8f, line) }
            Bit.CIRCLE -> k.drawCircle(c.x, c.y, s, line)
            Bit.SQUARE -> k.drawRect(c.x - s * 0.85f, c.y - s * 0.85f, c.x + s * 0.85f, c.y + s * 0.85f, line)
            else -> { path.rewind(); path.moveTo(c.x, c.y - s * 1.05f); path.lineTo(c.x + s, c.y + s * 0.7f); path.lineTo(c.x - s, c.y + s * 0.7f); path.close(); k.drawPath(path, line) }
        }
    }

    private fun drawTools(k: Canvas) {
        val w = 78 * unit; val h = 38 * unit; val gap = 6 * unit
        var x = width / 2f - (TOOLS.size * w + (TOOLS.size - 1) * gap) / 2
        val y = height * 0.42f
        text.textSize = 13 * unit
        for ((i, name) in TOOLS.withIndex()) {
            tools[i].set(x, y, x + w, y + h)
            fill.color = argb(235, if (i == TOOLS.lastIndex) console.look.color else 0x2A2D36)
            k.drawRoundRect(tools[i], h / 2, h / 2, fill)
            text.color = argb(if (i < 3 && chosen == null) 110 else 255, if (i == TOOLS.lastIndex) 0x14161C else 0xFFFFFF)
            k.drawText(if (i == 2 && chosen?.hidden == true) "Show" else if (i == 3 && chosen == null) "Reset all" else name, tools[i].centerX(), tools[i].centerY() - (text.ascent() + text.descent()) / 2, text)
            x += w + gap
        }
        text.color = argb(255, 0xFFFFFF)
        k.drawText(if (chosen == null) "Drag a button to move it. Touch it to size or hide it." else "Two fingers size it too.", width / 2f, y - 14 * unit, text)
    }

    companion object {
        private val TOOLS = listOf("Smaller", "Bigger", "Hide", "Reset", "Done")

        private fun argb(a: Int, rgb: Int) = (a shl 24) or (rgb and 0xFFFFFF)

        /** Where a console's buttons are by themselves, for two thumbs. */
        fun layoutOf(console: Console, more: Boolean = true): List<Control> {
            val psp = console == Console.PSP
            val two = console.small && !(console == Console.VITA && more)   // shoulder buttons
            val l = if (console.small) "L" else "L1"
            val r = if (console.small) "R" else "R1"
            fun face(key: String, bit: Int, x: Float, y: Float) = Control(key, Kind.ROUND, bit, "", 1, -96 + x * 47, 196 + y * 47, 27f)
            return listOfNotNull(
                Control("dpad", Kind.DPAD, 0, "", -1, 96f, 196f, 64f),
                Control("left", Kind.STICK, 0, "", -1, if (psp) 122f else 196f, 74f, 52f),
                face("triangle", Bit.TRIANGLE, 0f, 1f), face("circle", Bit.CIRCLE, 1f, 0f), face("cross", Bit.CROSS, 0f, -1f), face("square", Bit.SQUARE, -1f, 0f),
                if (psp) null else Control("right", Kind.STICK, 2, "", 1, -196f, 74f, 52f),
                Control("l1", Kind.SHOULDER, Bit.L1, l, -1, 62f, if (two) 324f else 292f, 30f),
                Control("r1", Kind.SHOULDER, Bit.R1, r, 1, -62f, if (two) 324f else 292f, 30f),
                if (two) null else Control("l2", Kind.SHOULDER, Bit.L2, "L2", -1, 62f, 336f, 30f),
                if (two) null else Control("r2", Kind.SHOULDER, Bit.R2, "R2", 1, -62f, 336f, 30f),
                if (two) null else Control("l3", Kind.SMALL, Bit.L3, "L3", -1, 84f, 74f, 20f),
                if (two) null else Control("r3", Kind.SMALL, Bit.R3, "R3", 1, -84f, 74f, 20f),
                Control("select", Kind.SMALL, Bit.SELECT, "SEL", 0, -52f, 30f, 19f),
                Control("start", Kind.SMALL, Bit.START, "STA", 0, 52f, 30f, 19f),
                if (console == Console.VITA) Control("back", Kind.FAST, -1, "BACK", 0, 0f, 30f, 19f) else Control("fast", Kind.FAST, -1, "\u00BB", 0, 0f, 30f, 17f),
            )
        }
    }
}
