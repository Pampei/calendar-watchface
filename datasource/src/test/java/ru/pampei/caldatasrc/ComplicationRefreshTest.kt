package ru.pampei.caldatasrc

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.provider.Settings
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComplicationRefreshTest {

    private lateinit var context: Context
    private lateinit var originalRequester: (Context, ComponentName) -> Unit
    private lateinit var originalLocale: Locale
    private lateinit var originalTimeZone: TimeZone
    private val requestedComponents = mutableListOf<ComponentName>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        originalRequester = ComplicationRefresh.requester
        originalLocale = Locale.getDefault()
        originalTimeZone = TimeZone.getDefault()
        requestedComponents.clear()
        ComplicationRefresh.requester = { _, component -> requestedComponents += component }
    }

    @After
    fun tearDown() {
        ComplicationRefresh.requester = originalRequester
        Locale.setDefault(originalLocale)
        TimeZone.setDefault(originalTimeZone)
    }

    @Test
    fun receiverRefreshesAllComplicationsAndSchedulesMidnightForHandledActions() {
        val receiver = ComplicationRefreshReceiver()
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)

        val expectedServices = setOf(
            CalendarRingDataSourceService::class.java.name,
            NextEventDataSourceService::class.java.name,
            DateImageDataSourceService::class.java.name,
        )

        for (action in ComplicationRefreshReceiver.HANDLED_ACTIONS) {
            requestedComponents.clear()
            shadowAlarm.scheduledAlarms.clear()
            receiver.onReceive(context, Intent(action))

            assertEquals(
                "Action $action should refresh all 3 services",
                expectedServices,
                requestedComponents.map { it.className }.toSet(),
            )
            assertTrue(
                "Action $action should schedule midnight alarm",
                shadowAlarm.scheduledAlarms.isNotEmpty(),
            )
        }
    }

    @Test
    fun receiverIgnoresUnrelatedActions() {
        val receiver = ComplicationRefreshReceiver()
        receiver.onReceive(context, Intent("com.example.UNRELATED"))
        receiver.onReceive(context, null)
        assertTrue(requestedComponents.isEmpty())
    }

    @Test
    fun nextMidnightMillisHandlesDstTransitions() {
        val madrid = TimeZone.getTimeZone("Europe/Madrid")

        // Spring-forward day in Madrid (2026-03-29 has 23 hours): 10:15 -> next midnight 2026-03-30 00:00
        val springDay = Calendar.getInstance(madrid).apply {
            set(2026, Calendar.MARCH, 29, 10, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val nextAfterSpring = ComplicationRefresh.nextMidnightMillis(springDay, madrid)
        val calSpring = Calendar.getInstance(madrid).apply { timeInMillis = nextAfterSpring }
        assertEquals(2026, calSpring.get(Calendar.YEAR))
        assertEquals(Calendar.MARCH, calSpring.get(Calendar.MONTH))
        assertEquals(30, calSpring.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, calSpring.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, calSpring.get(Calendar.MINUTE))

        // Fall-back day in Madrid (2026-10-25 has 25 hours): 23:30 -> next midnight 2026-10-26 00:00
        val fallDay = Calendar.getInstance(madrid).apply {
            set(2026, Calendar.OCTOBER, 25, 23, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val nextAfterFall = ComplicationRefresh.nextMidnightMillis(fallDay, madrid)
        val calFall = Calendar.getInstance(madrid).apply { timeInMillis = nextAfterFall }
        assertEquals(2026, calFall.get(Calendar.YEAR))
        assertEquals(Calendar.OCTOBER, calFall.get(Calendar.MONTH))
        assertEquals(26, calFall.get(Calendar.DAY_OF_MONTH))
        assertEquals(0, calFall.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, calFall.get(Calendar.MINUTE))
    }

    @Test
    fun mainActivityRefreshesCalendarComplicationsOnPermissionGrantOnly() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        // Denial must not trigger refresh
        activity.onRequestPermissionsResult(
            1,
            arrayOf(Manifest.permission.READ_CALENDAR),
            intArrayOf(PackageManager.PERMISSION_DENIED),
        )
        assertTrue(requestedComponents.isEmpty())

        // Grant triggers immediate refresh of calendar ring & next event
        activity.onRequestPermissionsResult(
            1,
            arrayOf(Manifest.permission.READ_CALENDAR),
            intArrayOf(PackageManager.PERMISSION_GRANTED),
        )
        assertEquals(
            setOf(
                CalendarRingDataSourceService::class.java.name,
                NextEventDataSourceService::class.java.name,
            ),
            requestedComponents.map { it.className }.toSet(),
        )
    }

    @Test
    fun nextEventUsesSystem12Or24HourTimeFormat() = runBlocking {
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

        val wcs = Robolectric.buildContentProvider(FakeCalendarProvider::class.java)
            .create(ProviderInfo().apply { authority = "com.google.android.wearable.provider.calendar" })
            .get()
        val sys = Robolectric.buildContentProvider(FakeCalendarProvider::class.java)
            .create(ProviderInfo().apply { authority = "com.android.calendar" })
            .get()

        // Schedule an event 2h from now and shift the default timezone so its local hour is 15:xx.
        val now = System.currentTimeMillis()
        val eventStart = now + 2 * 3_600_000L
        val utcHour = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            timeInMillis = eventStart
        }.get(Calendar.HOUR_OF_DAY)
        val offsetHours = ((15 - utcHour) + 24) % 24
        val signedOffset = if (offsetHours > 12) offsetHours - 24 else offsetHours
        val tzId = if (signedOffset >= 0) "GMT+$signedOffset" else "GMT$signedOffset"
        TimeZone.setDefault(TimeZone.getTimeZone(tzId))

        val eventEnd = eventStart + 3_600_000L
        wcs.queryHandler = { _, _, _, _, _ ->
            MatrixCursor(arrayOf("title", "begin", "end", "eventColor", "allDay", "calendar_id")).apply {
                addRow(arrayOf("Sync", eventStart, eventEnd, 0, 0, 1L))
            }
        }
        sys.queryHandler = { _, _, _, _, _ ->
            MatrixCursor(arrayOf("title", "dtstart", "dtend", "eventColor", "allDay", "calendar_id"))
        }

        val service = Robolectric.buildService(NextEventDataSourceService::class.java).create().get()

        // 24-hour mode even under Locale.US -> "15:xx Sync" (no AM/PM)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        val data24 = service.onComplicationRequest(
            ComplicationRequest(2, ComplicationType.SHORT_TEXT, true),
        ) as ShortTextComplicationData
        val text24 = data24.text.getTextAt(context.resources, Instant.ofEpochMilli(now)).toString()
        assertTrue("Expected 24h format starting with 15:, got '$text24'", text24.startsWith("15:"))
        assertFalse("24h format must not contain PM: '$text24'", text24.contains("PM"))

        // 12-hour mode -> "3:xx PM Sync"
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
        val data12 = service.onComplicationRequest(
            ComplicationRequest(2, ComplicationType.SHORT_TEXT, true),
        ) as ShortTextComplicationData
        val text12 = data12.text.getTextAt(context.resources, Instant.ofEpochMilli(now)).toString()
        assertTrue("Expected 12h format starting with 3: and containing PM, got '$text12'", text12.startsWith("3:") && text12.contains("PM"))
    }
}
