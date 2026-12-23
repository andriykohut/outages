package party.orlyk.outages.text

import android.content.res.Resources
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.alarm.Countdown
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.status.Outage

/** The title and body of a notification. */
data class NotificationText(
    val title: String,
    val text: String,
)

/** The alert for a schedule that changed: the place's [label] and which ranges moved. */
fun Resources.changeNotification(
    label: String,
    old: List<TimeRange>,
    new: List<TimeRange>,
): NotificationText = NotificationText(getString(R.string.notif_change_title, label), changeText(old, new))

/** The alert for a schedule published for [day]: the place's [label] and the ranges of the day. */
fun Resources.publishedNotification(
    label: String,
    day: DayLabel,
    ranges: List<TimeRange>,
): NotificationText {
    val title = if (day == DayLabel.TODAY) R.string.notif_published_today_title else R.string.notif_published_tomorrow_title
    return NotificationText(getString(title, label), rangesText(ranges))
}

/** The warning shortly before [outage] starts; times are relative to [today], so a time after midnight is marked as tomorrow. */
fun Resources.headsUpNotification(
    label: String,
    outage: Outage,
    today: LocalDate,
): NotificationText {
    val start = formatTime(outage.start, today, this)
    val end = formatTime(outage.end, today, this)
    return NotificationText(getString(R.string.notif_heads_up_title, label, start), getString(R.string.notif_heads_up_text, start, end))
}

/**
 * The text beside the timer of [countdown]. It names the time that the timer counts to, relative to [today] as in
 * [formatTime], because Android moves the timer by itself but not a text with the minutes that are left.
 */
fun Resources.countdownNotification(
    label: String,
    countdown: Countdown,
    today: LocalDate,
): NotificationText {
    val start = formatTime(countdown.outage.start, today, this)
    val end = formatTime(countdown.outage.end, today, this)
    return if (countdown.started) {
        NotificationText(getString(R.string.notif_countdown_during_title, end), getString(R.string.notif_countdown_during_text, label))
    } else {
        NotificationText(
            getString(R.string.notif_countdown_before_title, start),
            getString(R.string.notif_countdown_before_text, label, start, end),
        )
    }
}

/** The alert at the scheduled [end] of an outage at the place [label]; the time is relative to [today], as in [formatTime]. */
fun Resources.powerBackNotification(
    label: String,
    end: LocalDateTime,
    today: LocalDate,
): NotificationText =
    NotificationText(
        getString(R.string.notif_power_back_title, label),
        getString(R.string.notif_power_back_text, formatTime(end, today, this)),
    )

/** The morning summary with one line per place; a null list of ranges is a place whose schedule is not known. */
fun Resources.summaryNotification(entries: List<Pair<String, List<TimeRange>?>>): NotificationText =
    NotificationText(
        getString(R.string.notif_summary_title),
        entries.joinToString("\n") { (label, ranges) ->
            getString(R.string.notif_summary_line, label, ranges?.let { rangesText(it) } ?: getString(R.string.summary_unknown))
        },
    )
