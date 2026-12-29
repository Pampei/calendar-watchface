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

    private fun pixelAt(bmp: Bitmap, hour12: Double, radius: Double = 212.0): Int {
        val rad = Math.toRadians(hour12 / 12.0 * 360.0 - 90.0)
        val x = (225.0 + radius * cos(rad)).roundToInt()
        val y = (225.0 + radius * sin(rad)).roundToInt()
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

        val alphaSingle = Color.alpha(pixelAt(bmpSingle, 3.0))
        val alphaTwo = Color.alpha(pixelAt(bmpTwo, 3.0))
        val alphaThree = Color.alpha(pixelAt(bmpThree, 3.0))

        assertTrue("Overlap must be denser than single event", alphaTwo > alphaSingle)
        assertEquals("3-way overlap must not overdraw brighter than 2-way overlap", alphaTwo, alphaThree)
    }

    @Test
    fun eventFadesFromStartToEndAndShowsAmberRimOnlyOnOverlap() {
        val winStart = utcTime(12, 0)
        val winEnd = winStart + WINDOW_MS

        // Base 15:00..18:00 overlapped by Inner 16:00..17:00
        val events = listOf(
            TodayEvent("Base", utcTime(15, 0), utcTime(18, 0), 0),
            TodayEvent("Inner", utcTime(16, 0), utcTime(17, 0), 0),
        )
        val bmp = RingRenderer.render(events, winStart, winEnd, utc)

        // Single event fades from start (3:10) toward tail (5:50)
        val alphaEarly = Color.alpha(pixelAt(bmp, 3.15))
        val alphaLate = Color.alpha(pixelAt(bmp, 5.85))
        assertTrue(
            "Expected sapphire gradient to fade from start ($alphaEarly) to tail ($alphaLate)",
            alphaEarly > alphaLate + 40,
        )

        // Inner rim (r = 207.2) is warm amber on overlap (4:30) and cool blue on plain arc (3:30)
        val overlapInnerRim = pixelAt(bmp, 4.5, radius = 207.2)
        val plainInnerRim = pixelAt(bmp, 3.5, radius = 207.2)
        assertTrue(
            "Expected warm amber inner rim on overlap (R=${Color.red(overlapInnerRim)}, B=${Color.blue(overlapInnerRim)})",
            Color.red(overlapInnerRim) > Color.blue(overlapInnerRim),
        )
        assertTrue(
            "Expected cool sapphire inner rim outside overlap (R=${Color.red(plainInnerRim)}, B=${Color.blue(plainInnerRim)})",
            Color.blue(plainInnerRim) > Color.red(plainInnerRim),
        )
    }

    @Test
    fun backToBackEventsResetBrightnessWithCrispStartBarAtBoundary() {
        val winStart = utcTime(8, 0)
        val winEnd = winStart + WINDOW_MS
        val events = listOf(
            TodayEvent("First", utcTime(9, 0), utcTime(10, 0), 0),
            TodayEvent("Second", utcTime(10, 0), utcTime(11, 0), 0),
        )
        val bmp = RingRenderer.render(events, winStart, winEnd, utc)

        val alphaTailFirst = Color.alpha(pixelAt(bmp, 9.90))
        val alphaStartSecond = Color.alpha(pixelAt(bmp, 10.10))
        val boundaryPx = pixelAt(bmp, 10.0)

        assertTrue(
            "Second event start ($alphaStartSecond) must be noticeably brighter than first event tail ($alphaTailFirst)",
            alphaStartSecond > alphaTailFirst + 50,
        )
        assertTrue(
            "Expected crisp bright start bar at 10:00 (R=${Color.red(boundaryPx)}, A=${Color.alpha(boundaryPx)})",
            Color.alpha(boundaryPx) > 180 && Color.red(boundaryPx) > 180,
        )
    }
}
