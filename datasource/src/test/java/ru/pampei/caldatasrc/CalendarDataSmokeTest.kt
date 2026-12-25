package ru.pampei.caldatasrc

import android.database.MatrixCursor
import android.provider.CalendarContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarDataSmokeTest {

    @Test
    fun loadTodayReadsEventsFromRegisteredProvider() {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 10)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        val end = start + 3_600_000L

        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, _, _, _ ->
                when (uri) {
                    CalendarContract.Events.CONTENT_URI -> MatrixCursor(
                        arrayOf(
                            CalendarContract.Events.TITLE,
                            CalendarContract.Events.DTSTART,
                            CalendarContract.Events.DTEND,
                            CalendarContract.Events.CALENDAR_ID,
                            CalendarContract.Events.RRULE,
                            CalendarContract.Events.ALL_DAY,
                        ),
                    ).apply {
                        addRow(arrayOf("Smoke Meeting", start, end, 1L, null, 0))
                    }

                    CalendarContract.Calendars.CONTENT_URI -> MatrixCursor(
                        arrayOf("_id", "name", "account_name", "account_type", CalendarContract.Calendars.CALENDAR_COLOR),
                    ).apply {
                        addRow(arrayOf(1L, "Work", "u@example.com", "local", 0xFF42A5F5.toInt()))
                    }

                    else -> MatrixCursor(emptyArray())
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)

        val windowStart = cal.timeInMillis - 3_600_000L
        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), windowStart)
        assertEquals(1, window.events.size)
        assertEquals("Smoke Meeting", window.events.first().title)
        assertTrue(window.events.first().start == start)
    }
}
