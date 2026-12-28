package com.allulator.ui

import android.app.Application
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What phones tell about their camera, and where it is. The phones' numbers are from LineageOS's files for them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [34])
class CameraHoleTest {
    private fun same(x: Float, y: Float, r: Float, hole: RectF, by: Float = 0.6f) {
        assertEquals("x of $hole", x, hole.centerX(), by)
        assertEquals("y of $hole", y, hole.centerY(), by)
        assertEquals("radius of $hole", r, hole.width() / 2f, by)
        assertEquals("round: $hole", hole.width(), hole.height(), by)
    }

    /** M -39,0 L -39,141 L 38,141 L 39,0 Z, upright and turned to each side. */
    @Test fun theOnePlus15TellsABoxAndTheHoleIsInIt() {
        same(635.5f, 83f, 41f, CameraHole.holeIn(RectF(597f, 0f, 674f, 141f), 1272f, 2772f), 1f)
        same(83f, 636.5f, 41f, CameraHole.holeIn(RectF(0f, 598f, 141f, 675f), 2772f, 1272f), 1f)
        same(2772f - 83f, 635.5f, 41f, CameraHole.holeIn(RectF(2631f, 597f, 2772f, 674f), 2772f, 1272f), 1f)
    }

    @Test fun aSmallerResolutionOfTheSamePhoneIsTheSamePhone() {
        val s = 1080f / 1272f
        same(83f * s, 636.5f * s, 41f * s, CameraHole.holeIn(RectF(0f, 598f * s, 141f * s, 675f * s), 2772f * s, 1080f), 1f)
    }

    @Test fun anOutlineOfTheHoleIsTakenAsItIs() {
        val path = Path().apply { addCircle(540f, 66f, 33f, Path.Direction.CW) }
        val shape = CameraHole.shapes(path).single()
        same(540f, 66f, 33f, CameraHole.holeIn(shape, 1080f, 2400f))
    }

    /** A circle whose curves begin between the axes: the points that bend them lie outside of it. */
    @Test fun thePointsThatBendACurveDoNotCount() {
        val path = Path().apply { addArc(RectF(507f, 33f, 573f, 99f), 45f, 359.9f) }
        same(540f, 66f, 33f, CameraHole.shapes(path).single())
    }

    /** The OnePlus 8 has two lines without a width beside its hole. */
    @Test fun linesWithoutAWidthAreNoHole() {
        val path = Path().apply {
            addCircle(99f, 68.5f, 34f, Path.Direction.CW)
            moveTo(65f, 0f); lineTo(133f, 0f); close()
            moveTo(0f, 0f); lineTo(0f, 102.5f); close()
        }
        same(99f, 68.5f, 34f, CameraHole.shapes(path).single())
    }

    /** wide, deep, the hole's middle from the edge, its radius */
    @Test fun aBoxOfAnotherPhoneIsGuessedClosely() {
        val phones = listOf(
            listOf(76f, 139f, 74f, 35f), listOf(76f, 140f, 79f, 35f), listOf(76f, 139f, 82f, 37f), listOf(76f, 140f, 76f, 36f), listOf(80f, 135f, 84f, 38f),
            listOf(76f, 108f, 54f, 30f), listOf(92f, 136f, 68f, 38f), listOf(68f, 104f, 64f, 34f), listOf(84f, 122f, 64f, 42f), listOf(87f, 119f, 59.5f, 43.5f),
            listOf(100f, 130f, 79f, 35f), listOf(100f, 100f, 62f, 34f), listOf(66f, 93f, 51.75f, 24.5f), listOf(110f, 121f, 68.7f, 33.7f), listOf(112f, 152f, 86f, 41.5f),
        )
        for ((wide, deep, far, radius) in phones) {
            val hole = CameraHole.holeIn(RectF(540f - wide / 2f, 0f, 540f + wide / 2f, deep), 1080f, 2400f)
            assertEquals(540f, hole.centerX(), 0.01f)
            assertTrue("$wide x $deep: ${hole.centerY()} for $far", abs(hole.centerY() - far) <= 10f)
            assertTrue("$wide x $deep: ${hole.width() / 2f} for $radius", abs(hole.width() / 2f - radius) <= 8f)
        }
    }

    /** wide, deep, x, y, radius: the camera at the left corner */
    @Test fun aBoxInACornerToo() {
        for ((wide, deep, x, y) in listOf(listOf(184f, 114f, 131f, 77f), listOf(164f, 123f, 99f, 68.5f), listOf(236f, 152f, 154f, 83f), listOf(159f, 113f, 104.5f, 71.5f), listOf(188f, 136f, 115.5f, 68.5f))) {
            val hole = CameraHole.holeIn(RectF(0f, 0f, wide, deep), 1080f, 2400f)
            assertTrue("$wide x $deep: $hole for $x, $y", hypot(hole.centerX() - x, hole.centerY() - y) <= 24f)
        }
    }

    @Test fun aNotchStaysOne() {
        val notch = RectF(390f, 0f, 690f, 88f)
        assertEquals(notch, CameraHole.holeIn(notch, 1080f, 2340f))
    }
}
