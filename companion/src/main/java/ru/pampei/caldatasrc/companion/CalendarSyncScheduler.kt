package ru.pampei.caldatasrc.companion

import android.content.Context
import android.provider.CalendarContract
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

object CalendarSyncScheduler {

    const val WORK_CONTENT_WATCHER = "calendar_content_watcher"
    const val WORK_PERIODIC_SYNC = "calendar_periodic_sync"
    const val WORK_IMMEDIATE_SYNC = "calendar_immediate_sync"

    const val PERIODIC_INTERVAL_MINUTES = 30L
    const val CONTENT_TRIGGER_UPDATE_DELAY_SECONDS = 2L
    const val CONTENT_TRIGGER_MAX_DELAY_SECONDS = 10L

    fun scheduleContentWatcher(
        context: Context,
        policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
    ) {
        val constraints = Constraints.Builder()
            .addContentUriTrigger(CalendarContract.CONTENT_URI, true)
            .setTriggerContentUpdateDelay(CONTENT_TRIGGER_UPDATE_DELAY_SECONDS, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(CONTENT_TRIGGER_MAX_DELAY_SECONDS, TimeUnit.SECONDS)
            .build()

        val request = OneTimeWorkRequestBuilder<CalendarSyncWorker>()
            .setConstraints(constraints)
            .setInputData(
                workDataOf(
                    CalendarSyncWorker.KEY_FORCE to false,
                    CalendarSyncWorker.KEY_FROM_WATCHER to true,
                ),
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_CONTENT_WATCHER,
            policy,
            request,
        )
    }

    /**
     * Rearms the content watcher from inside a running watcher worker without cancelling
     * the currently executing work item.
     */
    fun rearmContentWatcher(context: Context) {
        scheduleContentWatcher(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
    }

    fun schedulePeriodicFallback(context: Context) {
        val request = PeriodicWorkRequestBuilder<CalendarSyncWorker>(
            PERIODIC_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
            .setInitialDelay(PERIODIC_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .setInputData(
                workDataOf(
                    CalendarSyncWorker.KEY_FORCE to false,
                    CalendarSyncWorker.KEY_FROM_WATCHER to false,
                ),
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_PERIODIC_SYNC,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun enqueueImmediateSync(context: Context, force: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<CalendarSyncWorker>()
            .setInputData(
                workDataOf(
                    CalendarSyncWorker.KEY_FORCE to force,
                    CalendarSyncWorker.KEY_FROM_WATCHER to false,
                ),
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_IMMEDIATE_SYNC,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun ensureScheduled(context: Context) {
        scheduleContentWatcher(context)
        schedulePeriodicFallback(context)
    }
}
