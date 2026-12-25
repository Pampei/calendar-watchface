package ru.pampei.caldatasrc

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import java.util.Calendar
import java.util.TimeZone

object ComplicationRefresh {

    private const val TAG = "CalData"
    internal const val ACTION_MIDNIGHT_REFRESH = "ru.pampei.caldatasrc.ACTION_MIDNIGHT_REFRESH"
    private const val MIDNIGHT_REQUEST_CODE = 1001

    internal var requester: (Context, ComponentName) -> Unit = { context, component ->
        ComplicationDataSourceUpdateRequester.create(context, component).requestUpdateAll()
    }

    fun refreshAll(context: Context) {
        refresh(
            context,
            CalendarRingDataSourceService::class.java,
            NextEventDataSourceService::class.java,
            DateImageDataSourceService::class.java,
        )
    }

    fun refreshCalendar(context: Context) {
        refresh(
            context,
            CalendarRingDataSourceService::class.java,
            NextEventDataSourceService::class.java,
        )
    }

    fun scheduleNextMidnight(
        context: Context,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ) {
        val appContext = context.applicationContext ?: context
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = nextMidnightMillis(nowMillis, timeZone)
        val intent = Intent(appContext, ComplicationRefreshReceiver::class.java).apply {
            action = ACTION_MIDNIGHT_REFRESH
        }
        val pendingIntent = PendingIntent.getBroadcast(
            appContext,
            MIDNIGHT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC, triggerAt, pendingIntent)
        } catch (e: Exception) {
            Log.w(TAG, "failed to schedule midnight refresh", e)
        }
    }

    internal fun nextMidnightMillis(
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val cal = Calendar.getInstance(timeZone).apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    private fun refresh(context: Context, vararg services: Class<*>) {
        val appContext = context.applicationContext ?: context
        for (service in services) {
            val component = ComponentName(appContext, service)
            try {
                requester(appContext, component)
                Log.d(TAG, "requested complication update: ${service.simpleName}")
            } catch (e: Exception) {
                Log.w(TAG, "failed to request update for ${service.simpleName}", e)
            }
        }
    }
}
