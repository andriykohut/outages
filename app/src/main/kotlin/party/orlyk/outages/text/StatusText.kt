package party.orlyk.outages.text

import android.content.res.Resources
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.status.MinutesPerDay
import party.orlyk.outages.status.PowerStatus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * The status of a place as shown on a card, a widget or a notification.
 *
 * [until] is null only when the schedule is unknown; [remaining] is null when no next change is known; [compact] is the headline
 * with the time of the next change on one line. [next] is that time alone as [formatTime] writes it, such as "16:30" or
 * "03:30 завтра", and null when no next change is known.
 */
data class StatusLines(
    val headline: String,
    val until: String?,
    val remaining: String?,
    val compact: String,
    val next: String?,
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
    val endsPreviousDay = time.time == LocalTime(0, 0) && time.date > today
    val day = if (endsPreviousDay) time.date.minus(1, DateTimeUnit.DAY) else time.date
    val clock = if (endsPreviousDay) clockText(MinutesPerDay) else clockText(time.hour * 60 + time.minute)
    return if (day > today) res.getString(R.string.time_tomorrow, clock) else clock
}

/** The text lines for [status] as of [now]. [StatusLines.remaining] counts real minutes until the next change, rounded up. */
fun Resources.statusLines(
    status: PowerStatus,
    now: Instant,
): StatusLines {
    val today = now.toLocalDateTime(Kyiv.zone).date
    return when (status) {
        is PowerStatus.On -> {
            val until = status.until
            if (until == null) {
                val headline = getString(R.string.status_on)
                StatusLines(headline, getString(R.string.on_no_more), remaining = null, compact = headline, next = null)
            } else {
                val time = formatTime(until, today, this)
                StatusLines(
                    headline = getString(R.string.status_on),
                    until = getString(R.string.until_on, time),
                    remaining = remainingText(until, now),
                    compact = getString(R.string.compact_on, time),
                    next = time,
                )
            }
        }

        is PowerStatus.Off -> {
            val time = formatTime(status.until, today, this)
            StatusLines(
                headline = getString(R.string.status_off),
                until = getString(R.string.until_off, time),
                remaining = remainingText(status.until, now),
                compact = getString(R.string.compact_off, time),
                next = time,
            )
        }

        PowerStatus.Unknown -> {
            val headline = getString(R.string.status_unknown)
            StatusLines(headline, until = null, remaining = null, compact = headline, next = null)
        }
    }
}

private fun Resources.remainingText(
    until: LocalDateTime,
    now: Instant,
): String {
    val left = (until.toInstant(Kyiv.zone) - now).coerceAtLeast(Duration.ZERO)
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
