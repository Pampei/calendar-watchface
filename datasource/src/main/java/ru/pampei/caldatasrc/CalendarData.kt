package ru.pampei.caldatasrc

import android.content.ContentResolver
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.provider.CalendarContract
import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val DAY_MS = 86_400_000L
const val WINDOW_MS = 12 * 3_600_000L

data class TodayEvent(
    val title: String,
    val start: Long,
    val end: Long,
    val color: Int,
)

data class WindowEvents(
    val windowStart: Long,
    val windowEnd: Long,
    val events: List<TodayEvent>,
)

object CalendarData {

    private data class DedupKey(val start: Long, val end: Long, val title: String)

    /**
     * Computes the end of the 12-hour dial window starting at [windowStart].
     * On spring-forward DST transitions (where 12 real hours would span > 12
     * wall-clock hours and wrap past the start angle on a 12-hour dial),
     * clamps the window end to 12 wall-clock hours so angles never collide.
     */
    fun windowEndFor(
        windowStart: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long {
        val rawEnd = windowStart + WINDOW_MS
        val offsetDiff = timeZone.getOffset(rawEnd) - timeZone.getOffset(windowStart)
        return if (offsetDiff > 0) rawEnd - offsetDiff else rawEnd
    }

    /**
     * Loads calendar events intersecting the sliding 12-hour window
     * `[windowStart, windowEnd)` (default `[now, windowEndFor(now))`).
     * Returned events keep their original `start`/`end` timestamps so callers
     * can display the real start time (NextEvent) or clip arcs (RingRenderer).
     */
    fun loadWindow(
        context: Context,
        windowStart: Long = System.currentTimeMillis(),
        windowEnd: Long = windowEndFor(windowStart),
    ): WindowEvents {
        val companionSnapshot = CompanionStore.loadForWindow(
            context = context,
            windowStart = windowStart,
            now = windowStart,
        )
        if (companionSnapshot != null) {
            val companionEvents = companionSnapshot.events
                .asSequence()
                .filter {
                    it.end > it.start &&
                        it.end > windowStart &&
                        it.start < windowEnd &&
                        it.end - it.start < DAY_MS
                }
                .map { TodayEvent(it.title, it.start, it.end, it.color) }
                .sortedWith(compareBy<TodayEvent>({ it.start }, { it.end }, { it.title }))
                .toList()
            Log.d(
                TAG,
                "loadWindow [${fmt(windowStart)}..${fmt(windowEnd)}): events=${companionEvents.size} (source=companion syncedAt=${fmt(companionSnapshot.syncedAt)})",
            )
            companionEvents.take(8).forEach { e ->
                Log.d(TAG, "  event: ${fmt(e.start)}–${fmt(e.end)} '${e.title}' (color=${Integer.toHexString(e.color)})")
            }
            return WindowEvents(windowStart, windowEnd, companionEvents)
        }

        val colors = readCalendarColors(context)
        val list = mutableListOf<TodayEvent>()
        val wcsCounts = mutableMapOf<DedupKey, Int>()
        var skippedRecurring = 0
        var skippedAllDay = 0
        var wcsCount = 0

        // Primary source: Google's Wearable Calendar Service (WCS) — the same store the
        // Google Calendar app on the watch shows. Read-only, no permission required,
        // instances are pre-expanded (recurring events included).
        try {
            val uri = Uri.parse(
                "content://com.google.android.wearable.provider.calendar/instances/when/$windowStart/$windowEnd"
            )
            context.contentResolver.query(uri, WCS_PROJECTION, null, null, null)?.use { cursor ->
                val iT = cursor.getColumnIndex("title")
                val iB = cursor.getColumnIndex("begin")
                val iE = cursor.getColumnIndex("end")
                val iCol = cursor.getColumnIndex("eventColor")
                val iA = cursor.getColumnIndex("allDay")
                val iCal = cursor.getColumnIndex("calendar_id")
                while (cursor.moveToNext()) {
                    if (iA >= 0 && cursor.getInt(iA) != 0) continue
                    val start = if (iB >= 0) cursor.getLong(iB) else 0L
                    val end = if (iE >= 0) cursor.getLong(iE) else 0L
                    if (end <= start || end <= windowStart || start >= windowEnd) continue
                    if (end - start >= DAY_MS) continue
                    val eventColor = if (iCol >= 0) cursor.getInt(iCol) else 0
                    val calId = if (iCal >= 0) cursor.getLong(iCal) else 0L
                    val color = eventColor.takeIf { it != 0 }
                        ?: FALLBACK_COLORS[Math.floorMod(calId, FALLBACK_COLORS.size.toLong()).toInt()]
                    val title = if (iT >= 0) cursor.getString(iT).orEmpty() else ""
                    val key = DedupKey(start, end, title.trim())
                    wcsCounts[key] = (wcsCounts[key] ?: 0) + 1
                    list += TodayEvent(title, start, end, color)
                    wcsCount++
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "WCS query failed: ${e.message}")
        }

        // Secondary source: the system calendar provider (Samsung phone-watch channel,
        // local calendars). The watch's Samsung provider does not expand future events in
        // its Instances view, so read the raw Events table and filter for the window.
        var sysCount = 0
        try {
            val selection =
                "(${CalendarContract.Events.DELETED} IS NULL OR ${CalendarContract.Events.DELETED} = 0)" +
                    " AND (${CalendarContract.Events.STATUS} IS NULL OR ${CalendarContract.Events.STATUS} != ?)" +
                    " AND ${CalendarContract.Events.DTEND} > ?" +
                    " AND ${CalendarContract.Events.DTSTART} < ?"
            val selectionArgs = arrayOf(
                CalendarContract.Events.STATUS_CANCELED.toString(),
                windowStart.toString(),
                windowEnd.toString(),
            )
            context.contentResolver.query(
                CalendarContract.Events.CONTENT_URI,
                arrayOf(
                    CalendarContract.Events.TITLE,
                    CalendarContract.Events.DTSTART,
                    CalendarContract.Events.DTEND,
                    CalendarContract.Events.CALENDAR_ID,
                    CalendarContract.Events.RRULE,
                    CalendarContract.Events.ALL_DAY,
                    CalendarContract.Events.DELETED,
                    CalendarContract.Events.STATUS,
                ),
                selection,
                selectionArgs,
                CalendarContract.Events.DTSTART + " ASC",
            )?.use { cursor ->
                val iT = cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
                val iS = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
                val iE = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
                val iC = cursor.getColumnIndexOrThrow(CalendarContract.Events.CALENDAR_ID)
                val iR = cursor.getColumnIndex(CalendarContract.Events.RRULE)
                val iA = cursor.getColumnIndex(CalendarContract.Events.ALL_DAY)
                val iD = cursor.getColumnIndex(CalendarContract.Events.DELETED)
                val iSt = cursor.getColumnIndex(CalendarContract.Events.STATUS)
                while (cursor.moveToNext()) {
                    if (iD >= 0 && !cursor.isNull(iD) && cursor.getInt(iD) != 0) continue
                    if (iSt >= 0 && !cursor.isNull(iSt) &&
                        cursor.getInt(iSt) == CalendarContract.Events.STATUS_CANCELED
                    ) continue
                    val start = cursor.getLong(iS)
                    val end = cursor.getLong(iE)
                    if (end <= start) continue
                    val allDay = iA >= 0 && cursor.getInt(iA) != 0
                    if (allDay) {
                        skippedAllDay++
                        continue
                    }
                    val rrule = if (iR >= 0) cursor.getString(iR) else null
                    if (!rrule.isNullOrEmpty()) {
                        // v1: recurring events are not expanded
                        skippedRecurring++
                        continue
                    }
                    if (end <= windowStart || start >= windowEnd) continue
                    if (end - start >= DAY_MS) continue
                    val title = cursor.getString(iT).orEmpty()
                    val key = DedupKey(start, end, title.trim())
                    val remaining = wcsCounts[key] ?: 0
                    if (remaining > 0) {
                        wcsCounts[key] = remaining - 1
                        continue
                    }
                    val color = colors[cursor.getLong(iC)]
                        ?.takeIf { Color.alpha(it) != 0 }
                        ?: FALLBACK_COLORS[list.size % FALLBACK_COLORS.size]
                    list += TodayEvent(title, start, end, color)
                    sysCount++
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "System calendar permission denied: ${e.message}")
        } catch (e: Exception) {
            Log.w(TAG, "System calendar query failed: ${e.message}")
        }

        list.sortWith(compareBy<TodayEvent>({ it.start }, { it.end }, { it.title }))

        val window = WindowEvents(windowStart, windowEnd, list)
        Log.d(
            TAG,
            "loadWindow [${fmt(windowStart)}..${fmt(windowEnd)}): events=${list.size} (wcs=$wcsCount system=$sysCount; skipped: allDay=$skippedAllDay recurring=$skippedRecurring)",
        )
        if (Log.isLoggable(TAG, Log.VERBOSE)) {
            val names = readCalendarNames(context)
            Log.v(TAG, "  calendars=${names.size}")
            names.values.forEach { Log.v(TAG, "  calendar: $it") }
        }
        list.take(8).forEach { e ->
            Log.d(TAG, "  event: ${fmt(e.start)}–${fmt(e.end)} '${e.title}' (color=${Integer.toHexString(e.color)})")
        }
        return window
    }

    internal fun findNextEvent(events: List<TodayEvent>, now: Long): TodayEvent? =
        events
            .asSequence()
            .filter { it.end > now }
            .minWithOrNull(compareBy<TodayEvent>({ it.start }, { it.end }, { it.title }))

    private const val TAG = "CalData"

    private val WCS_PROJECTION = arrayOf(
        "title", "begin", "end", "eventColor", "allDay", "calendar_id",
    )

    private fun fmt(ts: Long): String =
        SimpleDateFormat("HH:mm", Locale.US).format(Date(ts))

    private fun readCalendarNames(context: Context): Map<Long, String> {
        return try {
            val map = mutableMapOf<Long, String>()
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf("_id", "name", "account_name", "account_type"),
                null,
                null,
                null,
            )?.use { cursor ->
                val iId = cursor.getColumnIndexOrThrow("_id")
                val iName = cursor.getColumnIndex("name")
                val iAcc = cursor.getColumnIndex("account_name")
                val iType = cursor.getColumnIndex("account_type")
                while (cursor.moveToNext()) {
                    val nm = if (iName >= 0) cursor.getString(iName) else "?"
                    val an = if (iAcc >= 0) cursor.getString(iAcc) else "?"
                    val at = if (iType >= 0) cursor.getString(iType) else "?"
                    map[cursor.getLong(iId)] = "$nm [$an/$at]"
                }
            }
            map
        } catch (e: Exception) {
            Log.w(TAG, "readCalendarNames failed: ${e.message}")
            emptyMap()
        }
    }

    private fun readCalendarColors(context: Context): Map<Long, Int> {
        return try {
            val map = mutableMapOf<Long, Int>()
            val resolver: ContentResolver = context.contentResolver
            resolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(
                    CalendarContract.Calendars._ID,
                    CalendarContract.Calendars.CALENDAR_COLOR,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val iId = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
                val iColor = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_COLOR)
                while (cursor.moveToNext()) {
                    map[cursor.getLong(iId)] = cursor.getInt(iColor)
                }
            }
            map
        } catch (e: Exception) {
            Log.w(TAG, "readCalendarColors failed: ${e.message}")
            emptyMap()
        }
    }

    private val FALLBACK_COLORS = intArrayOf(
        0xFFEF5350.toInt(),
        0xFFFF7043.toInt(),
        0xFFFFB74D.toInt(),
        0xFF66BB6A.toInt(),
        0xFF42A5F5.toInt(),
        0xFF7E57C2.toInt(),
        0xFFEC407A.toInt(),
        0xFF26C6DA.toInt(),
    )
}
