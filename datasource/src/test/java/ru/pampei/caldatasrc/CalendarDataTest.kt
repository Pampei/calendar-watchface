package ru.pampei.caldatasrc

import android.database.MatrixCursor
import android.provider.CalendarContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class CalendarDataTest {

    private val wcsAuthority = "com.google.android.wearable.provider.calendar"

    private fun todayAt(hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun wcsCursor(rows: List<Array<Any?>>): MatrixCursor =
        MatrixCursor(arrayOf("title", "begin", "end", "eventColor", "allDay", "calendar_id")).apply {
            rows.forEach { addRow(it) }
        }

    private fun sysEventsCursor(rows: List<Array<Any?>>): MatrixCursor =
        MatrixCursor(
            arrayOf(
                CalendarContract.Events.TITLE,
                CalendarContract.Events.DTSTART,
                CalendarContract.Events.DTEND,
                CalendarContract.Events.CALENDAR_ID,
                CalendarContract.Events.RRULE,
                CalendarContract.Events.ALL_DAY,
                CalendarContract.Events.DELETED,
                CalendarContract.Events.STATUS,
            ),
        ).apply {
            rows.forEach { addRow(it) }
        }

    @Test
    fun mergesAndSortsWcsAndSystemEventsChronologically() {
        val t09 = todayAt(9)
        val t10 = todayAt(10)
        val t11 = todayAt(11)
        val t15 = todayAt(15)
        val t16 = todayAt(16)
        val t18 = todayAt(18)
        val t19 = todayAt(19)

        // WCS returns events out of order (18:00 before 15:00)
        val wcsProvider = FakeCalendarProvider().apply {
            queryHandler = { _, _, _, _, _ ->
                wcsCursor(
                    listOf(
                        arrayOf("Evening", t18, t19, 0, 0, 1L),
                        arrayOf("Afternoon", t15, t16, 0, 0, 1L),
                    ),
                )
            }
        }
        // System provider returns an earlier 09:00 event
        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, _, _, _ ->
                if (uri == CalendarContract.Events.CONTENT_URI) {
                    sysEventsCursor(
                        listOf(
                            arrayOf("Morning", t09, t10, 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
                            arrayOf("Standup", t10, t11, 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
                        ),
                    )
                } else {
                    MatrixCursor(emptyArray())
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(wcsAuthority, wcsProvider)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)

        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), todayAt(8))
        assertEquals(listOf("Morning", "Standup", "Afternoon", "Evening"), window.events.map { it.title })

        val next = CalendarData.findNextEvent(window.events, todayAt(9, 30))
        assertEquals("Morning", next?.title)
        val nextAfterMorning = CalendarData.findNextEvent(window.events, todayAt(10, 0))
        assertEquals("Standup", nextAfterMorning?.title)
    }

    @Test
    fun keepsDistinctConcurrentMeetingsAndDeduplicatesAcrossSources() {
        val t10 = todayAt(10)
        val t11 = todayAt(11)

        val wcsProvider = FakeCalendarProvider().apply {
            queryHandler = { _, _, _, _, _ ->
                wcsCursor(
                    listOf(
                        arrayOf("Standup", t10, t11, 0, 0, 1L),
                        arrayOf("1-on-1", t10, t11, 0, 0, 2L),
                    ),
                )
            }
        }
        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, _, _, _ ->
                if (uri == CalendarContract.Events.CONTENT_URI) {
                    sysEventsCursor(
                        listOf(
                            // Duplicate of WCS "Standup" (with trailing space) -> should be deduplicated
                            arrayOf("Standup ", t10, t11, 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
                            // Third distinct meeting at the exact same slot -> should be kept
                            arrayOf("Interview", t10, t11, 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
                        ),
                    )
                } else {
                    MatrixCursor(emptyArray())
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(wcsAuthority, wcsProvider)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)

        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), todayAt(8))
        assertEquals(listOf("1-on-1", "Interview", "Standup"), window.events.map { it.title })
    }

    @Test
    fun systemSecurityExceptionDoesNotDiscardWcsEvents() {
        val t14 = todayAt(14)
        val t15 = todayAt(15)

        val wcsProvider = FakeCalendarProvider().apply {
            queryHandler = { _, _, _, _, _ ->
                wcsCursor(listOf(arrayOf("WCS Only", t14, t15, 0, 0, -5L)))
            }
        }
        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, _, _, _ ->
                if (uri == CalendarContract.Events.CONTENT_URI) {
                    throw SecurityException("READ_CALENDAR not granted")
                }
                MatrixCursor(emptyArray())
            }
        }
        ShadowContentResolver.registerProviderInternal(wcsAuthority, wcsProvider)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)

        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), todayAt(8))
        assertEquals(1, window.events.size)
        assertEquals("WCS Only", window.events.first().title)
    }

    @Test
    fun passesSelectionFilterAndSkipsDeletedOrCanceledEvents() {
        val t12 = todayAt(12)
        val t13 = todayAt(13)
        var capturedSelection: String? = null
        var capturedArgs: Array<out String>? = null

        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, selection, selectionArgs, _ ->
                if (uri == CalendarContract.Events.CONTENT_URI) {
                    capturedSelection = selection
                    capturedArgs = selectionArgs
                    sysEventsCursor(
                        listOf(
                            arrayOf("Active", t12, t13, 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
                            arrayOf("Deleted", t12, t13, 1L, null, 0, 1, CalendarContract.Events.STATUS_CONFIRMED),
                            arrayOf("Canceled", t12, t13, 1L, null, 0, 0, CalendarContract.Events.STATUS_CANCELED),
                        ),
                    )
                } else {
                    MatrixCursor(emptyArray())
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)

        val window = CalendarData.loadWindow(RuntimeEnvironment.getApplication(), todayAt(8))
        assertNotNull("Expected SQL selection filter", capturedSelection)
        assertTrue(capturedSelection!!.contains(CalendarContract.Events.DELETED))
        assertTrue(capturedSelection!!.contains(CalendarContract.Events.STATUS))
        assertEquals(3, capturedArgs?.size)
        assertEquals(listOf("Active"), window.events.map { it.title })
    }
}
