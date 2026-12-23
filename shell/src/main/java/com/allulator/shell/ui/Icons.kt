package com.allulator.shell.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

private fun drawn(name: String, path: String, line: Float) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(addPathNodes(path), stroke = SolidColor(Color.Black), strokeLineWidth = line, strokeLineCap = StrokeCap.Round).build()

/** Settings, as the design draws them: two sliders. */
val Sliders: ImageVector by lazy {
    fun ring(x: Float, y: Float) = "M${x - 2.6f} ${y}a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0 -5.2 0"
    drawn("Sliders", "M4 7h9M19 7h1M4 17h1M11 17h9" + ring(16f, 7f) + ring(8f, 17f), 2f)
}

val Plus: ImageVector by lazy { drawn("Plus", "M12 5v14M5 12h14", 2.4f) }
