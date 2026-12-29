package ru.pampei.caldatasrc

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import ru.pampei.caldatasrc.sync.CompanionProtocol
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var button: Button
    private lateinit var companionStatusView: TextView
    private lateinit var syncButton: Button
    private var wasGranted = false
    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wasGranted = savedInstanceState?.getBoolean(KEY_WAS_GRANTED, hasCalendarPermission())
            ?: hasCalendarPermission()

        val hint = TextView(this).apply {
            text = getString(R.string.hint)
        }
        statusView = TextView(this)
        button = Button(this).apply {
            text = getString(R.string.grant)
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQUEST_CALENDAR)
            }
        }
        companionStatusView = TextView(this)
        syncButton = Button(this).apply {
            text = getString(R.string.companion_sync_button)
            setOnClickListener {
                requestPhoneSync()
            }
        }
        val note = TextView(this).apply {
            text = getString(R.string.note)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 56, 44, 56)
            addView(hint)
            addView(spacer(28))
            addView(statusView)
            addView(button)
            addView(spacer(24))
            addView(companionStatusView)
            addView(syncButton)
            addView(spacer(24))
            addView(note)
        }
        val scroll = ScrollView(this).apply {
            addView(layout)
        }
        setContentView(scroll)
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WAS_GRANTED, wasGranted)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CALENDAR &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            wasGranted = true
            ComplicationRefresh.refreshCalendar(this)
        }
        refresh()
    }

    private fun spacer(heightPx: Int): Space = Space(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            heightPx,
        )
    }

    private fun hasCalendarPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_CALENDAR,
        ) == PackageManager.PERMISSION_GRANTED

    private fun refresh() {
        val granted = hasCalendarPermission()
        if (granted && !wasGranted) {
            ComplicationRefresh.refreshCalendar(this)
        }
        wasGranted = granted
        statusView.text = getString(if (granted) R.string.granted else R.string.denied)
        button.visibility = if (granted) Button.GONE else Button.VISIBLE
        refreshCompanionStatus()
    }

    private fun refreshCompanionStatus() {
        val snapshot = CompanionStore.load(this)
        companionStatusView.text = if (snapshot != null) {
            val formattedTime = SimpleDateFormat("HH:mm", Locale.US).format(Date(snapshot.syncedAt))
            getString(R.string.companion_status_synced, snapshot.events.size, formattedTime)
        } else {
            getString(R.string.companion_status_empty)
        }
    }

    private fun requestPhoneSync() {
        val appContext = applicationContext ?: this
        syncButton.isEnabled = false
        activityScope.launch {
            val sentCount = withContext(Dispatchers.IO) {
                try {
                    val nodes = Wearable.getNodeClient(appContext).connectedNodes.await()
                    val messageClient = Wearable.getMessageClient(appContext)
                    var count = 0
                    for (node in nodes) {
                        try {
                            messageClient
                                .sendMessage(node.id, CompanionProtocol.MSG_REQUEST_SYNC, ByteArray(0))
                                .await()
                            count++
                        } catch (e: Exception) {
                            Log.w(TAG, "Failed to send sync request to node ${node.id}: ${e.message}")
                        }
                    }
                    count
                } catch (e: Exception) {
                    Log.w(TAG, "Wearable sync request failed: ${e.message}")
                    0
                }
            }
            syncButton.isEnabled = true
            companionStatusView.text = getString(
                if (sentCount > 0) R.string.companion_sync_requested else R.string.companion_sync_no_phone,
            )
        }
    }

    companion object {
        private const val TAG = "CalData"
        private const val REQUEST_CALENDAR = 1
        private const val KEY_WAS_GRANTED = "was_granted"
    }
}
