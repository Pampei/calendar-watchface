package ru.pampei.caldatasrc.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotCodecTest {

    @Test
    fun roundTripPreservesEventsIncludingUnicode() {
        val original = CalendarSnapshot(
            syncedAt = 1_700_000_000_000L,
            coverageStart = 1_699_996_400_000L,
            coverageEnd = 1_700_129_600_000L,
            events = listOf(
                SyncedEvent("Рабочий созвон — K2 Cloud", 1_700_001_000_000L, 1_700_004_600_000L, 0xFF42A5F5.toInt()),
                SyncedEvent("", 1_700_005_000_000L, 1_700_008_600_000L, 0xFFEF5350.toInt()),
            ),
        )
        val encoded = SnapshotCodec.encode(original)
        val decoded = SnapshotCodec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun roundTripEmptySnapshot() {
        val empty = CalendarSnapshot(
            syncedAt = 10_000L,
            coverageStart = 9_000L,
            coverageEnd = 50_000L,
            events = emptyList(),
        )
        val decoded = SnapshotCodec.decode(SnapshotCodec.encode(empty))
        assertEquals(empty, decoded)
    }

    @Test
    fun encodeCapsEventCountAndTitleLength() {
        val hugeTitle = "Ж".repeat(CompanionProtocol.MAX_TITLE_CHARS + 50)
        val manyEvents = (0 until CompanionProtocol.MAX_EVENTS + 25).map { idx ->
            SyncedEvent(hugeTitle, idx * 1000L, idx * 1000L + 500L, 0xFF66BB6A.toInt())
        }
        val snapshot = CalendarSnapshot(
            syncedAt = 100L,
            coverageStart = 0L,
            coverageEnd = 1_000_000L,
            events = manyEvents,
        )
        val decoded = SnapshotCodec.decode(SnapshotCodec.encode(snapshot))
        assertNotNull(decoded)
        assertEquals(CompanionProtocol.MAX_EVENTS, decoded!!.events.size)
        assertEquals(CompanionProtocol.MAX_TITLE_CHARS, decoded.events.first().title.length)
    }

    @Test
    fun decodeRejectsCorruptTruncatedAndTrailingBytes() {
        assertNull(SnapshotCodec.decode(null))
        assertNull(SnapshotCodec.decode(ByteArray(0)))
        assertNull(SnapshotCodec.decode(ByteArray(40)))

        val valid = SnapshotCodec.encode(
            CalendarSnapshot(
                syncedAt = 1000L,
                coverageStart = 500L,
                coverageEnd = 5000L,
                events = listOf(SyncedEvent("Meet", 1000L, 2000L, -1)),
            ),
        )
        assertNull(SnapshotCodec.decode(valid.copyOf(valid.size - 1)))
        assertNull(SnapshotCodec.decode(valid + byteArrayOf(0x00)))

        val wrongSchema = valid.copyOf()
        wrongSchema[7] = 99
        assertNull(SnapshotCodec.decode(wrongSchema))
    }

    @Test
    fun isFreshAndCoversChecksTtlSkewAndCoverage() {
        val base = 1_700_000_000_000L
        val snapshot = CalendarSnapshot(
            syncedAt = base,
            coverageStart = base - CompanionProtocol.COMPANION_LOOKBACK_MS,
            coverageEnd = base + CompanionProtocol.COMPANION_LOOKAHEAD_MS,
            events = emptyList(),
        )
        assertTrue(snapshot.isFreshAndCovers(windowStart = base))
        assertTrue(snapshot.isFreshAndCovers(windowStart = base + 12 * 3_600_000L))
        assertTrue(snapshot.isFreshAndCovers(windowStart = base - 5 * 60_000L))

        // Expired (> 24h old)
        assertFalse(snapshot.isFreshAndCovers(windowStart = base + CompanionProtocol.COMPANION_TTL_MS + 1L))
        // Past coverageEnd
        assertFalse(snapshot.isFreshAndCovers(windowStart = base + CompanionProtocol.COMPANION_LOOKAHEAD_MS, now = base + 1000L))
        // Before coverageStart
        assertFalse(snapshot.isFreshAndCovers(windowStart = base - CompanionProtocol.COMPANION_LOOKBACK_MS - 1L, now = base))
        // Future clock skew beyond tolerance
        assertFalse(snapshot.isFreshAndCovers(windowStart = base, now = base - CompanionProtocol.CLOCK_SKEW_TOLERANCE_MS - 1L))
    }
}
