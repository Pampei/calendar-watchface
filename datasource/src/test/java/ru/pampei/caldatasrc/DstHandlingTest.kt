package ru.pampei.caldatasrc

import android.graphics.Bitmap
import android.graphics.Color
import org.junit.Assert.assertEquals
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
class DstHandlingTest {

    private val madrid = TimeZone.getTimeZone("Europe/Madrid")

    private fun zonedMillis(
        tz: TimeZone,
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int = 0,
    ): Long = Calendar.getInstance(tz).apply {
        set(year, month, day, hour, minute, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun bandPixelAtHour(bmp: Bitmap, hour12: Double): Int {
        val rad = Math.toRadians(hour12 / 12.0 * 360.0 - 90.0)
        val x = (225.0 + 212.0 * cos(rad)).roundToInt()
        val y = (225.0 + 212.0 * sin(rad)).roundToInt()
        return bmp.getPixel(x, y)
    }

    @Test
    fun springForwardDayRendersEventsAtExactLocalWallClockAngles() {
        // Europe/Madrid spring-forward: 2026-03-29 02:00 CET -> 03:00 CEST (23-hour day)
        val winStart = zonedMillis(madrid, 2026, Calendar.MARCH, 29, 0, 30)
        val winEnd = CalendarData.windowEndFor(winStart, madrid)

        // Clamped to 12 wall-clock hours: 12:30 CEST (11 real hours after 00:30 CET)
        assertEquals(zonedMillis(madrid, 2026, Calendar.MARCH, 29, 12, 30), winEnd)

        val evStart = zonedMillis(madrid, 2026, Calendar.MARCH, 29, 9, 0)
        val evEnd = zonedMillis(madrid, 2026, Calendar.MARCH, 29, 10, 0)

        // 09:00 CEST must map to 9 o'clock (180°), NOT 8 o'clock (150°)
        assertEquals(180f, RingRenderer.angle12(evStart, madrid), 0.01f)
        assertEquals(30f, RingRenderer.sweepDegrees(evStart, evEnd, madrid), 0.01f)

        val bmp = RingRenderer.render(
            events = listOf(
                TodayEvent("SpringMorning", evStart, evEnd, 0),
                // Starts at 12:30 CEST (exact spring-forward clamped windowEnd) -> must be excluded even when windowEnd is omitted
                TodayEvent(
                    "AfterClampedEnd",
                    zonedMillis(madrid, 2026, Calendar.MARCH, 29, 12, 30),
                    zonedMillis(madrid, 2026, Calendar.MARCH, 29, 13, 30),
                    0,
                ),
            ),
            windowStart = winStart,
            timeZone = madrid,
        )
        assertTrue("Expected visible arc at 9:30", Color.alpha(bandPixelAtHour(bmp, 9.5)) > 0)
        assertEquals("Expected empty band at 8:30 (no 1h DST shift)", 0, Color.alpha(bandPixelAtHour(bmp, 8.5)))
        assertEquals("Expected empty band at 1:00 (event past spring-forward windowEnd excluded)", 0, Color.alpha(bandPixelAtHour(bmp, 1.0)))
    }

    @Test
    fun springForwardSpanningEventConnectsLocalStartAndEndAngles() {
        val start = zonedMillis(madrid, 2026, Calendar.MARCH, 29, 1, 30) // 01:30 CET
        val end = zonedMillis(madrid, 2026, Calendar.MARCH, 29, 3, 30)   // 03:30 CEST (1 real hour, 2 wall-clock hours)

        assertEquals(-45f, RingRenderer.angle12(start, madrid), 0.01f)
        assertEquals(60f, RingRenderer.sweepDegrees(start, end, madrid), 0.01f)
    }

    @Test
    fun autumnFallBackDayRendersEventsAtExactLocalWallClockAngles() {
        // Europe/Madrid autumn fall-back: 2026-10-25 03:00 CEST -> 02:00 CET (25-hour day)
        val winStart = zonedMillis(madrid, 2026, Calendar.OCTOBER, 25, 0, 30)
        val winEnd = CalendarData.windowEndFor(winStart, madrid)
        assertEquals(winStart + WINDOW_MS, winEnd)

        val evStart = zonedMillis(madrid, 2026, Calendar.OCTOBER, 25, 9, 0)
        val evEnd = zonedMillis(madrid, 2026, Calendar.OCTOBER, 25, 10, 0)

        // 09:00 CET must map to 9 o'clock (180°), NOT 10 o'clock (210°)
        assertEquals(180f, RingRenderer.angle12(evStart, madrid), 0.01f)
        assertEquals(30f, RingRenderer.sweepDegrees(evStart, evEnd, madrid), 0.01f)

        val bmp = RingRenderer.render(
            events = listOf(TodayEvent("AutumnMorning", evStart, evEnd, 0)),
            windowStart = winStart,
            windowEnd = winEnd,
            timeZone = madrid,
        )
        assertTrue("Expected visible arc at 9:30", Color.alpha(bandPixelAtHour(bmp, 9.5)) > 0)
        assertEquals("Expected empty band at 10:30 (no 1h DST shift)", 0, Color.alpha(bandPixelAtHour(bmp, 10.5)))
    }

    @Test
    fun autumnRepeatedHourEventKeepsPositiveSweep() {
        // 2026-10-25 00:30 UTC == 02:30 CEST (first 2am hour)
        // 2026-10-25 01:15 UTC == 02:15 CET  (second 2am hour, 45 real mins later)
        val utc = TimeZone.getTimeZone("UTC")
        val start = zonedMillis(utc, 2026, Calendar.OCTOBER, 25, 0, 30)
        val end = zonedMillis(utc, 2026, Calendar.OCTOBER, 25, 1, 15)

        // Wall clock moves 02:30 -> 02:15 (-15m), so sweep falls back to real duration (45m = 22.5°)
        assertEquals(22.5f, RingRenderer.sweepDegrees(start, end, madrid), 0.01f)
    }

    @Test
    fun angle12WorksForHalfHourAndNegativeOffsetTimeZones() {
        val kolkata = TimeZone.getTimeZone("Asia/Kolkata") // UTC+5:30
        val newYork = TimeZone.getTimeZone("America/New_York") // UTC-4 in June

        val kolkata3pm = zonedMillis(kolkata, 2026, Calendar.JUNE, 15, 15, 0)
        val ny6pm = zonedMillis(newYork, 2026, Calendar.JUNE, 15, 18, 0)

        assertEquals(0f, RingRenderer.angle12(kolkata3pm, kolkata), 0.01f)   // 3 o'clock
        assertEquals(90f, RingRenderer.angle12(ny6pm, newYork), 0.01f)       // 6 o'clock
    }
}
