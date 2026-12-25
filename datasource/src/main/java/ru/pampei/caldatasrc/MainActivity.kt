package ru.pampei.caldatasrc

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var button: Button
    private var wasGranted = false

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
        val note = TextView(this).apply {
            text = getString(R.string.note)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 56, 44, 56)
            addView(hint)
            addView(Space(this@MainActivity).also {
                it.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    28,
                )
            })
            addView(statusView)
            addView(button)
            addView(Space(this@MainActivity).also {
                it.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    28,
                )
            })
            addView(note)
        }
        setContentView(layout)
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
    }

    companion object {
        private const val REQUEST_CALENDAR = 1
        private const val KEY_WAS_GRANTED = "was_granted"
    }
}
