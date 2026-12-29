package ru.pampei.caldatasrc.companion

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import ru.pampei.caldatasrc.sync.CalendarSnapshot
import ru.pampei.caldatasrc.sync.CompanionProtocol
import ru.pampei.caldatasrc.sync.SnapshotCodec
import ru.pampei.caldatasrc.sync.SyncedEvent

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WearDataPusherTest {

    private lateinit var context: Context
    private lateinit var prefs: CalendarFilterPrefs
    private lateinit var transport: RecordingTransport

    private val baseTime = 1_750_000_000_000L

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences(CalendarFilterPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        prefs = CalendarFilterPrefs(context)
        transport = RecordingTransport()
    }

    @Test
    fun pushSnapshot_skipsUnchangedWithin45MinutesWhenNotForced() = runBlocking {
        val events = listOf(
            SyncedEvent("Standup", baseTime + 1_000L, baseTime + 2_000L, 0xFF42A5F5.toInt()),
        )
        val snap1 = makeSnapshot(baseTime, events)

        val res1 = WearDataPusher.pushSnapshot(context, snap1, force = false, prefs = prefs, transport = transport)
        assertTrue(res1 is PushResult.Pushed)
        assertEquals(1, transport.calls.size)
        assertEquals(baseTime, prefs.lastSyncedAt)
        assertEquals(1, prefs.lastEventCount)
        assertEquals(WearDataPusher.eventsHash(snap1), prefs.lastPayloadHash)
        assertNull(prefs.lastError)

        // Verify encoded bytes round-trip
        val decoded = SnapshotCodec.decode(transport.calls.last().bytes)
        assertEquals(snap1, decoded)

        // Same events 10 minutes later -> skipped
        val snap2 = makeSnapshot(baseTime + 10L * 60_000L, events)
        val res2 = WearDataPusher.pushSnapshot(context, snap2, force = false, prefs = prefs, transport = transport)
        assertEquals(PushResult.SkippedUnchanged, res2)
        assertEquals(1, transport.calls.size)
        assertEquals(baseTime, prefs.lastSyncedAt)
    }

    @Test
    fun pushSnapshot_pushesWhenEventsChangeWithin45Minutes() = runBlocking {
        val snap1 = makeSnapshot(
            baseTime,
            listOf(SyncedEvent("Meeting A", baseTime + 1_000L, baseTime + 2_000L, 0xFF42A5F5.toInt())),
        )
        WearDataPusher.pushSnapshot(context, snap1, force = false, prefs = prefs, transport = transport)

        val snap2 = makeSnapshot(
            baseTime + 5L * 60_000L,
            listOf(
                SyncedEvent("Meeting A", baseTime + 1_000L, baseTime + 2_000L, 0xFF42A5F5.toInt()),
                SyncedEvent("Meeting B", baseTime + 3_000L, baseTime + 4_000L, 0xFF66BB6A.toInt()),
            ),
        )
        val res2 = WearDataPusher.pushSnapshot(context, snap2, force = false, prefs = prefs, transport = transport)
        assertTrue(res2 is PushResult.Pushed)
        assertEquals(2, transport.calls.size)
        assertEquals(2, prefs.lastEventCount)
        assertEquals(baseTime + 5L * 60_000L, prefs.lastSyncedAt)
    }

    @Test
    fun pushSnapshot_pushesUnchangedAfter45Minutes() = runBlocking {
        val events = listOf(
            SyncedEvent("Standup", baseTime + 1_000L, baseTime + 2_000L, 0xFF42A5F5.toInt()),
        )
        val snap1 = makeSnapshot(baseTime, events)
        WearDataPusher.pushSnapshot(context, snap1, force = false, prefs = prefs, transport = transport)

        val later = baseTime + WearDataPusher.MIN_REFRESH_INTERVAL_MS
        val snap2 = makeSnapshot(later, events)
        val res2 = WearDataPusher.pushSnapshot(context, snap2, force = false, prefs = prefs, transport = transport)
        assertTrue(res2 is PushResult.Pushed)
        assertEquals(2, transport.calls.size)
        assertEquals(later, prefs.lastSyncedAt)
    }

    @Test
    fun pushSnapshot_forceAlwaysPushesEvenIfUnchanged() = runBlocking {
        val events = listOf(
            SyncedEvent("Standup", baseTime + 1_000L, baseTime + 2_000L, 0xFF42A5F5.toInt()),
        )
        val snap1 = makeSnapshot(baseTime, events)
        WearDataPusher.pushSnapshot(context, snap1, force = false, prefs = prefs, transport = transport)

        val snap2 = makeSnapshot(baseTime + 1_000L, events)
        val res2 = WearDataPusher.pushSnapshot(context, snap2, force = true, prefs = prefs, transport = transport)
        assertTrue(res2 is PushResult.Pushed)
        assertEquals(2, transport.calls.size)
        assertEquals(baseTime + 1_000L, prefs.lastSyncedAt)
    }

    @Test
    fun pushSnapshot_recordsErrorOnTransportFailure() = runBlocking {
        transport.shouldFailWith = RuntimeException("Wearable API unavailable")
        val snap = makeSnapshot(baseTime, emptyList())

        val res = WearDataPusher.pushSnapshot(context, snap, force = true, prefs = prefs, transport = transport)
        assertTrue(res is PushResult.Failed)
        assertEquals("Wearable API unavailable", (res as PushResult.Failed).reason)
        assertEquals("Wearable API unavailable", prefs.lastError)
        assertEquals(0L, prefs.lastSyncedAt)
    }

    private fun makeSnapshot(syncedAt: Long, events: List<SyncedEvent>): CalendarSnapshot {
        return CalendarSnapshot(
            syncedAt = syncedAt,
            coverageStart = syncedAt - CompanionProtocol.COMPANION_LOOKBACK_MS,
            coverageEnd = syncedAt + CompanionProtocol.COMPANION_LOOKAHEAD_MS,
            events = events,
        )
    }

    private data class TransportCall(
        val bytes: ByteArray,
        val syncedAt: Long,
        val schemaVersion: Int,
    )

    private class RecordingTransport : DataTransport {
        val calls = mutableListOf<TransportCall>()
        var shouldFailWith: Exception? = null

        override suspend fun putSnapshot(bytes: ByteArray, syncedAt: Long, schemaVersion: Int) {
            shouldFailWith?.let { throw it }
            calls += TransportCall(bytes, syncedAt, schemaVersion)
        }
    }
}
