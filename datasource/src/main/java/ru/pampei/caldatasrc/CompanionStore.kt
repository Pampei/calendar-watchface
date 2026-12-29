package ru.pampei.caldatasrc

import android.content.Context
import android.util.Log
import ru.pampei.caldatasrc.sync.CalendarSnapshot
import ru.pampei.caldatasrc.sync.SnapshotCodec
import java.io.File

object CompanionStore {

    private const val TAG = "CalData"
    private const val FILE_NAME = "companion_snapshot.bin"
    private const val TMP_FILE_NAME = "companion_snapshot.bin.tmp"

    private val lock = Any()

    fun save(context: Context, snapshot: CalendarSnapshot) {
        val bytes = SnapshotCodec.encode(snapshot)
        synchronized(lock) {
            val target = snapshotFile(context)
            val tmp = tmpFile(context)
            try {
                target.parentFile?.mkdirs()
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    if (target.exists()) {
                        target.delete()
                    }
                    if (!tmp.renameTo(target)) {
                        target.writeBytes(bytes)
                        tmp.delete()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "CompanionStore.save failed: ${e.message}")
                runCatching { tmp.delete() }
            }
        }
    }

    fun load(context: Context): CalendarSnapshot? = synchronized(lock) {
        val target = snapshotFile(context)
        if (!target.exists()) return null
        try {
            SnapshotCodec.decode(target.readBytes())
        } catch (e: Exception) {
            Log.w(TAG, "CompanionStore.load failed: ${e.message}")
            null
        }
    }

    fun loadForWindow(
        context: Context,
        windowStart: Long,
        now: Long = windowStart,
    ): CalendarSnapshot? {
        val snapshot = load(context) ?: return null
        return snapshot.takeIf { it.isFreshAndCovers(windowStart = windowStart, now = now) }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            runCatching { snapshotFile(context).delete() }
            runCatching { tmpFile(context).delete() }
        }
    }

    private fun snapshotFile(context: Context): File {
        val appContext = context.applicationContext ?: context
        return File(appContext.filesDir, FILE_NAME)
    }

    private fun tmpFile(context: Context): File {
        val appContext = context.applicationContext ?: context
        return File(appContext.filesDir, TMP_FILE_NAME)
    }
}
