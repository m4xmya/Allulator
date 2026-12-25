package com.allulator.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.core.graphics.PathParser
import com.allulator.core.EngineId

/** How a platform looks in Allulator: its name, its own colour and its mark. The marks are ours, no company's logo. */
enum class PlatformLook(val label: String, val color: Int, val mark: Glyph) {
    WINDOWS("Windows", 0xFF6CB8FF.toInt(), Glyph.WINDOW),
    SWITCH2("Switch 2", 0xFFFF6B5E.toInt(), Glyph.HANDHELD),
    MAC("Mac", 0xFFCBD0DC.toInt(), Glyph.LAPTOP),
    ANDROID("Android", 0xFF7ADB95.toInt(), Glyph.PHONE),
    PS1("PlayStation", 0xFFB9A6FF.toInt(), Glyph.DISC),
    PS2("PlayStation 2", 0xFF5C8DFF.toInt(), Glyph.TOWER),
    PSP("PSP", 0xFFF2B84B.toInt(), Glyph.POCKET),
    VITA("PS Vita", 0xFF45CBD6.toInt(), Glyph.SLATE),
    N64("Nintendo 64", 0xFFC9DB55.toInt(), Glyph.PRONGS),
    DS("Nintendo DS", 0xFFE3A587.toInt(), Glyph.PAIR),
    N3DS("Nintendo 3DS", 0xFFFF8F3F.toInt(), Glyph.FOLD),
    GAMECUBE("GameCube", 0xFF9A6BFF.toInt(), Glyph.CUBE),
    GBC("Game Boy Color", 0xFFFF7AC6.toInt(), Glyph.BRICK),
    GBA("Game Boy Advance", 0xFF2FD0A5.toInt(), Glyph.WIDE),
    ;

    companion object {
        @JvmStatic fun of(engine: EngineId): PlatformLook = when (engine) {
            EngineId.WINDOWS -> WINDOWS
            EngineId.SWITCH2 -> SWITCH2
            EngineId.MACOS -> MAC
            EngineId.ANDROID -> ANDROID
            EngineId.PS1 -> PS1
            EngineId.PS2 -> PS2
            EngineId.PSP -> PSP
            EngineId.VITA -> VITA
            EngineId.N64 -> N64
            EngineId.DS -> DS
            EngineId.N3DS -> N3DS
            EngineId.GAMECUBE -> GAMECUBE
            EngineId.GBC -> GBC
            EngineId.GBA -> GBA
        }
    }
}

/**
 * Allulator's own icons, for what is drawn on a canvas and not with Compose. On a field of 24 by 24; [lines] are drawn with a round pen
 * that is 2 wide, [solid] is filled.
 */
enum class Glyph(val lines: String = "", val solid: String = "") {
    MENU("M4 7h8.5M19.5 7h.5M4 17h.5M11.5 17h8.5M13 7a3 3 0 1 0 6 0a3 3 0 1 0-6 0M5 17a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
    PAUSE(solid = "M7.5 5h2a1.2 1.2 0 0 1 1.2 1.2v11.6a1.2 1.2 0 0 1-1.2 1.2h-2a1.2 1.2 0 0 1-1.2-1.2v-11.6a1.2 1.2 0 0 1 1.2-1.2zM14.5 5h2a1.2 1.2 0 0 1 1.2 1.2v11.6a1.2 1.2 0 0 1-1.2 1.2h-2a1.2 1.2 0 0 1-1.2-1.2v-11.6a1.2 1.2 0 0 1 1.2-1.2z"),
    RESUME(solid = "M7.5 6v12a1.3 1.3 0 0 0 2 1.1l9.6-6a1.3 1.3 0 0 0 0-2.2l-9.6-6a1.3 1.3 0 0 0-2 1.1z"),
    TOUCH_ON("M7 7h10a5 5 0 0 1 5 5v2a3 3 0 0 1-5.5 1.7l-.9-1.2h-7.2l-.9 1.2a3 3 0 0 1-5.5-1.7v-2a5 5 0 0 1 5-5zM7.7 9.4v3.2M6.1 11h3.2", "M14.2 11.6a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0M17 9.9a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0"),
    TOUCH_OFF("M10.5 7h6.5a5 5 0 0 1 5 5v2a3 3 0 0 1-2 2.8M14.5 14.5h-6.1l-.9 1.2a3 3 0 0 1-5.5-1.7v-2a5 5 0 0 1 3.6-4.8M4 4l16 16"),
    EYE("M2.5 12c2.2-4.3 5.6-6.5 9.5-6.5s7.3 2.2 9.5 6.5c-2.2 4.3-5.6 6.5-9.5 6.5s-7.3-2.2-9.5-6.5zM9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0"),
    EYE_OFF("M8.6 6.2c1.1-.5 2.2-.7 3.4-.7c3.9 0 7.3 2.2 9.5 6.5c-.7 1.3-1.5 2.5-2.4 3.4M15.4 17.8c-1.1.5-2.2.7-3.4.7c-3.9 0-7.3-2.2-9.5-6.5c.7-1.3 1.5-2.5 2.4-3.4M10 10a3 3 0 0 0 4 4M4 4l16 16"),
    SIDE("M5.5 5h13a2.5 2.5 0 0 1 2.5 2.5v9a2.5 2.5 0 0 1-2.5 2.5h-13a2.5 2.5 0 0 1-2.5-2.5v-9a2.5 2.5 0 0 1 2.5-2.5zM10 5v14", "M5.5 8h2v1.6h-2zM5.5 11.2h2v1.6h-2z"),
    BOLT(solid = "M13.2 3l-7.7 10.4h5l-1.2 7.6l8.2-10.8h-5.2z"),
    HEAT("M9.5 13.8v-8.3a2.5 2.5 0 0 1 5 0v8.3a4 4 0 1 1-5 0z", "M10.4 17a1.6 1.6 0 1 0 3.2 0a1.6 1.6 0 1 0-3.2 0"),
    WINDOW("M5.5 4h13a2.5 2.5 0 0 1 2.5 2.5v11a2.5 2.5 0 0 1-2.5 2.5h-13a2.5 2.5 0 0 1-2.5-2.5v-11a2.5 2.5 0 0 1 2.5-2.5zM3 8.6h18M12 8.6v11.4M3 14.3h18"),
    HANDHELD("M7.4 5h-1.4a4 4 0 0 0-4 4v6a4 4 0 0 0 4 4h1.4zM16.6 5h1.4a4 4 0 0 1 4 4v6a4 4 0 0 1-4 4h-1.4zM10 6h4M10 18h4", "M3.7 9.4a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0M18.1 14.6a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0"),
    LAPTOP("M6.5 5h11a2 2 0 0 1 2 2v8.2h-15v-8.2a2 2 0 0 1 2-2zM2.5 19h19"),
    PHONE("M8.5 3h7a2.5 2.5 0 0 1 2.5 2.5v13a2.5 2.5 0 0 1-2.5 2.5h-7a2.5 2.5 0 0 1-2.5-2.5v-13a2.5 2.5 0 0 1 2.5-2.5zM10.8 17.8h2.4"),
    DISC("M3 12a9 9 0 1 0 18 0a9 9 0 1 0-18 0M9.6 12a2.4 2.4 0 1 0 4.8 0a2.4 2.4 0 1 0-4.8 0M6.4 12a5.6 5.6 0 0 1 5.6-5.6"),
    TOWER("M8.5 3h7a1.5 1.5 0 0 1 1.5 1.5v15a1.5 1.5 0 0 1-1.5 1.5h-7a1.5 1.5 0 0 1-1.5-1.5v-15a1.5 1.5 0 0 1 1.5-1.5zM7 9h10M7 12.5h10", "M9.4 17.2a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0"),
    POCKET("M6 6.5h12a4 4 0 0 1 4 4v3a4 4 0 0 1-4 4h-12a4 4 0 0 1-4-4v-3a4 4 0 0 1 4-4zM7 6.5v11M17 6.5v11", "M3.6 12a1 1 0 1 0 2 0a1 1 0 1 0-2 0M18.4 12a1 1 0 1 0 2 0a1 1 0 1 0-2 0"),
    SLATE("M7 6h10a5.5 5.5 0 0 1 0 12h-10a5.5 5.5 0 0 1 0-12zM7.6 8.8h8.8v6.4h-8.8z", "M3.6 14.2a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0M18.2 14.2a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0"),
    PRONGS("M4.5 7h15a2 2 0 0 1 2 2v7.5a1.7 1.7 0 0 1-3.4 0v-3.5h-4.2v5.5a1.9 1.9 0 0 1-3.8 0v-5.5h-4.2v3.5a1.7 1.7 0 0 1-3.4 0v-7.5a2 2 0 0 1 2-2z"),
    PAIR("M6.5 3h11a1.5 1.5 0 0 1 1.5 1.5v6.5h-14v-6.5a1.5 1.5 0 0 1 1.5-1.5zM5 13.5h14v6a1.5 1.5 0 0 1-1.5 1.5h-11a1.5 1.5 0 0 1-1.5-1.5z"),
    FOLD("M4 3.5h16a1.5 1.5 0 0 1 1.5 1.5v6h-19v-6a1.5 1.5 0 0 1 1.5-1.5zM6.5 14h11v5a1.5 1.5 0 0 1-1.5 1.5h-8a1.5 1.5 0 0 1-1.5-1.5z", "M2.2 17a1.1 1.1 0 1 0 2.2 0a1.1 1.1 0 1 0-2.2 0"),
    CUBE("M12 3l8 4.4v9.2l-8 4.4l-8-4.4v-9.2zM4 7.4l8 4.4l8-4.4M12 11.8v9.2"),
    BRICK("M7.5 3h9a1.5 1.5 0 0 1 1.5 1.5v14a2.5 2.5 0 0 1-2.5 2.5h-8a1.5 1.5 0 0 1-1.5-1.5v-15a1.5 1.5 0 0 1 1.5-1.5zM9.2 6.2h5.6v5h-5.6z", "M8.2 15.8a1 1 0 1 0 2 0a1 1 0 1 0-2 0M13.8 15.8a1 1 0 1 0 2 0a1 1 0 1 0-2 0"),
    WIDE("M5 6.5h14a3 3 0 0 1 3 3v3.5a4.5 4.5 0 0 1-4.5 4.5h-11a4.5 4.5 0 0 1-4.5-4.5v-3.5a3 3 0 0 1 3-3zM8.3 9.4h7.4v5h-7.4z", "M4.2 11.6a1 1 0 1 0 2 0a1 1 0 1 0-2 0M17.8 11.6a1 1 0 1 0 2 0a1 1 0 1 0-2 0"),
    ;

    private val linePath: Path? by lazy { lines.takeIf { it.isNotEmpty() }?.let(PathParser::createPathFromPathData) }
    private val solidPath: Path? by lazy { solid.takeIf { it.isNotEmpty() }?.let(PathParser::createPathFromPathData) }

    /** Draws it in the square of [size] around ([cx], [cy]). [pen] is changed. */
    fun draw(c: Canvas, cx: Float, cy: Float, size: Float, color: Int, pen: Paint) {
        val k = size / FIELD
        c.save()
        c.translate(cx - size / 2f, cy - size / 2f)
        c.scale(k, k)
        pen.reset()
        pen.isAntiAlias = true
        pen.color = color
        solidPath?.let { c.drawPath(it, pen) }
        linePath?.let {
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 2f
            pen.strokeCap = Paint.Cap.ROUND
            pen.strokeJoin = Paint.Join.ROUND
            c.drawPath(it, pen)
        }
        c.restore()
    }

    private companion object { const val FIELD = 24f }
}
