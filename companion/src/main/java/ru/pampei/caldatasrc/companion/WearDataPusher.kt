package ru.pampei.caldatasrc.companion

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import ru.pampei.caldatasrc.sync.CalendarSnapshot
import ru.pampei.caldatasrc.sync.CompanionProtocol
import ru.pampei.caldatasrc.sync.SnapshotCodec

interface DataTransport {
    suspend fun putSnapshot(bytes: ByteArray, syncedAt: Long, schemaVersion: Int)
}

class WearableDataTransport(private val context: Context) : DataTransport {
    override suspend fun putSnapshot(bytes: ByteArray, syncedAt: Long, schemaVersion: Int) {
        val request = PutDataMapRequest.create(CompanionProtocol.DATA_PATH).apply {
            dataMap.putByteArray(CompanionProtocol.KEY_PAYLOAD, bytes)
            dataMap.putLong(CompanionProtocol.KEY_SYNCED_AT, syncedAt)
            dataMap.putInt(CompanionProtocol.KEY_SCHEMA_VERSION, schemaVersion)
        }.asPutDataRequest().setUrgent()

        Wearable.getDataClient(context).putDataItem(request).await()
    }
}

sealed class PushResult {
    data class Pushed(val eventCount: Int, val payloadBytes: Int) : PushResult()
    data object SkippedUnchanged : PushResult()
    data class Failed(val reason: String) : PushResult()
}

data class WatchStatus(
    val connectedNodeNames: List<String>,
    val watchAppReachable: Boolean,
    val error: String? = null,
)

object WearDataPusher {

    private const val TAG = "WearDataPusher"
    const val MIN_REFRESH_INTERVAL_MS = 45L * 60_000L

    fun eventsHash(snapshot: CalendarSnapshot): Int = snapshot.events.hashCode()

    suspend fun pushSnapshot(
        context: Context,
        snapshot: CalendarSnapshot,
        force: Boolean = false,
        prefs: CalendarFilterPrefs = CalendarFilterPrefs(context),
        transport: DataTransport = WearableDataTransport(context),
        now: Long = snapshot.syncedAt,
    ): PushResult {
        val hash = eventsHash(snapshot)
        val lastSyncedAt = prefs.lastSyncedAt
        val elapsed = now - lastSyncedAt

        if (!force &&
            lastSyncedAt > 0L &&
            hash == prefs.lastPayloadHash &&
            elapsed in 0 until MIN_REFRESH_INTERVAL_MS
        ) {
            return PushResult.SkippedUnchanged
        }

        val bytes = SnapshotCodec.encode(snapshot)
        return try {
            transport.putSnapshot(
                bytes = bytes,
                syncedAt = snapshot.syncedAt,
                schemaVersion = snapshot.schemaVersion,
            )
            prefs.recordSuccess(
                syncedAt = snapshot.syncedAt,
                eventCount = snapshot.events.size,
                payloadHash = hash,
            )
            PushResult.Pushed(eventCount = snapshot.events.size, payloadBytes = bytes.size)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: e::class.java.simpleName
            Log.w(TAG, "Failed to push snapshot to watch: $reason", e)
            prefs.recordError(reason)
            PushResult.Failed(reason)
        }
    }

    suspend fun queryWatchStatus(context: Context): WatchStatus {
        return try {
            val nodes = Wearable.getNodeClient(context).connectedNodes.await()
            val names = nodes.map { it.displayName.ifBlank { it.id } }
            val capability = Wearable.getCapabilityClient(context)
                .getCapability(CompanionProtocol.CAPABILITY_WATCH, CapabilityClient.FILTER_REACHABLE)
                .await()
            WatchStatus(
                connectedNodeNames = names,
                watchAppReachable = capability.nodes.isNotEmpty(),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = e.message ?: e::class.java.simpleName
            Log.w(TAG, "Failed to query watch status: $reason")
            WatchStatus(
                connectedNodeNames = emptyList(),
                watchAppReachable = false,
                error = reason,
            )
        }
    }
}
