package com.allulator.core

/**
 * What a DualSense is told over the cable: its output report 2. Its layout is that of Linux's hid-playstation.c and SDL's SDL_hidapi_ps5.c,
 * the triggers' effects are those of Nielk1's TriggerEffectGenerator and of Microsoft's DualSense helper for GameInput.
 *
 * Only the parts that a report names in its first bytes change. These name the triggers and nothing else, so the light and the vibration
 * stay as Android's own driver set them.
 */
internal object DualSenseReport {
    const val ID = 0x02
    const val SIZE = 63
    /** Read to find out whether the controller answers at all. It tells the version of its firmware, and changes nothing. */
    const val FIRMWARE_ID = 0x20
    const val FIRMWARE_SIZE = 64

    private const val RIGHT_TRIGGER = 0x04
    private const val LEFT_TRIGGER = 0x08
    private const val RIGHT_AT = 1 + 10
    private const val LEFT_AT = 1 + 21
    private const val ZONES = 10

    fun triggers(left: ByteArray, right: ByteArray): ByteArray = ByteArray(SIZE).also {
        it[0] = ID.toByte()
        it[1] = (RIGHT_TRIGGER or LEFT_TRIGGER).toByte()
        right.copyInto(it, RIGHT_AT)
        left.copyInto(it, LEFT_AT)
    }

    /** A trigger as it comes. */
    fun off(): ByteArray = effect(0x05)

    /** Pushes back from a place on (0 to 9) with a force of 1 to 8. */
    fun resistance(from: Int, force: Int): ByteArray = zones(0x21, from, force)

    /** Pushes back between two places (2 to 7, and up to 8), and then gives way like a trigger that has fired. */
    fun click(from: Int, to: Int, force: Int): ByteArray {
        require(from in 2..7 && to in from + 1..8 && force in 1..8)
        return effect(0x25, *two(1 shl from or (1 shl to)), force - 1)
    }

    /** Shakes from a place on (0 to 9) while it is pressed. */
    fun shake(from: Int, strength: Int, hertz: Int): ByteArray = zones(0x26, from, strength).also { it[9] = hertz.coerceIn(1, 255).toByte() }

    private fun zones(kind: Int, from: Int, level: Int): ByteArray {
        require(from in 0 until ZONES && level in 1..8)
        var on = 0
        var levels = 0
        for (zone in from until ZONES) {
            on = on or (1 shl zone)
            levels = levels or (level - 1 shl 3 * zone)
        }
        return effect(kind, *two(on), levels, levels shr 8, levels shr 16, levels shr 24)
    }

    private fun two(v: Int) = intArrayOf(v, v shr 8)
    private fun effect(vararg bytes: Int) = ByteArray(11) { i -> bytes.getOrElse(i) { 0 }.toByte() }
}

/** How a trigger feels. The same names in the settings and in what is stored. */
internal enum class TriggerFeel(val label: String, val note: String) {
    OFF("Off", "No resistance"),
    LIGHT("Light", "Pushes back a little"),
    FIRM("Firm", "Pushes back hard"),
    CLICK("Click", "Gives way halfway, like a weapon's"),
    SHAKE("Shake", "Shakes with the game, or softly all the time if the controller does not let Allulator follow it"),
    ;

    /** @param level for [SHAKE], how strongly the game shakes now, 0 to 1. Null: nobody says so, and it shakes softly */
    fun effect(level: Float? = null): ByteArray = when (this) {
        OFF -> DualSenseReport.off()
        LIGHT -> DualSenseReport.resistance(2, 3)
        FIRM -> DualSenseReport.resistance(1, 7)
        CLICK -> DualSenseReport.click(3, 5, 7)
        SHAKE -> {
            val strength = if (level == null) 3 else Math.round(level.coerceIn(0f, 1f) * 8)
            if (strength == 0) DualSenseReport.off() else DualSenseReport.shake(1, strength, 30)
        }
    }

    companion object {
        fun of(name: String?): TriggerFeel = entries.firstOrNull { it.name == name } ?: OFF
    }
}

/** What there is to do about the triggers now. */
internal enum class TriggerStep {
    NOTHING, ASK, SEND;

    companion object {
        /**
         * @param wanted what the settings say, @param sent what this controller was told since it was plugged in, or null
         * @param allowed the person lets Allulator use the cable, @param asked they were asked since it was plugged in
         */
        fun next(wanted: String, sent: String?, allowed: Boolean, asked: Boolean): TriggerStep = when {
            wanted == (sent ?: UNTOUCHED) -> NOTHING
            allowed -> SEND
            asked -> NOTHING
            else -> ASK
        }

        fun wanted(left: TriggerFeel, right: TriggerFeel) = "$left $right"
        private val UNTOUCHED = wanted(TriggerFeel.OFF, TriggerFeel.OFF)
    }
}
