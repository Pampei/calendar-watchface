package ru.pampei.caldatasrc.companion

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.util.Log
import ru.pampei.caldatasrc.sync.CalendarSnapshot
import ru.pampei.caldatasrc.sync.CompanionProtocol
import ru.pampei.caldatasrc.sync.SyncedEvent
import java.util.Locale

object PhoneCalendarReader {

    private const val TAG = "PhoneCalendarReader"
    const val DAY_MS = 86_400_000L

    private val CALENDARS_PROJECTION = arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars.ACCOUNT_NAME,
        CalendarContract.Calendars.ACCOUNT_TYPE,
        CalendarContract.Calendars.CALENDAR_COLOR,
        CalendarContract.Calendars.VISIBLE,
    )

    private val INSTANCES_PROJECTION = arrayOf(
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
        CalendarContract.Instances.DISPLAY_COLOR,
        CalendarContract.Instances.EVENT_COLOR,
        CalendarContract.Instances.CALENDAR_COLOR,
        CalendarContract.Instances.CALENDAR_ID,
        CalendarContract.Instances.STATUS,
        CalendarContract.Instances.SELF_ATTENDEE_STATUS,
    )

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

    fun fallbackColor(calendarId: Long): Int {
        val index = Math.floorMod(calendarId, FALLBACK_COLORS.size.toLong()).toInt()
        return FALLBACK_COLORS[index]
    }

    fun normalizeColor(color: Int): Int = color or 0xFF000000.toInt()

    fun listCalendars(context: Context): List<CalendarInfo> {
        val result = mutableListOf<CalendarInfo>()
        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                CALENDARS_PROJECTION,
                null,
                null,
                null,
            )?.use { cursor ->
                val iId = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val iName = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val iAccName = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val iAccType = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val iColor = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val iVisible = cursor.getColumnIndex(CalendarContract.Calendars.VISIBLE)

                while (cursor.moveToNext()) {
                    if (iId < 0 || cursor.isNull(iId)) continue
                    val id = cursor.getLong(iId)
                    val displayName = if (iName >= 0 && !cursor.isNull(iName)) {
                        cursor.getString(iName).orEmpty()
                    } else {
                        ""
                    }
                    val accountName = if (iAccName >= 0 && !cursor.isNull(iAccName)) {
                        cursor.getString(iAccName).orEmpty()
                    } else {
                        ""
                    }
                    val accountType = if (iAccType >= 0 && !cursor.isNull(iAccType)) {
                        cursor.getString(iAccType).orEmpty()
                    } else {
                        ""
                    }
                    val rawColor = if (iColor >= 0 && !cursor.isNull(iColor)) cursor.getInt(iColor) else 0
                    val color = normalizeColor(rawColor.takeIf { it != 0 } ?: fallbackColor(id))
                    val visible = if (iVisible >= 0 && !cursor.isNull(iVisible)) {
                        cursor.getInt(iVisible) != 0
                    } else {
                        true
                    }
                    result += CalendarInfo(
                        id = id,
                        displayName = displayName,
                        accountName = accountName,
                        accountType = accountType,
                        color = color,
                        visible = visible,
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_CALENDAR permission missing while listing calendars: ${e.message}")
            return emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to list calendars: ${e.message}")
            return emptyList()
        }

        result.sortWith(
            compareBy<CalendarInfo>(
                { it.accountName.lowercase(Locale.ROOT) },
                { it.displayName.lowercase(Locale.ROOT) },
                { it.id },
            ),
        )
        return result
    }

    fun readSnapshot(
        context: Context,
        now: Long = System.currentTimeMillis(),
        prefs: CalendarFilterPrefs = CalendarFilterPrefs(context),
    ): CalendarSnapshot {
        val coverageStart = now - CompanionProtocol.COMPANION_LOOKBACK_MS
        val coverageEnd = now + CompanionProtocol.COMPANION_LOOKAHEAD_MS

        val calendars = listCalendars(context)
        if (calendars.isEmpty()) {
            return CalendarSnapshot(
                syncedAt = now,
                coverageStart = coverageStart,
                coverageEnd = coverageEnd,
                events = emptyList(),
            )
        }

        val selectedIds = calendars
            .asSequence()
            .filter { prefs.isSelected(it) }
            .map { it.id }
            .toSet()

        if (selectedIds.isEmpty()) {
            return CalendarSnapshot(
                syncedAt = now,
                coverageStart = coverageStart,
                coverageEnd = coverageEnd,
                events = emptyList(),
            )
        }

        val events = mutableListOf<SyncedEvent>()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, coverageStart)
            ContentUris.appendId(this, coverageEnd)
        }.build()

        try {
            context.contentResolver.query(
                uri,
                INSTANCES_PROJECTION,
                null,
                null,
                null,
            )?.use { cursor ->
                val iTitle = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val iBegin = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val iEnd = cursor.getColumnIndex(CalendarContract.Instances.END)
                val iAllDay = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val iDisplayColor = cursor.getColumnIndex(CalendarContract.Instances.DISPLAY_COLOR)
                val iEventColor = cursor.getColumnIndex(CalendarContract.Instances.EVENT_COLOR)
                val iCalColor = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_COLOR)
                val iCalId = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
                val iStatus = cursor.getColumnIndex(CalendarContract.Instances.STATUS)
                val iSelfStatus = cursor.getColumnIndex(CalendarContract.Instances.SELF_ATTENDEE_STATUS)

                while (cursor.moveToNext()) {
                    val allDay = if (iAllDay >= 0 && !cursor.isNull(iAllDay)) cursor.getInt(iAllDay) else 0
                    if (allDay != 0) continue

                    val start = if (iBegin >= 0 && !cursor.isNull(iBegin)) cursor.getLong(iBegin) else 0L
                    val end = if (iEnd >= 0 && !cursor.isNull(iEnd)) cursor.getLong(iEnd) else 0L
                    if (end <= start) continue
                    if (end - start >= DAY_MS) continue
                    if (end <= coverageStart || start >= coverageEnd) continue

                    val status = if (iStatus >= 0 && !cursor.isNull(iStatus)) cursor.getInt(iStatus) else -1
                    if (status == CalendarContract.Events.STATUS_CANCELED) continue

                    val selfStatus = if (iSelfStatus >= 0 && !cursor.isNull(iSelfStatus)) {
                        cursor.getInt(iSelfStatus)
                    } else {
                        -1
                    }
                    if (selfStatus == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue

                    val calId = if (iCalId >= 0 && !cursor.isNull(iCalId)) cursor.getLong(iCalId) else -1L
                    if (calId !in selectedIds) continue

                    val displayColor = if (iDisplayColor >= 0 && !cursor.isNull(iDisplayColor)) {
                        cursor.getInt(iDisplayColor)
                    } else {
                        0
                    }
                    val eventColor = if (iEventColor >= 0 && !cursor.isNull(iEventColor)) {
                        cursor.getInt(iEventColor)
                    } else {
                        0
                    }
                    val calColor = if (iCalColor >= 0 && !cursor.isNull(iCalColor)) {
                        cursor.getInt(iCalColor)
                    } else {
                        0
                    }
                    val rawColor = displayColor.takeIf { it != 0 }
                        ?: eventColor.takeIf { it != 0 }
                        ?: calColor.takeIf { it != 0 }
                        ?: fallbackColor(calId)
                    val color = normalizeColor(rawColor)

                    val title = if (iTitle >= 0 && !cursor.isNull(iTitle)) {
                        cursor.getString(iTitle).orEmpty()
                    } else {
                        ""
                    }

                    events += SyncedEvent(
                        title = title,
                        start = start,
                        end = end,
                        color = color,
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_CALENDAR permission missing while reading instances: ${e.message}")
            return CalendarSnapshot(
                syncedAt = now,
                coverageStart = coverageStart,
                coverageEnd = coverageEnd,
                events = emptyList(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read calendar instances: ${e.message}")
            return CalendarSnapshot(
                syncedAt = now,
                coverageStart = coverageStart,
                coverageEnd = coverageEnd,
                events = emptyList(),
            )
        }

        events.sortWith(compareBy({ it.start }, { it.end }, { it.title }))

        return CalendarSnapshot(
            syncedAt = now,
            coverageStart = coverageStart,
            coverageEnd = coverageEnd,
            events = events,
        )
    }
}
