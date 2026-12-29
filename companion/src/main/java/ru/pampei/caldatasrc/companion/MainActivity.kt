package ru.pampei.caldatasrc.companion

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.pampei.caldatasrc.sync.SyncedEvent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var prefs: CalendarFilterPrefs
    private lateinit var watchStatusText: TextView
    private lateinit var permissionContainer: LinearLayout
    private lateinit var syncStatusText: TextView
    private lateinit var syncErrorText: TextView
    private lateinit var syncNowButton: Button
    private lateinit var calendarsContainer: LinearLayout
    private lateinit var previewContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = CalendarFilterPrefs(this)
        setContentView(buildContentView())
    }

    override fun onResume() {
        super.onResume()
        if (CalendarSyncWorker.hasCalendarPermission(this)) {
            CalendarSyncScheduler.ensureScheduled(this)
        }
        refreshAll()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_READ_CALENDAR &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            CalendarSyncScheduler.ensureScheduled(this)
            refreshAll()
            triggerImmediatePush(force = true)
        } else {
            refreshAll()
        }
    }

    private fun buildContentView(): View {
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val rootScroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(16)
            setPadding(pad, pad, pad, pad)
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                bars.left,
                bars.top,
                bars.right,
                bars.bottom,
            )
            insets
        }

        // Header
        content.addView(
            TextView(this).apply {
                text = getString(R.string.app_name)
                textSize = 22f
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        content.addView(
            TextView(this).apply {
                text = getString(R.string.subtitle)
                textSize = 14f
                alpha = 0.75f
                setPadding(0, dp(4), 0, dp(16))
            },
        )

        // Watch connection status
        content.addView(sectionHeader(getString(R.string.section_watch), dp(8)))
        watchStatusText = TextView(this).apply {
            text = getString(R.string.watch_checking)
            textSize = 14f
            setPadding(0, dp(4), 0, dp(16))
        }
        content.addView(watchStatusText)

        // Permission section
        permissionContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(16))
            addView(sectionHeader(getString(R.string.section_permission), dp(4)))
            addView(
                TextView(this@MainActivity).apply {
                    text = getString(R.string.permission_needed)
                    textSize = 14f
                    setPadding(0, dp(4), 0, dp(8))
                },
            )
            addView(
                Button(this@MainActivity).apply {
                    text = getString(R.string.permission_grant_button)
                    setOnClickListener {
                        requestPermissions(
                            arrayOf(Manifest.permission.READ_CALENDAR),
                            REQ_READ_CALENDAR,
                        )
                    }
                },
            )
        }
        content.addView(permissionContainer)

        // Sync status section
        content.addView(sectionHeader(getString(R.string.section_sync), dp(4)))
        syncStatusText = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(4), 0, dp(4))
        }
        content.addView(syncStatusText)

        syncErrorText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#D32F2F"))
            visibility = View.GONE
            setPadding(0, 0, 0, dp(8))
        }
        content.addView(syncErrorText)

        syncNowButton = Button(this).apply {
            text = getString(R.string.sync_now_button)
            setOnClickListener { triggerImmediatePush(force = true) }
        }
        content.addView(
            syncNowButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(16)
            },
        )

        // Calendars list section
        content.addView(sectionHeader(getString(R.string.section_calendars), dp(4)))
        calendarsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        content.addView(calendarsContainer)

        // Upcoming events preview section
        content.addView(sectionHeader(getString(R.string.section_preview), dp(4)))
        previewContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        content.addView(previewContainer)

        rootScroll.addView(content)
        return rootScroll
    }

    private fun sectionHeader(title: String, topPaddingPx: Int): TextView {
        return TextView(this).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, topPaddingPx, 0, 0)
        }
    }

    private fun refreshAll() {
        val hasPerm = CalendarSyncWorker.hasCalendarPermission(this)
        permissionContainer.visibility = if (hasPerm) View.GONE else View.VISIBLE
        syncNowButton.isEnabled = hasPerm

        updateSyncStatusView()
        refreshWatchStatus()

        if (hasPerm) {
            refreshCalendarsAndPreview()
        } else {
            calendarsContainer.removeAllViews()
            previewContainer.removeAllViews()
        }
    }

    private fun updateSyncStatusView() {
        val lastSynced = prefs.lastSyncedAt
        if (lastSynced <= 0L) {
            syncStatusText.text = getString(R.string.sync_never)
        } else {
            val formatted = SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())
                .format(Date(lastSynced))
            syncStatusText.text = getString(
                R.string.sync_last_status,
                formatted,
                prefs.lastEventCount,
            )
        }

        val err = prefs.lastError
        if (err.isNullOrBlank()) {
            syncErrorText.visibility = View.GONE
        } else {
            syncErrorText.text = getString(R.string.sync_last_error, err)
            syncErrorText.visibility = View.VISIBLE
        }
    }

    private fun refreshWatchStatus() {
        watchStatusText.text = getString(R.string.watch_checking)
        uiScope.launch {
            val status = withContext(Dispatchers.IO) {
                WearDataPusher.queryWatchStatus(applicationContext)
            }
            watchStatusText.text = when {
                status.error != null -> getString(R.string.watch_error, status.error)
                status.connectedNodeNames.isEmpty() -> getString(R.string.watch_disconnected)
                status.watchAppReachable -> getString(
                    R.string.watch_connected_ready,
                    status.connectedNodeNames.joinToString(", "),
                )
                else -> getString(
                    R.string.watch_connected_no_app,
                    status.connectedNodeNames.joinToString(", "),
                )
            }
        }
    }

    private fun refreshCalendarsAndPreview() {
        uiScope.launch {
            val (calendars, upcomingEvents) = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val cals = PhoneCalendarReader.listCalendars(applicationContext)
                val snapshot = PhoneCalendarReader.readSnapshot(applicationContext, now = now, prefs = prefs)
                val upcoming = snapshot.events
                    .filter { it.end > now }
                    .take(MAX_PREVIEW_EVENTS)
                cals to upcoming
            }
            renderCalendars(calendars)
            renderPreview(upcomingEvents)
        }
    }

    private fun triggerImmediatePush(force: Boolean) {
        if (!CalendarSyncWorker.hasCalendarPermission(this)) return
        syncNowButton.isEnabled = false
        syncStatusText.text = getString(R.string.sync_in_progress)

        uiScope.launch {
            val upcomingEvents = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                val snapshot = PhoneCalendarReader.readSnapshot(applicationContext, now = now, prefs = prefs)
                WearDataPusher.pushSnapshot(
                    context = applicationContext,
                    snapshot = snapshot,
                    force = force,
                    prefs = prefs,
                )
                snapshot.events
                    .filter { it.end > now }
                    .take(MAX_PREVIEW_EVENTS)
            }
            syncNowButton.isEnabled = true
            updateSyncStatusView()
            renderPreview(upcomingEvents)
        }
    }

    private fun renderCalendars(calendars: List<CalendarInfo>) {
        calendarsContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        if (calendars.isEmpty()) {
            calendarsContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.calendars_empty)
                    textSize = 14f
                    alpha = 0.7f
                },
            )
            return
        }

        for (cal in calendars) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }

            val checkbox = CheckBox(this).apply {
                isChecked = prefs.isSelected(cal)
                setOnCheckedChangeListener { _, isChecked ->
                    prefs.setSelected(cal.id, isChecked)
                    triggerImmediatePush(force = true)
                }
            }
            row.addView(checkbox)

            row.addView(
                colorDotView(cal.color, dp(12)),
                LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(10)
                },
            )

            val labels = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            labels.addView(
                TextView(this).apply {
                    text = cal.displayName.ifBlank { "#${cal.id}" }
                    textSize = 15f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
            labels.addView(
                TextView(this).apply {
                    text = cal.accountName.ifBlank { getString(R.string.calendar_no_account) }
                    textSize = 12f
                    alpha = 0.7f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
            row.addView(
                labels,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )

            calendarsContainer.addView(row)
        }
    }

    private fun renderPreview(events: List<SyncedEvent>) {
        previewContainer.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        if (events.isEmpty()) {
            previewContainer.addView(
                TextView(this).apply {
                    text = getString(R.string.preview_empty)
                    textSize = 14f
                    alpha = 0.7f
                },
            )
            return
        }

        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        for (event in events) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }

            row.addView(
                colorDotView(event.color, dp(10)),
                LinearLayout.LayoutParams(dp(10), dp(10)).apply {
                    marginEnd = dp(10)
                },
            )

            val timeText = "${timeFmt.format(Date(event.start))}–${timeFmt.format(Date(event.end))}"
            row.addView(
                TextView(this).apply {
                    text = timeText
                    textSize = 13f
                    alpha = 0.8f
                    setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
                },
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply {
                    marginEnd = dp(10)
                },
            )

            row.addView(
                TextView(this).apply {
                    text = event.title.ifBlank { getString(R.string.untitled_event) }
                    textSize = 14f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )

            previewContainer.addView(row)
        }
    }

    private fun colorDotView(color: Int, sizePx: Int): View {
        return View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setSize(sizePx, sizePx)
            }
        }
    }

    companion object {
        private const val REQ_READ_CALENDAR = 1001
        private const val MAX_PREVIEW_EVENTS = 8
    }
}
