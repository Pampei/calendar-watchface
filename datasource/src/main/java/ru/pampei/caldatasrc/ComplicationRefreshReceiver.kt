package ru.pampei.caldatasrc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

class ComplicationRefreshReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in HANDLED_ACTIONS) return
        Log.d("CalData", "refresh receiver triggered by $action")
        ComplicationRefresh.refreshAll(context)
        ComplicationRefresh.scheduleNextMidnight(context)
    }

    companion object {
        internal val HANDLED_ACTIONS = setOf(
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_LOCALE_CHANGED,
            ComplicationRefresh.ACTION_MIDNIGHT_REFRESH,
        )
    }
}
