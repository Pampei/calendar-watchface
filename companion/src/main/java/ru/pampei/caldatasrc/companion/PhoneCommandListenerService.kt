package ru.pampei.caldatasrc.companion

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import ru.pampei.caldatasrc.sync.CompanionProtocol

class PhoneCommandListenerService : WearableListenerService() {

    override fun onMessageReceived(messageEvent: MessageEvent) {
        if (messageEvent.path == CompanionProtocol.MSG_REQUEST_SYNC) {
            CalendarSyncScheduler.enqueueImmediateSync(this, force = true)
        }
    }
}
