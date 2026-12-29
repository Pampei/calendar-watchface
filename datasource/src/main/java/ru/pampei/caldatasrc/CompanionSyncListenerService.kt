package ru.pampei.caldatasrc

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.WearableListenerService
import ru.pampei.caldatasrc.sync.CompanionProtocol
import ru.pampei.caldatasrc.sync.SnapshotCodec

class CompanionSyncListenerService : WearableListenerService() {

    override fun onDataChanged(dataEvents: DataEventBuffer) {
        for (event in dataEvents) {
            if (event.dataItem.uri.path != CompanionProtocol.DATA_PATH) continue
            when (event.type) {
                DataEvent.TYPE_CHANGED -> {
                    val bytes = DataMapItem.fromDataItem(event.dataItem)
                        .dataMap
                        .getByteArray(CompanionProtocol.KEY_PAYLOAD)
                    handlePayload(this, bytes)
                }

                DataEvent.TYPE_DELETED -> {
                    handleDeleted(this)
                }
            }
        }
    }

    companion object {
        private const val TAG = "CalData"

        internal fun handlePayload(context: Context, bytes: ByteArray?): Boolean {
            val snapshot = SnapshotCodec.decode(bytes)
            if (snapshot == null) {
                Log.w(TAG, "companion snapshot decode failed (bytes=${bytes?.size})")
                return false
            }
            CompanionStore.save(context, snapshot)
            Log.d(
                TAG,
                "companion snapshot saved (events=${snapshot.events.size}, syncedAt=${snapshot.syncedAt})",
            )
            ComplicationRefresh.refreshCalendar(context)
            return true
        }

        internal fun handleDeleted(context: Context) {
            CompanionStore.clear(context)
            Log.d(TAG, "companion snapshot deleted; cleared local cache")
            ComplicationRefresh.refreshCalendar(context)
        }
    }
}
