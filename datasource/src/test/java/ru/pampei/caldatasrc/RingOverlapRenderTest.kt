package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RingOverlapRenderTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun utcTime(hour: Int, minute: Int = 0): Long =
        Calendar.getInstance(utc).apply {
            set(2026, Calendar.JUNE, 15, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun bandPixelAtHour(bmp: Bitmap, hour12: Double): Int {
        val rad = Math.toRadians(hour12 / 12.0 * 360.0 - 90.0)
        val x = (225.0 + 212.0 * cos(rad)).roundToInt()
        val y = (225.0 + 212.0 * sin(rad)).roundToInt()
        return bmp.getPixel(x, y)
    }

    @Test
    fun buildSegmentsFlattensNestedAndTripleOverlaps() {
        val winStart = utcTime(12, 0)
        val winEnd = winStart + WINDOW_MS
        val intervals = listOf(
            utcTime(15, 0) to utcTime(17, 0),
            utcTime(15, 30) to utcTime(16, 30),
            utcTime(15, 45) to utcTime(16, 15),
        )

        val segs = RingRenderer.buildSegments(intervals, winStart, winEnd, utc)
        assertEquals(3, segs.size)

        assertEquals(utcTime(15, 0), segs[0].start)
        assertEquals(utcTime(15, 30), segs[0].end)
        assertFalse(segs[0].overlapped)
        assertTrue(segs[0].capStart)
        assertFalse(segs[0].capEnd)

        assertEquals(utcTime(15, 30), segs[1].start)
        assertEquals(utcTime(16, 30), segs[1].end)
        assertTrue(segs[1].overlapped)
        assertFalse(segs[1].capStart)
        assertFalse(segs[1].capEnd)

        assertEquals(utcTime(16, 30), segs[2].start)
        assertEquals(utcTime(17, 0), segs[2].end)
        assertFalse(segs[2].overlapped)
        assertFalse(segs[2].capStart)
        assertTrue(segs[2].capEnd)
    }

    @Test
    fun buildSegmentsMergesAdjacentNonOverlappingEvents() {
        val winStart = utcTime(8, 0)
        val winEnd = winStart + WINDOW_MS
        val intervals = listOf(
            utcTime(9, 0) to utcTime(10, 0),
            utcTime(10, 0) to utcTime(11, 0),
        )

        val segs = RingRenderer.buildSegments(intervals, winStart, winEnd, utc)
        assertEquals(1, segs.size)
        assertEquals(utcTime(9, 0), segs[0].start)
        assertEquals(utcTime(11, 0), segs[0].end)
        assertFalse(segs[0].overlapped)
        assertTrue(segs[0].capStart)
        assertTrue(segs[0].capEnd)
    }

    @Test
    fun twoWayAndThreeWayOverlapsRenderWithIdenticalAlphaNoMultiPassOverdraw() {
        val winStart = utcTime(12, 0)
        val winEnd = winStart + WINDOW_MS

        val twoWay = listOf(
            TodayEvent("A", utcTime(14, 0), utcTime(16, 0), 0),
            TodayEvent("B", utcTime(14, 0), utcTime(16, 0), 0),
        )
        val threeWay = twoWay + TodayEvent("C", utcTime(14, 0), utcTime(16, 0), 0)
        val single = listOf(TodayEvent("Single", utcTime(14, 0), utcTime(16, 0), 0))

        val bmpSingle = RingRenderer.render(single, winStart, winEnd, utc)
        val bmpTwo = RingRenderer.render(twoWay, winStart, winEnd, utc)
        val bmpThree = RingRenderer.render(threeWay, winStart, winEnd, utc)

        val alphaSingle = Color.alpha(bandPixelAtHour(bmpSingle, 3.0))
        val alphaTwo = Color.alpha(bandPixelAtHour(bmpTwo, 3.0))
        val alphaThree = Color.alpha(bandPixelAtHour(bmpThree, 3.0))

        assertTrue("Overlap must be denser than single event", alphaTwo > alphaSingle)
        assertEquals("3-way overlap must not overdraw brighter than 2-way overlap", alphaTwo, alphaThree)
    }

    @Test
    fun internalJunctionHasNoDoubleBlendedRoundCapKnot() {
        val winStart = utcTime(12, 0)
        val winEnd = winStart + WINDOW_MS

        // Plain segment 15:00..16:00 meets overlap segment 16:00..17:00, then plain 17:00..18:00.
        // Cardinal outer endpoints (3:00 and 6:00) avoid sub-pixel radial gradient rounding skew.
        val events = listOf(
            TodayEvent("Base", utcTime(15, 0), utcTime(18, 0), 0),
            TodayEvent("Inner", utcTime(16, 0), utcTime(17, 0), 0),
        )
        val bmp = RingRenderer.render(events, winStart, winEnd, utc)

        // Compare pixel inside the overlap body (4:30) against pixel right next to
        // the junction inside the overlap (4:03): without Cap.ROUND double-blending,
        // the junction must NOT exceed the overlap body's alpha.
        val alphaMidOverlap = Color.alpha(bandPixelAtHour(bmp, 4.5))
        val alphaNearJunction = Color.alpha(bandPixelAtHour(bmp, 4.05))
        assertTrue(
            "Junction alpha ($alphaNearJunction) should not spike above overlap body ($alphaMidOverlap)",
            alphaNearJunction <= alphaMidOverlap + 2,
        )

        // Check that free outer ends (3:00 and 6:00) have symmetric rounded caps
        // extending outside the arc boundary (sampled 1.2° = ~4.4px past the ends:
        // cleanly outside the 2.6px start dot and inside the outer cap glow/body).
        val alphaBeforeFreeStart = Color.alpha(bandPixelAtHour(bmp, 2.96))
        val alphaAfterFreeEnd = Color.alpha(bandPixelAtHour(bmp, 6.04))
        assertTrue("Expected rounded outer cap before 3:00", alphaBeforeFreeStart > 0)
        assertTrue("Expected rounded outer cap after 6:00", alphaAfterFreeEnd > 0)
        assertTrue(
            "Expected symmetric start ($alphaBeforeFreeStart) and end ($alphaAfterFreeEnd) caps",
            abs(alphaBeforeFreeStart - alphaAfterFreeEnd) < 10,
        )
    }
}
