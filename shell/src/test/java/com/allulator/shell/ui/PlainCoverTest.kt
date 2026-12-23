package com.allulator.shell.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.allulator.core.EngineId
import com.allulator.core.GameRef
import com.allulator.core.GameStatus
import com.allulator.shell.ScreenTest
import com.allulator.ui.ThemeChoice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The card of a game that has no picture. */
class PlainCoverTest : ScreenTest() {
    /** An icon as programs have them: a full square, or a shape on nothing. */
    private fun icon(name: String, color: Int, square: Boolean, side: Int = 128): File {
        val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = color
        if (square) canvas.drawColor(color) else canvas.drawCircle(side / 2f, side / 2f, side * 0.48f, paint)
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRect(side * 0.35f, side * 0.3f, side * 0.5f, side * 0.7f, paint)
        paint.color = 0xFF101014.toInt()
        canvas.drawCircle(side * 0.62f, side * 0.5f, side * 0.12f, paint)
        return File("build/screens/art/icon-$name.png").apply { parentFile!!.mkdirs(); outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    private fun game(engine: EngineId, title: String, icon: File? = null, status: GameStatus = GameStatus.READY) =
        HomeGame(GameRef(engine, title, title, "Storage", 0, status, icon), null, null)

    private val games by lazy {
        listOf(
            game(EngineId.WINDOWS, "Stray", icon("stray", 0xFFE8832A.toInt(), true)),
            game(EngineId.SWITCH2, "The Legend of a Very Long Name That Goes On", icon("long", 0xFF2E9E5B.toInt(), false)),
            game(EngineId.MACOS, "Glass Garden", icon("glass", 0xFF7C5CFF.toInt(), true)),
            game(EngineId.WINDOWS, "Castlevania Dominus"),
            game(EngineId.ANDROID, "Night Ferry", icon("ferry", 0xFF19B5C9.toInt(), false)),
            game(EngineId.SWITCH2, "Pokopia", null, GameStatus.NEEDS_SETUP),
        )
    }

    private fun page(theme: ThemeChoice) = show(theme) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(16.dp), Arrangement.spacedBy(16.dp)) {
            for (three in games.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (g in three) CoverCard(g, Modifier.width(117.dp), onClick = {}, onMore = {})
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CoverArt(games[0], Modifier.width(236.dp).aspectRatio(COVER_RATIO))
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { for (g in games.take(4)) SmallCover(g) }
            }
        }
    }

    @Test fun everyKindOnOnePage() {
        page(ThemeChoice.DARK)
        for (g in games.drop(1)) compose.onNodeWithText(g.ref.title, useUnmergedTree = true).assertIsDisplayed()
        picture("plain_covers")
    }

    @Test fun inALightTheme() {
        page(ThemeChoice.LIGHT)
        picture("plain_covers_light")
    }

    @Test fun anIconGivesItsShapeAndItsLight() {
        fun load(file: File) = android.graphics.BitmapFactory.decodeFile(file.path).asImageBitmap()
        assertTrue(fills(load(icon("full", 0xFFE8832A.toInt(), true))))
        assertFalse(fills(load(icon("round", 0xFFE8832A.toInt(), false))))
        val light = lightOf(load(icon("full", 0xFFE8832A.toInt(), true)))!!
        assertTrue("orange stays orange: $light", light.red > light.green && light.green > light.blue)
        assertNull("no colour in it", lightOf(load(icon("grey", 0xFF808080.toInt(), true))))
        assertEquals(0.95f, maxOf(light.red, light.green, light.blue), 0.01f)
    }
}
