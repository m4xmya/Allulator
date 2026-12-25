package com.allulator.retro

import com.allulator.retro.PadView.Control
import com.allulator.retro.PadView.Kind

/** The buttons of a libretro controller, by their bit. The names are those of a PlayStation's: [CROSS] is the lowest of the four. */
internal object Bit {
    const val CROSS = 0; const val SQUARE = 1; const val SELECT = 2; const val START = 3; const val UP = 4; const val DOWN = 5; const val LEFT = 6; const val RIGHT = 7
    const val CIRCLE = 8; const val TRIANGLE = 9; const val L1 = 10; const val R1 = 11; const val L2 = 12; const val R2 = 13; const val L3 = 14; const val R3 = 15
}

/** What each console's controller has: on the screen, on a controller, and what the panel beside the picture calls it. */
internal object Buttons {
    /**
     * What a button of an Xbox controller, given by its place, is there. Its A is the lowest one, and that is the console's lowest one too:
     * only the GameCube's have no such places, so there each letter is the same letter.
     */
    fun bit(console: Console, bit: Int): Int = if (console != Console.GAMECUBE) bit else when (bit) {
        Bit.CROSS -> Bit.CIRCLE; Bit.CIRCLE -> Bit.CROSS; Bit.SQUARE -> Bit.TRIANGLE; Bit.TRIANGLE -> Bit.SQUARE; else -> bit
    }

    /** The touch buttons keep their meaning when a controller's buttons were given other ones: the Nintendo 64's L and R make way for its C buttons then. */
    fun onScreen(v: Values, bits: Int): Int {
        if (v.console != Console.N64 || v["mupen64plus-alt-map"] != "True") return bits
        val l = bits shr Bit.L1 and 1; val r = bits shr Bit.R1 and 1
        return bits and ((1 shl Bit.L1) or (1 shl Bit.R1)).inv() or (l shl Bit.SELECT) or (r shl Bit.R2)
    }

    /** The buttons that show the console's screens in another way, and that speak into its microphone. */
    fun screens(console: Console): Int? = when (console) { Console.DS -> Bit.R3; Console.N3DS -> Bit.L3; else -> null }
    fun microphone(console: Console): Int? = if (console == Console.DS) Bit.L3 else null
    /** Closes the lid, or opens it. */
    fun lid(console: Console): Int? = if (console == Console.DS) (1 shl Bit.L2) or (1 shl Bit.SQUARE) else null

    /** Buttons of an Xbox controller, and what they are on this console. */
    fun keys(console: Console): List<Pair<String, String>> = when (console) {
        Console.PS1, Console.PS2 -> SONY + listOf("LT" to "L2", "RT" to "R2") + MIDDLE
        Console.PSP, Console.VITA -> SONY + MIDDLE
        Console.N64 -> listOf("A" to "A", "X" to "B", "LT" to "Z", "LB" to "L", "RB" to "R", "Menu" to "Start")
        Console.DS -> NINTENDO + listOf("LB" to "L", "RB" to "R") + MIDDLE
        Console.N3DS -> NINTENDO + listOf("LB" to "L", "RB" to "R", "LT" to "ZL", "RT" to "ZR") + MIDDLE
        Console.GAMECUBE -> listOf("A" to "A", "B" to "B", "X" to "X", "Y" to "Y", "LT" to "L", "RT" to "R", "RB" to "Z", "Menu" to "Start")
        Console.GBC -> NINTENDO.take(2) + MIDDLE
        Console.GBA -> NINTENDO.take(2) + listOf("LB" to "L", "RB" to "R") + MIDDLE
    }

    private val SONY = listOf("A" to "Cross", "B" to "Circle", "X" to "Square", "Y" to "Triangle", "LB" to "L1", "RB" to "R1")
    private val NINTENDO = listOf("B" to "A", "A" to "B", "Y" to "X", "X" to "Y")
    private val MIDDLE = listOf("View" to "Select", "Menu" to "Start")

    private const val WHITE = 0xFFFFFF
    private const val RED = 0xFF9A9A
    private const val GREEN = 0x8FE3B4
    private const val BLUE = 0x9DB8FF
    private const val YELLOW = 0xFFD84A
    private const val PINK = 0xF2A8E0

    /**
     * Where a console's buttons are by themselves, for two thumbs.
     *
     * @param more the PS Vita has a second pair of shoulder buttons and clicks in its sticks only when it is one for a television
     */
    fun layout(console: Console, more: Boolean = true): List<Control> = when (console) {
        Console.PS1, Console.PS2 -> sony(small = false, two = false, sticks = 2)
        Console.PSP -> sony(small = true, two = true, sticks = 1)
        Console.VITA -> sony(small = true, two = !more, sticks = 2)
        Console.N64 -> main() + listOf(
            round("a", Bit.CROSS, "A", BLUE, -124f, 78f, 31f), round("b", Bit.SQUARE, "B", GREEN, -186f, 112f, 27f),
            push("cup", 0, -78f, 236f), push("cdown", 1, -78f, 156f), push("cleft", 2, -118f, 196f), push("cright", 3, -38f, 196f),
            shoulder("l1", Bit.L1, "L", -1, 336f), shoulder("l2", Bit.L2, "Z", -1, 292f), shoulder("r1", Bit.R1, "R", 1, 292f),
        ) + middle(select = false)
        Console.DS -> listOf(cross()) + letters(WHITE, WHITE, WHITE, WHITE) + shoulders(324f) + middle() + listOf(
            small("microphone", Bit.L3, "MIC", -1, 150f, 324f), small("screens", Bit.R3, "SCR", 1, -150f, 324f),
        )
        Console.N3DS -> main() + letters(RED, YELLOW, BLUE, GREEN) + Control("right", Kind.STICK, 2, "", 1, -200f, 74f, 38f) + shoulders(292f) + listOf(
            shoulder("l2", Bit.L2, "ZL", -1, 336f), shoulder("r2", Bit.R2, "ZR", 1, 336f), small("screens", Bit.L3, "SCR", 1, -150f, 324f),
        ) + middle()
        Console.GAMECUBE -> main() + listOf(
            round("a", Bit.CIRCLE, "A", GREEN, -104f, 156f, 36f), round("b", Bit.CROSS, "B", RED, -166f, 116f, 24f),
            round("x", Bit.TRIANGLE, "X", WHITE, -42f, 176f, 24f), round("y", Bit.SQUARE, "Y", WHITE, -116f, 222f, 24f),
            Control("right", Kind.STICK, 2, "", 1, -212f, 58f, 40f, YELLOW),
            shoulder("l2", Bit.L2, "L", -1, 292f), shoulder("r2", Bit.R2, "R", 1, 292f), shoulder("r1", Bit.R1, "Z", 1, 336f),
            // Half way down, which some games tell from all the way
            small("l3", Bit.L3, "½L", -1, 140f, 300f), small("r3", Bit.R3, "½R", 1, -140f, 300f),
        ) + middle(select = false)
        Console.GBC -> listOf(cross()) + pair() + middle()
        Console.GBA -> listOf(cross()) + pair() + shoulders(324f) + middle()
    }

    private fun sony(small: Boolean, two: Boolean, sticks: Int): List<Control> = listOfNotNull(
        cross(),
        Control("left", Kind.STICK, 0, "", -1, if (sticks == 1) 122f else 196f, 74f, 52f),
        face("triangle", Bit.TRIANGLE, "", GREEN, 0f, 1f), face("circle", Bit.CIRCLE, "", RED, 1f, 0f), face("cross", Bit.CROSS, "", BLUE, 0f, -1f), face("square", Bit.SQUARE, "", PINK, -1f, 0f),
        if (sticks == 1) null else Control("right", Kind.STICK, 2, "", 1, -196f, 74f, 52f),
        shoulder("l1", Bit.L1, if (small) "L" else "L1", -1, if (two) 324f else 292f),
        shoulder("r1", Bit.R1, if (small) "R" else "R1", 1, if (two) 324f else 292f),
        if (two) null else shoulder("l2", Bit.L2, "L2", -1, 336f),
        if (two) null else shoulder("r2", Bit.R2, "R2", 1, 336f),
        if (two) null else small("l3", Bit.L3, "L3", -1, 84f, 74f, 20f),
        if (two) null else small("r3", Bit.R3, "R3", 1, -84f, 74f, 20f),
    ) + middle(turn = small && sticks == 2)

    /** The stick lies where the left thumb is, and the cross below it. */
    private fun main() = listOf(Control("left", Kind.STICK, 0, "", -1, 96f, 196f, 56f), Control("dpad", Kind.DPAD, 0, "", -1, 200f, 74f, 44f))
    private fun cross() = Control("dpad", Kind.DPAD, 0, "", -1, 96f, 196f, 64f)

    private fun letters(a: Int, b: Int, x: Int, y: Int) =
        listOf(face("a", Bit.CIRCLE, "A", a, 1f, 0f), face("b", Bit.CROSS, "B", b, 0f, -1f), face("x", Bit.TRIANGLE, "X", x, 0f, 1f), face("y", Bit.SQUARE, "Y", y, -1f, 0f))
    private fun pair() = listOf(round("a", Bit.CIRCLE, "A", PINK, -58f, 214f, 34f), round("b", Bit.CROSS, "B", PINK, -140f, 170f, 34f))
    private fun shoulders(y: Float) = listOf(shoulder("l1", Bit.L1, "L", -1, y), shoulder("r1", Bit.R1, "R", 1, y))

    private fun middle(select: Boolean = true, turn: Boolean = false) = listOfNotNull(
        if (select) small("select", Bit.SELECT, "SEL", 0, -52f, 30f) else null, small("start", Bit.START, "STA", 0, 52f, 30f),
        if (turn) Control("back", Kind.FAST, -1, "BACK", 0, 0f, 30f, 19f) else Control("fast", Kind.FAST, -1, "\u00BB", 0, 0f, 30f, 17f),
    )

    private fun face(key: String, bit: Int, label: String, color: Int, x: Float, y: Float) = round(key, bit, label, color, -96 + x * 47, 196 + y * 47, 27f)
    private fun round(key: String, bit: Int, label: String, color: Int, x: Float, y: Float, r: Float) = Control(key, Kind.ROUND, bit, label, 1, x, y, r, color)
    private fun push(key: String, way: Int, x: Float, y: Float) = Control(key, Kind.PUSH, way, "", 1, x, y, 20f, YELLOW)
    private fun shoulder(key: String, bit: Int, label: String, side: Int, y: Float) = Control(key, Kind.SHOULDER, bit, label, side, -62f * side, y, 30f)
    private fun small(key: String, bit: Int, label: String, side: Int, x: Float, y: Float, r: Float = 19f) = Control(key, Kind.SMALL, bit, label, side, x, y, r)
}
