package ru.pampei.caldatasrc

import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.provider.CalendarContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SlidingWindowTest {

    private val wcsAuthority = "com.google.android.wearable.provider.calendar"

    private fun localTime(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply {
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
    fun loadWindowIncludesOngoingAndTomorrowMorningExcludesPastAndAfter12h() {
        // Window: 2026-06-15 20:00 .. 2026-06-16 08:00
        val now = localTime(2026, Calendar.JUNE, 15, 20, 0)
        val wcsProvider = FakeCalendarProvider().apply {
            queryHandler = { _, _, _, _, _ ->
                MatrixCursor(arrayOf("title", "begin", "end", "eventColor", "allDay", "calendar_id")).apply {
                    // Ended at windowStart -> excluded
                    addRow(arrayOf("EndedAtNow", localTime(2026, Calendar.JUNE, 15, 19, 0), now, 0, 0, 1L))
                    // Ongoing across windowStart -> included with original start preserved
                    addRow(
                        arrayOf(
                            "Ongoing",
                            localTime(2026, Calendar.JUNE, 15, 19, 30),
                            localTime(2026, Calendar.JUNE, 15, 21, 0),
                            0,
                            0,
                            1L,
                        ),
                    )
                    // Crosses midnight -> included
                    addRow(
                        arrayOf(
                            "Midnight",
                            localTime(2026, Calendar.JUNE, 15, 23, 0),
                            localTime(2026, Calendar.JUNE, 16, 1, 0),
                            0,
                            0,
                            1L,
                        ),
                    )
                    // Tomorrow morning inside 12h window -> included
                    addRow(
                        arrayOf(
                            "TomorrowEarly",
                            localTime(2026, Calendar.JUNE, 16, 6, 30),
                            localTime(2026, Calendar.JUNE, 16, 7, 30),
                            0,
                            0,
                            1L,
                        ),
                    )
                    // Starts at exact windowEnd (08:00 next day, same dial position as 20:00) -> excluded
                    addRow(
                        arrayOf(
                            "AtWindowEnd",
                            localTime(2026, Calendar.JUNE, 16, 8, 0),
                            localTime(2026, Calendar.JUNE, 16, 9, 0),
                            0,
                            0,
                            1L,
                        ),
                    )
                    // AM/PM collision (12h later than Ongoing) -> excluded
                    addRow(
                        arrayOf(
                            "NextMorningCollision",
                            localTime(2026, Calendar.JUNE, 16, 8, 30),
                            localTime(2026, Calendar.JUNE, 16, 9, 30),
                            0,
                            0,
                            1L,
                        ),
                    )
                }
            }
        }
        val emptySys = FakeCalendarProvider()
        ShadowContentResolver.registerProviderInternal(wcsAuthority, wcsProvider)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, emptySys)

        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), now)
        assertEquals(listOf("Ongoing", "Midnight", "TomorrowEarly"), window.events.map { it.title })
        assertEquals(localTime(2026, Calendar.JUNE, 15, 19, 30), window.events.first().start)
    }

    @Test
    fun rendererClipsOngoingAndTrailingEventsWithoutAmPmCollision() {
        // Window: 10:00 .. 22:00
        val winStart = localTime(2026, Calendar.JUNE, 15, 10, 0)
        val winEnd = winStart + WINDOW_MS
        val events = listOf(
            // Past morning event 08:00..09:00 -> must NOT appear at 8 o'clock (20:00)
            TodayEvent("Past", localTime(2026, Calendar.JUNE, 15, 8, 0), localTime(2026, Calendar.JUNE, 15, 9, 0), 0),
            // Ongoing event 09:00..11:00 -> clipped to 10:00..11:00 (only 10..11 drawn, not 9..10)
            TodayEvent("Ongoing", localTime(2026, Calendar.JUNE, 15, 9, 0), localTime(2026, Calendar.JUNE, 15, 11, 0), 0),
            // Trailing event 21:00..23:00 -> clipped to 21:00..22:00 (only 9..10 drawn, not 10..11 overlap)
            TodayEvent("Trailing", localTime(2026, Calendar.JUNE, 15, 21, 0), localTime(2026, Calendar.JUNE, 15, 23, 0), 0),
        )

        val bmp = RingRenderer.render(events, winStart, winEnd)

        // 8:30 (20:30) has no event in [10:00, 22:00)
        assertEquals(0, Color.alpha(bandPixelAtHour(bmp, 8.5)))
        // 9:30 (21:30) has Trailing clipped to 21:00..22:00
        assertTrue(Color.alpha(bandPixelAtHour(bmp, 9.5)) > 0)
        // 10:30 has Ongoing clipped to 10:00..11:00
        assertTrue(Color.alpha(bandPixelAtHour(bmp, 10.5)) > 0)
        // 3:00 (15:00) is empty
        assertEquals(0, Color.alpha(bandPixelAtHour(bmp, 3.0)))
    }

    @Test
    fun rendererDrawsFullCircleFor12HourOrLongerEvent() {
        val winStart = localTime(2026, Calendar.JUNE, 15, 8, 0)
        val winEnd = winStart + WINDOW_MS
        val events = listOf(
            // 14-hour shift covering the entire 12h window
            TodayEvent("Shift", localTime(2026, Calendar.JUNE, 15, 7, 0), localTime(2026, Calendar.JUNE, 15, 21, 0), 0),
        )

        val bmp = RingRenderer.render(events, winStart, winEnd)

        for (h in listOf(0.0, 3.0, 6.0, 9.0)) {
            assertTrue("Expected arc pixel at $h o'clock for full-window event", Color.alpha(bandPixelAtHour(bmp, h)) > 0)
        }
    }

    @Test
    fun rendererOmitsStartDotWhenEventStartedBeforeWindow() {
        val winStart = localTime(2026, Calendar.JUNE, 15, 12, 0)
        val winEnd = winStart + WINDOW_MS

        // Event starting inside window at 12:00 vs event already ongoing from 11:00
        val startedInside = listOf(
            TodayEvent("StartsAt12", winStart, winStart + 3_600_000L, 0),
        )
        val alreadyOngoing = listOf(
            TodayEvent("Ongoing", winStart - 3_600_000L, winStart + 3_600_000L, 0),
        )

        val bmpWithDot = RingRenderer.render(startedInside, winStart, winEnd)
        val bmpWithoutDot = RingRenderer.render(alreadyOngoing, winStart, winEnd)

        // At 12 o'clock (225, 13), the white start dot raises RGB brightness vs no dot
        val pxWithDot = bmpWithDot.getPixel(225, 13)
        val pxWithoutDot = bmpWithoutDot.getPixel(225, 13)
        assertTrue(
            "Expected brighter pixel at 12 o'clock when start dot is drawn",
            Color.red(pxWithDot) > Color.red(pxWithoutDot),
        )
    }
}
