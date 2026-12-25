package ru.pampei.caldatasrc

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RingRendererSmokeTest {

    @Test
    fun renderProducesExpectedSizeAndDrawsArcOnBand() {
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val h = 3_600_000L
        val events = listOf(
            TodayEvent("Morning", midnight + 2L * h, midnight + 4L * h, 0xFF42A5F5.toInt()),
        )

        val bmp = RingRenderer.render(events, midnight, midnight + WINDOW_MS)
        assertEquals(RingRenderer.SIZE, bmp.width)
        assertEquals(RingRenderer.SIZE, bmp.height)

        // 3 o'clock is at (cx + bandRadius, cy) = (225 + 212, 225) = (437, 225)
        val pixelAt3 = bmp.getPixel(437, 225)
        assertTrue("Expected visible arc pixel at 3 o'clock", Color.alpha(pixelAt3) > 0)

        // 9 o'clock is at (225 - 212, 225) = (13, 225) — no event there
        val pixelAt9 = bmp.getPixel(13, 225)
        assertEquals("Expected empty band at 9 o'clock", 0, Color.alpha(pixelAt9))
    }
}
