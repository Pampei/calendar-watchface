package ru.pampei.caldatasrc.companion

import android.content.Context
import android.provider.CalendarContract
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CalendarSyncSchedulerTest {

    private lateinit var context: Context
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
    }

    @Test
    fun scheduleContentWatcher_enqueuesUniqueWorkWithCalendarUriTrigger() {
        CalendarSyncScheduler.scheduleContentWatcher(context)

        val infos = workManager.getWorkInfosForUniqueWork(CalendarSyncScheduler.WORK_CONTENT_WATCHER).get()
        assertEquals(1, infos.size)
        val info = infos.first()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)

        val triggers = info.constraints.contentUriTriggers
        assertEquals(1, triggers.size)
        val trigger = triggers.first()
        assertEquals(CalendarContract.CONTENT_URI, trigger.uri)
        assertTrue(trigger.isTriggeredForDescendants)
    }

    @Test
    fun schedulePeriodicFallback_enqueuesUniquePeriodicWork() {
        CalendarSyncScheduler.schedulePeriodicFallback(context)

        val infos = workManager.getWorkInfosForUniqueWork(CalendarSyncScheduler.WORK_PERIODIC_SYNC).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.first().state)
        assertEquals(
            CalendarSyncScheduler.PERIODIC_INTERVAL_MINUTES * 60_000L,
            infos.first().periodicityInfo?.repeatIntervalMillis,
        )
    }

    @Test
    fun ensureScheduled_registersBothContentWatcherAndPeriodicWork() {
        CalendarSyncScheduler.ensureScheduled(context)

        val watcher = workManager.getWorkInfosForUniqueWork(CalendarSyncScheduler.WORK_CONTENT_WATCHER).get()
        val periodic = workManager.getWorkInfosForUniqueWork(CalendarSyncScheduler.WORK_PERIODIC_SYNC).get()
        assertEquals(1, watcher.size)
        assertEquals(1, periodic.size)
        assertEquals(WorkInfo.State.ENQUEUED, watcher.first().state)
        assertEquals(WorkInfo.State.ENQUEUED, periodic.first().state)
    }

    @Test
    fun rearmContentWatcher_appendsWithoutCancellingExistingWork() {
        CalendarSyncScheduler.scheduleContentWatcher(context)
        CalendarSyncScheduler.rearmContentWatcher(context)

        val infos = workManager.getWorkInfosForUniqueWork(CalendarSyncScheduler.WORK_CONTENT_WATCHER).get()
        assertEquals(2, infos.size)
        assertTrue(infos.none { it.state == WorkInfo.State.CANCELLED })
    }
}
