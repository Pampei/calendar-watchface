package ru.pampei.caldatasrc.sync

object CompanionProtocol {
    const val SCHEMA_VERSION = 1

    /** Wear OS Data Layer path for the synced calendar snapshot. */
    const val DATA_PATH = "/calendar/events"

    /** Wear OS MessageClient path sent by the watch to request an immediate push from the phone. */
    const val MSG_REQUEST_SYNC = "/calendar/sync/request"

    /** DataMap keys inside [DATA_PATH]. */
    const val KEY_PAYLOAD = "payload"
    const val KEY_SYNCED_AT = "synced_at"
    const val KEY_SCHEMA_VERSION = "schema_version"

    /** Capabilities declared in res/values/wear.xml on watch and phone respectively. */
    const val CAPABILITY_WATCH = "pampei_calendar_watch"
    const val CAPABILITY_PHONE = "pampei_calendar_phone"

    /** Maximum age of a companion snapshot before the watch falls back to WCS/system calendar. */
    const val COMPANION_TTL_MS = 24L * 3_600_000L

    /** Lookback included before `now` when the phone queries CalendarContract.Instances. */
    const val COMPANION_LOOKBACK_MS = 1L * 3_600_000L

    /** Lookahead included after `now` so the watch can shift its 12h window offline for up to 24h. */
    const val COMPANION_LOOKAHEAD_MS = 36L * 3_600_000L

    /** Maximum tolerated forward clock skew between phone and watch timestamps. */
    const val CLOCK_SKEW_TOLERANCE_MS = 15L * 60_000L

    const val MAX_EVENTS = 500
    const val MAX_TITLE_CHARS = 256
}

data class SyncedEvent(
    val title: String,
    val start: Long,
    val end: Long,
    val color: Int,
)

data class CalendarSnapshot(
    val schemaVersion: Int = CompanionProtocol.SCHEMA_VERSION,
    val syncedAt: Long,
    val coverageStart: Long,
    val coverageEnd: Long,
    val events: List<SyncedEvent>,
) {
    /**
     * Returns true when this snapshot is fresh relative to [now] and covers [windowStart],
     * meaning the watch should treat it as the authoritative calendar source.
     */
    fun isFreshAndCovers(
        windowStart: Long,
        now: Long = windowStart,
    ): Boolean {
        if (schemaVersion != CompanionProtocol.SCHEMA_VERSION) return false
        if (now - syncedAt > CompanionProtocol.COMPANION_TTL_MS) return false
        if (syncedAt > now + CompanionProtocol.CLOCK_SKEW_TOLERANCE_MS) return false
        if (coverageEnd <= coverageStart) return false
        return coverageStart <= windowStart && coverageEnd > windowStart
    }

    /** True when both snapshots carry the exact same ordered list of events. */
    fun hasSameEventsAs(other: CalendarSnapshot): Boolean = events == other.events
}
