package ru.pampei.caldatasrc.companion

import android.content.Context
import android.content.SharedPreferences

data class CalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val color: Int,
    val visible: Boolean,
)

class CalendarFilterPrefs(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
    )

    val excludedIds: Set<Long>
        get() = readIdSet(KEY_EXCLUDED_IDS)

    val includedIds: Set<Long>
        get() = readIdSet(KEY_INCLUDED_IDS)

    fun isSelected(cal: CalendarInfo): Boolean {
        val idStr = cal.id.toString()
        val included = prefs.getStringSet(KEY_INCLUDED_IDS, emptySet()).orEmpty()
        if (idStr in included) return true
        val excluded = prefs.getStringSet(KEY_EXCLUDED_IDS, emptySet()).orEmpty()
        if (idStr in excluded) return false
        return cal.visible
    }

    fun setSelected(calendarId: Long, selected: Boolean) {
        val idStr = calendarId.toString()
        val included = prefs.getStringSet(KEY_INCLUDED_IDS, emptySet()).orEmpty().toMutableSet()
        val excluded = prefs.getStringSet(KEY_EXCLUDED_IDS, emptySet()).orEmpty().toMutableSet()
        if (selected) {
            included.add(idStr)
            excluded.remove(idStr)
        } else {
            excluded.add(idStr)
            included.remove(idStr)
        }
        prefs.edit()
            .putStringSet(KEY_INCLUDED_IDS, included)
            .putStringSet(KEY_EXCLUDED_IDS, excluded)
            .apply()
    }

    var lastSyncedAt: Long
        get() = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SYNCED_AT, value).apply()

    var lastEventCount: Int
        get() = prefs.getInt(KEY_LAST_EVENT_COUNT, 0)
        set(value) = prefs.edit().putInt(KEY_LAST_EVENT_COUNT, value).apply()

    var lastPayloadHash: Int
        get() = prefs.getInt(KEY_LAST_PAYLOAD_HASH, 0)
        set(value) = prefs.edit().putInt(KEY_LAST_PAYLOAD_HASH, value).apply()

    var lastError: String?
        get() = prefs.getString(KEY_LAST_ERROR, null)
        set(value) = prefs.edit().putString(KEY_LAST_ERROR, value).apply()

    fun recordSuccess(syncedAt: Long, eventCount: Int, payloadHash: Int) {
        prefs.edit()
            .putLong(KEY_LAST_SYNCED_AT, syncedAt)
            .putInt(KEY_LAST_EVENT_COUNT, eventCount)
            .putInt(KEY_LAST_PAYLOAD_HASH, payloadHash)
            .remove(KEY_LAST_ERROR)
            .apply()
    }

    fun recordError(error: String) {
        prefs.edit()
            .putString(KEY_LAST_ERROR, error)
            .apply()
    }

    private fun readIdSet(key: String): Set<Long> {
        return prefs.getStringSet(key, emptySet())
            .orEmpty()
            .mapNotNull { it.toLongOrNull() }
            .toSet()
    }

    companion object {
        const val PREFS_NAME = "companion_calendar_prefs"
        private const val KEY_EXCLUDED_IDS = "excluded_ids"
        private const val KEY_INCLUDED_IDS = "included_ids"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at"
        private const val KEY_LAST_EVENT_COUNT = "last_event_count"
        private const val KEY_LAST_PAYLOAD_HASH = "last_payload_hash"
        private const val KEY_LAST_ERROR = "last_error"
    }
}
