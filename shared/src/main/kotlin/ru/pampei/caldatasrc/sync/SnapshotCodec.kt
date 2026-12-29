package ru.pampei.caldatasrc.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException

/**
 * Compact, dependency-free binary codec for [CalendarSnapshot].
 * Format (big-endian):
 *   int32 magic ("CALS" = 0x43414C53)
 *   int32 schemaVersion
 *   int64 syncedAt
 *   int64 coverageStart
 *   int64 coverageEnd
 *   int32 eventCount (0..MAX_EVENTS)
 *   repeated eventCount:
 *     int64 start
 *     int64 end
 *     int32 color
 *     int32 titleUtf8Length
 *     byte[titleUtf8Length] titleUtf8
 */
object SnapshotCodec {

    private const val MAGIC = 0x43414C53
    private const val MAX_TITLE_UTF8_BYTES = CompanionProtocol.MAX_TITLE_CHARS * 4

    fun encode(snapshot: CalendarSnapshot): ByteArray {
        val boundedEvents = if (snapshot.events.size > CompanionProtocol.MAX_EVENTS) {
            snapshot.events.subList(0, CompanionProtocol.MAX_EVENTS)
        } else {
            snapshot.events
        }
        val baos = ByteArrayOutputStream(64 + boundedEvents.size * 48)
        DataOutputStream(baos).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(snapshot.schemaVersion)
            out.writeLong(snapshot.syncedAt)
            out.writeLong(snapshot.coverageStart)
            out.writeLong(snapshot.coverageEnd)
            out.writeInt(boundedEvents.size)
            for (event in boundedEvents) {
                out.writeLong(event.start)
                out.writeLong(event.end)
                out.writeInt(event.color)
                val titleBytes = event.title
                    .take(CompanionProtocol.MAX_TITLE_CHARS)
                    .toByteArray(Charsets.UTF_8)
                out.writeInt(titleBytes.size)
                out.write(titleBytes)
            }
        }
        return baos.toByteArray()
    }

    fun decode(bytes: ByteArray?): CalendarSnapshot? {
        if (bytes == null || bytes.size < 36) return null
        return try {
            DataInputStream(ByteArrayInputStream(bytes)).use { input ->
                val magic = input.readInt()
                if (magic != MAGIC) return null
                val schemaVersion = input.readInt()
                if (schemaVersion != CompanionProtocol.SCHEMA_VERSION) return null
                val syncedAt = input.readLong()
                val coverageStart = input.readLong()
                val coverageEnd = input.readLong()
                val count = input.readInt()
                if (count < 0 || count > CompanionProtocol.MAX_EVENTS) return null
                val events = ArrayList<SyncedEvent>(count)
                for (i in 0 until count) {
                    val start = input.readLong()
                    val end = input.readLong()
                    val color = input.readInt()
                    val titleLen = input.readInt()
                    if (titleLen < 0 || titleLen > MAX_TITLE_UTF8_BYTES) return null
                    val titleBytes = ByteArray(titleLen)
                    input.readFully(titleBytes)
                    val title = String(titleBytes, Charsets.UTF_8)
                    events += SyncedEvent(title = title, start = start, end = end, color = color)
                }
                if (input.read() != -1) return null
                CalendarSnapshot(
                    schemaVersion = schemaVersion,
                    syncedAt = syncedAt,
                    coverageStart = coverageStart,
                    coverageEnd = coverageEnd,
                    events = events,
                )
            }
        } catch (_: EOFException) {
            null
        } catch (_: Exception) {
            null
        }
    }
}
