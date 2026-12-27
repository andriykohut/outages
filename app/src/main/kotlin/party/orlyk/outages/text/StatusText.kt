package party.orlyk.outages.text

import android.content.res.Resources
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.status.MinutesPerDay
import party.orlyk.outages.status.PowerStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The status of a place as shown on a card, a widget or a notification.
 *
 * [until] is null only when the schedule is unknown; [remaining] is null when no next change is known; [compact] is the headline
 * with the time of the next change on one line. [nextTime] is that time alone as a clock shows it, such as "16:30", and
 * [nextDay] names its day when that is not today, such as "завтра". Both are null when no next change is known.
 */
data class StatusLines(
    val headline: String,
    val until: String?,
    val remaining: String?,
    val compact: String,
    val nextTime: String?,
    val nextDay: String?,
)

/**
 * Formats [time], a Kyiv wall-clock time, relative to [today]: "16:30" on [today], "03:30 завтра" on the next day.
 * Midnight that ends [today] reads "24:00", and midnight that ends the next day reads "24:00 завтра".
 */
fun formatTime(
    time: LocalDateTime,
    today: LocalDate,
    res: Resources,
): String {
    val (clock, later) = clockAndDay(time, today)
    return if (later) res.getString(R.string.time_tomorrow, clock) else clock
}

/**
 * What a clock shows at [time], and whether the day of [time] comes after [today]. Midnight belongs to the day it
 * ends, where it reads "24:00".
 */
private fun clockAndDay(
    time: LocalDateTime,
    today: LocalDate,
): Pair<String, Boolean> {
    val endsPreviousDay = time.time == LocalTime(0, 0) && time.date > today
    val day = if (endsPreviousDay) time.date.minus(1, DateTimeUnit.DAY) else time.date
    val clock = if (endsPreviousDay) clockText(MinutesPerDay) else clockText(time.hour * 60 + time.minute)
    return clock to (day > today)
}

/**
 * The text lines for [status] as of [now]. [StatusLines.remaining] counts real minutes until the next change, rounded up.
 *
 * With [bySchedule] the headline and the compact line say what the schedule says, such as «За графіком світло є», and
 * not that the power is on or off, because the schedule may not hold. With [announcesLate], as in
 * [SourceInfo.announcesLate], power that has no known end reads as no outage announced, not as no more outages.
 */
fun Resources.statusLines(
    status: PowerStatus,
    now: Instant,
    bySchedule: Boolean = false,
    announcesLate: Boolean = false,
): StatusLines {
    val today = now.toLocalDateTime(Kyiv.zone).date
    return when (status) {
        is PowerStatus.On -> {
            val until = status.until
            val headline = getString(if (bySchedule) R.string.status_on_by_schedule else R.string.status_on)
            if (until == null) {
                val none = getString(if (announcesLate) R.string.none_announced else R.string.on_no_more)
                StatusLines(headline, none, remaining = null, compact = headline, nextTime = null, nextDay = null)
            } else {
                val time = formatTime(until, today, this)
                val (clock, later) = clockAndDay(until, today)
                StatusLines(
                    headline = headline,
                    until = getString(R.string.until_on, time),
                    remaining = remainingText(until, now),
                    compact = getString(if (bySchedule) R.string.compact_on_by_schedule else R.string.compact_on, time),
                    nextTime = clock,
                    nextDay = if (later) getString(R.string.tomorrow) else null,
                )
            }
        }

        is PowerStatus.Off -> {
            val time = formatTime(status.until, today, this)
            val (clock, later) = clockAndDay(status.until, today)
            StatusLines(
                headline = getString(if (bySchedule) R.string.status_off_by_schedule else R.string.status_off),
                until = getString(R.string.until_off, time),
                remaining = remainingText(status.until, now),
                compact = getString(if (bySchedule) R.string.compact_off_by_schedule else R.string.compact_off, time),
                nextTime = clock,
                nextDay = if (later) getString(R.string.tomorrow) else null,
            )
        }

        PowerStatus.Unknown -> {
            val headline = getString(R.string.status_unknown)
            StatusLines(headline, until = null, remaining = null, compact = headline, nextTime = null, nextDay = null)
        }

        PowerStatus.Emergency -> {
            val headline = getString(R.string.status_emergency)
            val until = getString(R.string.status_emergency_until)
            StatusLines(headline, until, remaining = null, compact = headline, nextTime = null, nextDay = null)
        }
    }
}

private fun Resources.remainingText(
    until: LocalDateTime,
    now: Instant,
): String {
    val left = (until.toKyivInstant() - now).coerceAtLeast(Duration.ZERO)
    val wholeMinutes = left.inWholeMinutes
    val minutes = if (left > wholeMinutes.minutes) wholeMinutes + 1 else wholeMinutes
    val hours = (minutes / 60).toInt()
    val rest = (minutes % 60).toInt()
    return when {
        hours > 0 && rest > 0 -> getString(R.string.remaining_hm, hours, rest)
        hours > 0 -> getString(R.string.remaining_h, hours)
        else -> getString(R.string.remaining_m, rest)
    }
}
