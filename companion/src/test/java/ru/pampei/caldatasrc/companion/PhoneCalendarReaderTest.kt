package ru.pampei.caldatasrc.companion

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import ru.pampei.caldatasrc.sync.CompanionProtocol

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneCalendarReaderTest {

    private lateinit var context: Context
    private lateinit var provider: FakeCalendarProvider
    private lateinit var prefs: CalendarFilterPrefs

    private val now = 1_750_000_000_000L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(CalendarFilterPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        prefs = CalendarFilterPrefs(context)
        provider = FakeCalendarProvider()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
    }

    @Test
    fun listCalendars_sortsByAccountThenDisplayNameThenId() {
        provider.calendars += listOf(
            FakeCalendar(id = 3, displayName = "Work", accountName = "zeta@example.com", visible = 1),
            FakeCalendar(id = 2, displayName = "beta", accountName = "Alpha@example.com", visible = 1),
            FakeCalendar(id = 1, displayName = "Alpha", accountName = "alpha@example.com", visible = 1),
            FakeCalendar(id = 5, displayName = "Alpha", accountName = "alpha@example.com", visible = 0),
        )

        val list = PhoneCalendarReader.listCalendars(context)
        assertEquals(listOf(1L, 5L, 2L, 3L), list.map { it.id })
    }

    @Test
    fun readSnapshot_filtersAllDayCanceledDeclinedLongAndOutOfRange() {
        provider.calendars += FakeCalendar(id = 1, displayName = "Main", accountName = "user@test.com", visible = 1)

        val coverageStart = now - CompanionProtocol.COMPANION_LOOKBACK_MS
        val coverageEnd = now + CompanionProtocol.COMPANION_LOOKAHEAD_MS

        provider.instances += listOf(
            // Valid event
            FakeInstance(
                title = "Valid",
                begin = now + 3_600_000L,
                end = now + 7_200_000L,
                calendarId = 1,
                displayColor = 0xFF112233.toInt(),
            ),
            // All-day event -> filtered
            FakeInstance(
                title = "AllDay",
                begin = now + 3_600_000L,
                end = now + 7_200_000L,
                allDay = 1,
                calendarId = 1,
            ),
            // Canceled -> filtered
            FakeInstance(
                title = "Canceled",
                begin = now + 3_600_000L,
                end = now + 7_200_000L,
                calendarId = 1,
                status = CalendarContract.Events.STATUS_CANCELED,
            ),
            // Declined -> filtered
            FakeInstance(
                title = "Declined",
                begin = now + 3_600_000L,
                end = now + 7_200_000L,
                calendarId = 1,
                selfAttendeeStatus = CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
            ),
            // >= 24h -> filtered
            FakeInstance(
                title = "TooLong",
                begin = now + 3_600_000L,
                end = now + 3_600_000L + PhoneCalendarReader.DAY_MS,
                calendarId = 1,
            ),
            // end <= start -> filtered
            FakeInstance(
                title = "ZeroLength",
                begin = now + 3_600_000L,
                end = now + 3_600_000L,
                calendarId = 1,
            ),
            // Completely before coverageStart -> filtered
            FakeInstance(
                title = "TooEarly",
                begin = coverageStart - 7_200_000L,
                end = coverageStart,
                calendarId = 1,
            ),
            // Completely after coverageEnd -> filtered
            FakeInstance(
                title = "TooLate",
                begin = coverageEnd,
                end = coverageEnd + 3_600_000L,
                calendarId = 1,
            ),
        )

        val snapshot = PhoneCalendarReader.readSnapshot(context, now = now, prefs = prefs)
        assertEquals(now, snapshot.syncedAt)
        assertEquals(coverageStart, snapshot.coverageStart)
        assertEquals(coverageEnd, snapshot.coverageEnd)
        assertEquals(listOf("Valid"), snapshot.events.map { it.title })
    }

    @Test
    fun readSnapshot_respectsCalendarFilterPrefsVisibilityAndOverrides() {
        provider.calendars += listOf(
            FakeCalendar(id = 1, displayName = "VisibleDefault", accountName = "a@test.com", visible = 1),
            FakeCalendar(id = 2, displayName = "HiddenDefault", accountName = "a@test.com", visible = 0),
            FakeCalendar(id = 3, displayName = "ExcludedVisible", accountName = "a@test.com", visible = 1),
            FakeCalendar(id = 4, displayName = "IncludedHidden", accountName = "a@test.com", visible = 0),
        )

        prefs.setSelected(3L, false)
        prefs.setSelected(4L, true)

        provider.instances += listOf(
            FakeInstance(title = "From1", begin = now + 1000, end = now + 2000, calendarId = 1),
            FakeInstance(title = "From2", begin = now + 2000, end = now + 3000, calendarId = 2),
            FakeInstance(title = "From3", begin = now + 3000, end = now + 4000, calendarId = 3),
            FakeInstance(title = "From4", begin = now + 4000, end = now + 5000, calendarId = 4),
        )

        val snapshot = PhoneCalendarReader.readSnapshot(context, now = now, prefs = prefs)
        assertEquals(listOf("From1", "From4"), snapshot.events.map { it.title })
    }

    @Test
    fun readSnapshot_colorPriorityAndAlphaNormalization() {
        provider.calendars += FakeCalendar(id = 7, displayName = "Main", accountName = "a@test.com", visible = 1)

        provider.instances += listOf(
            // DISPLAY_COLOR wins over EVENT_COLOR & CALENDAR_COLOR (also tests alpha normalization)
            FakeInstance(
                title = "DisplayColor",
                begin = now + 1000,
                end = now + 2000,
                calendarId = 7,
                displayColor = 0x00112233,
                eventColor = 0x00445566,
                calendarColor = 0x00778899,
            ),
            // EVENT_COLOR wins when DISPLAY_COLOR is 0
            FakeInstance(
                title = "EventColor",
                begin = now + 2000,
                end = now + 3000,
                calendarId = 7,
                displayColor = 0,
                eventColor = 0x00445566,
                calendarColor = 0x00778899,
            ),
            // CALENDAR_COLOR wins when DISPLAY_COLOR & EVENT_COLOR are 0
            FakeInstance(
                title = "CalendarColor",
                begin = now + 3000,
                end = now + 4000,
                calendarId = 7,
                displayColor = 0,
                eventColor = 0,
                calendarColor = 0x00778899,
            ),
            // Fallback color when all colors are 0
            FakeInstance(
                title = "FallbackColor",
                begin = now + 4000,
                end = now + 5000,
                calendarId = 7,
                displayColor = 0,
                eventColor = 0,
                calendarColor = 0,
            ),
        )

        val snapshot = PhoneCalendarReader.readSnapshot(context, now = now, prefs = prefs)
        val byTitle = snapshot.events.associateBy { it.title }
        assertEquals(0xFF112233.toInt(), byTitle.getValue("DisplayColor").color)
        assertEquals(0xFF445566.toInt(), byTitle.getValue("EventColor").color)
        assertEquals(0xFF778899.toInt(), byTitle.getValue("CalendarColor").color)
        assertEquals(PhoneCalendarReader.fallbackColor(7L), byTitle.getValue("FallbackColor").color)
    }

    @Test
    fun readSnapshot_sortsByStartThenEndThenTitle() {
        provider.calendars += FakeCalendar(id = 1, displayName = "Main", accountName = "a@test.com", visible = 1)

        provider.instances += listOf(
            FakeInstance(title = "B", begin = now + 2000, end = now + 5000, calendarId = 1),
            FakeInstance(title = "A", begin = now + 2000, end = now + 5000, calendarId = 1),
            FakeInstance(title = "Shorter", begin = now + 2000, end = now + 4000, calendarId = 1),
            FakeInstance(title = "Earliest", begin = now + 1000, end = now + 6000, calendarId = 1),
        )

        val snapshot = PhoneCalendarReader.readSnapshot(context, now = now, prefs = prefs)
        assertEquals(
            listOf("Earliest", "Shorter", "A", "B"),
            snapshot.events.map { it.title },
        )
    }

    @Test
    fun readSnapshot_returnsEmptyWhenNoCalendarsSelected() {
        provider.calendars += FakeCalendar(id = 1, displayName = "Hidden", accountName = "a@test.com", visible = 0)
        provider.instances += FakeInstance(title = "Ev", begin = now + 1000, end = now + 2000, calendarId = 1)

        val snapshot = PhoneCalendarReader.readSnapshot(context, now = now, prefs = prefs)
        assertTrue(snapshot.events.isEmpty())
    }

    private data class FakeCalendar(
        val id: Long,
        val displayName: String,
        val accountName: String,
        val accountType: String = "com.google",
        val color: Int = 0xFF42A5F5.toInt(),
        val visible: Int = 1,
    )

    private data class FakeInstance(
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Int = 0,
        val displayColor: Int = 0,
        val eventColor: Int = 0,
        val calendarColor: Int = 0xFF42A5F5.toInt(),
        val calendarId: Long,
        val status: Int = CalendarContract.Events.STATUS_CONFIRMED,
        val selfAttendeeStatus: Int = CalendarContract.Attendees.ATTENDEE_STATUS_ACCEPTED,
    )

    private class FakeCalendarProvider : ContentProvider() {
        val calendars = mutableListOf<FakeCalendar>()
        val instances = mutableListOf<FakeInstance>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            return when {
                uri.path?.startsWith("/calendars") == true -> {
                    val cursor = MatrixCursor(
                        arrayOf(
                            CalendarContract.Calendars._ID,
                            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
                            CalendarContract.Calendars.ACCOUNT_NAME,
                            CalendarContract.Calendars.ACCOUNT_TYPE,
                            CalendarContract.Calendars.CALENDAR_COLOR,
                            CalendarContract.Calendars.VISIBLE,
                        ),
                    )
                    for (c in calendars) {
                        cursor.addRow(
                            arrayOf<Any?>(
                                c.id,
                                c.displayName,
                                c.accountName,
                                c.accountType,
                                c.color,
                                c.visible,
                            ),
                        )
                    }
                    cursor
                }

                uri.path?.startsWith("/instances/when") == true -> {
                    val cursor = MatrixCursor(
                        arrayOf(
                            CalendarContract.Instances.TITLE,
                            CalendarContract.Instances.BEGIN,
                            CalendarContract.Instances.END,
                            CalendarContract.Instances.ALL_DAY,
                            CalendarContract.Instances.DISPLAY_COLOR,
                            CalendarContract.Instances.EVENT_COLOR,
                            CalendarContract.Instances.CALENDAR_COLOR,
                            CalendarContract.Instances.CALENDAR_ID,
                            CalendarContract.Instances.STATUS,
                            CalendarContract.Instances.SELF_ATTENDEE_STATUS,
                        ),
                    )
                    for (e in instances) {
                        cursor.addRow(
                            arrayOf<Any?>(
                                e.title,
                                e.begin,
                                e.end,
                                e.allDay,
                                e.displayColor,
                                e.eventColor,
                                e.calendarColor,
                                e.calendarId,
                                e.status,
                                e.selfAttendeeStatus,
                            ),
                        )
                    }
                    cursor
                }

                else -> MatrixCursor(emptyArray())
            }
        }

        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }
}
