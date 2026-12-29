package ru.pampei.caldatasrc.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class CalendarSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!hasCalendarPermission(applicationContext)) {
            return Result.success()
        }

        val force = inputData.getBoolean(KEY_FORCE, false)
        val fromWatcher = inputData.getBoolean(KEY_FROM_WATCHER, false)

        return try {
            val snapshot = PhoneCalendarReader.readSnapshot(applicationContext)
            WearDataPusher.pushSnapshot(
                context = applicationContext,
                snapshot = snapshot,
                force = force,
            )
            Result.success()
        } finally {
            if (fromWatcher && hasCalendarPermission(applicationContext)) {
                CalendarSyncScheduler.rearmContentWatcher(applicationContext)
            }
        }
    }

    companion object {
        const val KEY_FORCE = "force"
        const val KEY_FROM_WATCHER = "from_watcher"

        fun hasCalendarPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_CALENDAR,
            ) == PackageManager.PERMISSION_GRANTED
        }
    }
}
