package ru.pampei.caldatasrc

import android.content.ComponentName
import android.content.Context
import android.database.MatrixCursor
import android.provider.CalendarContract
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import ru.pampei.caldatasrc.sync.CalendarSnapshot
import ru.pampei.caldatasrc.sync.CompanionProtocol
import ru.pampei.caldatasrc.sync.SnapshotCodec
import ru.pampei.caldatasrc.sync.SyncedEvent
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CompanionSyncTest {

    private val wcsAuthority = "com.google.android.wearable.provider.calendar"

    private lateinit var context: Context
    private lateinit var originalRequester: (Context, ComponentName) -> Unit
    private val requestedComponents = mutableListOf<ComponentName>()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        CompanionStore.clear(context)
        originalRequester = ComplicationRefresh.requester
        requestedComponents.clear()
        ComplicationRefresh.requester = { _, component -> requestedComponents += component }
    }

    @After
    fun tearDown() {
        CompanionStore.clear(context)
        ComplicationRefresh.requester = originalRequester
    }

    private fun todayAt(hour: Int, minute: Int = 0): Long =
        Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    private fun snapshotFor(
        now: Long,
        events: List<SyncedEvent>,
        syncedAt: Long = now - 60_000L,
        coverageStart: Long = now - CompanionProtocol.COMPANION_LOOKBACK_MS,
        coverageEnd: Long = now + CompanionProtocol.COMPANION_LOOKAHEAD_MS,
    ): CalendarSnapshot = CalendarSnapshot(
        syncedAt = syncedAt,
        coverageStart = coverageStart,
        coverageEnd = coverageEnd,
        events = events,
    )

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

    private fun registerProviders(
        wcsRows: List<Array<Any?>> = emptyList(),
        sysRows: List<Array<Any?>> = emptyList(),
    ) {
        val wcsProvider = FakeCalendarProvider().apply {
            queryHandler = { _, _, _, _, _ -> wcsCursor(wcsRows) }
        }
        val sysProvider = FakeCalendarProvider().apply {
            queryHandler = { uri, _, _, _, _ ->
                if (uri == CalendarContract.Events.CONTENT_URI) {
                    sysEventsCursor(sysRows)
                } else {
                    MatrixCursor(emptyArray())
                }
            }
        }
        ShadowContentResolver.registerProviderInternal(wcsAuthority, wcsProvider)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, sysProvider)
    }

    @Test
    fun storeSavesLoadsOverwritesClearsAndHandlesCorruptFile() {
        val now = todayAt(10)
        assertNull(CompanionStore.load(context))

        val first = snapshotFor(
            now = now,
            events = listOf(SyncedEvent("Standup", todayAt(11), todayAt(12), 0xFF42A5F5.toInt())),
        )
        CompanionStore.save(context, first)
        assertEquals(first, CompanionStore.load(context))
        assertEquals(first, CompanionStore.loadForWindow(context, windowStart = now, now = now))

        val second = snapshotFor(
            now = now,
            syncedAt = now,
            events = listOf(
                SyncedEvent("Review", todayAt(13), todayAt(14), 0xFF66BB6A.toInt()),
                SyncedEvent("Demo", todayAt(15), todayAt(16), 0xFFEF5350.toInt()),
            ),
        )
        CompanionStore.save(context, second)
        assertEquals(second, CompanionStore.load(context))

        // Corrupt file must safely return null
        File(context.filesDir, "companion_snapshot.bin").writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
        assertNull(CompanionStore.load(context))
        assertNull(CompanionStore.loadForWindow(context, windowStart = now, now = now))

        CompanionStore.save(context, first)
        assertEquals(first, CompanionStore.load(context))
        CompanionStore.clear(context)
        assertNull(CompanionStore.load(context))
    }

    @Test
    fun handlePayloadSavesSnapshotAndRefreshesCalendarComplications() {
        val now = todayAt(10)
        val snapshot = snapshotFor(
            now = now,
            events = listOf(SyncedEvent("Phone Sync", todayAt(11), todayAt(12), 0xFF42A5F5.toInt())),
        )
        val bytes = SnapshotCodec.encode(snapshot)

        val accepted = CompanionSyncListenerService.handlePayload(context, bytes)

        assertTrue(accepted)
        assertEquals(snapshot, CompanionStore.load(context))
        assertEquals(
            setOf(
                CalendarRingDataSourceService::class.java.name,
                NextEventDataSourceService::class.java.name,
            ),
            requestedComponents.map { it.className }.toSet(),
        )
    }

    @Test
    fun handlePayloadWithCorruptBytesPreservesExistingCacheAndSkipsRefresh() {
        val now = todayAt(10)
        val existing = snapshotFor(
            now = now,
            events = listOf(SyncedEvent("Existing", todayAt(11), todayAt(12), 0xFF42A5F5.toInt())),
        )
        CompanionStore.save(context, existing)

        assertFalse(CompanionSyncListenerService.handlePayload(context, null))
        assertFalse(CompanionSyncListenerService.handlePayload(context, byteArrayOf(0x10, 0x20, 0x30)))
        assertEquals(existing, CompanionStore.load(context))
        assertTrue(requestedComponents.isEmpty())
    }

    @Test
    fun handleDeletedClearsCacheAndRefreshesCalendarComplications() {
        val now = todayAt(10)
        CompanionStore.save(
            context,
            snapshotFor(now = now, events = listOf(SyncedEvent("Old", todayAt(11), todayAt(12), 0xFF42A5F5.toInt()))),
        )

        CompanionSyncListenerService.handleDeleted(context)

        assertNull(CompanionStore.load(context))
        assertEquals(
            setOf(
                CalendarRingDataSourceService::class.java.name,
                NextEventDataSourceService::class.java.name,
            ),
            requestedComponents.map { it.className }.toSet(),
        )
    }

    @Test
    fun loadWindowUsesFreshCompanionSnapshotExclusivelyWithoutMixingWcsOrSystem() {
        val now = todayAt(8)
        registerProviders(
            wcsRows = listOf(
                arrayOf("Stale WCS Event", todayAt(9), todayAt(10), 0xFFEF5350.toInt(), 0, 1L),
            ),
            sysRows = listOf(
                arrayOf("Stale System Event", todayAt(10), todayAt(11), 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
            ),
        )

        val phoneEvent = SyncedEvent("Phone Event", todayAt(11), todayAt(12), 0xFF66BB6A.toInt())
        CompanionStore.save(context, snapshotFor(now = now, events = listOf(phoneEvent)))

        val window = CalendarData.loadWindow(context, windowStart = now)
        assertEquals(1, window.events.size)
        assertEquals(TodayEvent("Phone Event", todayAt(11), todayAt(12), 0xFF66BB6A.toInt()), window.events.first())
    }

    @Test
    fun loadWindowWithEmptyFreshCompanionSnapshotReturnsZeroEventsWithoutWcsFallback() {
        val now = todayAt(8)
        registerProviders(
            wcsRows = listOf(
                arrayOf("Deleted On Phone", todayAt(9), todayAt(10), 0xFFEF5350.toInt(), 0, 1L),
            ),
        )

        CompanionStore.save(context, snapshotFor(now = now, events = emptyList()))

        val window = CalendarData.loadWindow(context, windowStart = now)
        assertTrue("Expected 0 events when fresh companion snapshot is empty", window.events.isEmpty())
    }

    @Test
    fun loadWindowFiltersCompanionEventsBySlidingWindowAndDurationAndSorts() {
        val windowStart = todayAt(8)
        val windowEnd = windowStart + WINDOW_MS // 20:00
        val color = 0xFF42A5F5.toInt()

        val events = listOf(
            // Ended right at windowStart -> excluded (end <= windowStart)
            SyncedEvent("Ended Before", todayAt(7), windowStart, color),
            // Starts right at windowEnd -> excluded (start >= windowEnd)
            SyncedEvent("Starts At End", windowEnd, windowEnd + 3_600_000L, color),
            // Invalid end <= start -> excluded
            SyncedEvent("Zero Length", todayAt(10), todayAt(10), color),
            // >= 24h duration -> excluded
            SyncedEvent("All Day Span", todayAt(9), todayAt(9) + DAY_MS, color),
            // Valid, intentionally unsorted to verify (start, end, title) ordering
            SyncedEvent("Late", todayAt(15), todayAt(16), color),
            SyncedEvent("Beta", todayAt(10), todayAt(11), color),
            SyncedEvent("Alpha", todayAt(10), todayAt(11), color),
            SyncedEvent("Short", todayAt(10), todayAt(10, 30), color),
            // Partially overlapping windowStart -> included
            SyncedEvent("Ongoing", todayAt(7, 30), todayAt(8, 30), color),
        )
        CompanionStore.save(context, snapshotFor(now = windowStart, events = events))

        val window = CalendarData.loadWindow(context, windowStart = windowStart, windowEnd = windowEnd)
        assertEquals(
            listOf("Ongoing", "Short", "Alpha", "Beta", "Late"),
            window.events.map { it.title },
        )
    }

    @Test
    fun loadWindowFallsBackToWcsAndSystemWhenSnapshotIsStaleOrCleared() {
        val now = todayAt(8)
        registerProviders(
            wcsRows = listOf(
                arrayOf("WCS Fallback", todayAt(9), todayAt(10), 0xFFEF5350.toInt(), 0, 1L),
            ),
            sysRows = listOf(
                arrayOf("System Fallback", todayAt(11), todayAt(12), 1L, null, 0, 0, CalendarContract.Events.STATUS_CONFIRMED),
            ),
        )

        // Stale snapshot (> 24h old) -> must fall back to WCS + System
        val stale = snapshotFor(
            now = now,
            syncedAt = now - CompanionProtocol.COMPANION_TTL_MS - 1_000L,
            events = listOf(SyncedEvent("Stale Companion", todayAt(10), todayAt(11), 0xFF42A5F5.toInt())),
        )
        CompanionStore.save(context, stale)

        val windowFromStale = CalendarData.loadWindow(context, windowStart = now)
        assertEquals(listOf("WCS Fallback", "System Fallback"), windowFromStale.events.map { it.title })

        // Fresh snapshot takes over, then clear() falls back again
        val fresh = snapshotFor(
            now = now,
            events = listOf(SyncedEvent("Fresh Companion", todayAt(10), todayAt(11), 0xFF42A5F5.toInt())),
        )
        CompanionStore.save(context, fresh)
        assertEquals(listOf("Fresh Companion"), CalendarData.loadWindow(context, windowStart = now).events.map { it.title })

        CompanionStore.clear(context)
        val windowAfterClear = CalendarData.loadWindow(context, windowStart = now)
        assertEquals(listOf("WCS Fallback", "System Fallback"), windowAfterClear.events.map { it.title })
    }
}
