package party.orlyk.outages.notify

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.data.Settings
import kotlin.time.Instant

/**
 * Whether [now], read on the clock of [zone], falls in the quiet hours of [settings]: from `quietStart` up to but not
 * including `quietEnd`, crossing midnight when the end is the earlier time. It is never quiet when quiet hours are
 * switched off or start and end are the same time.
 */
fun isQuiet(
    now: Instant,
    settings: Settings,
    zone: TimeZone,
): Boolean {
    val start = settings.quietStart
    val end = settings.quietEnd
    if (!settings.quietHoursEnabled || start == end) return false
    val time = now.toLocalDateTime(zone).time
    return if (start < end) time >= start && time < end else time >= start || time < end
}
