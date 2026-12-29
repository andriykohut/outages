package party.orlyk.outages.ui.state

import android.content.res.Resources
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toJavaLocalDate
import party.orlyk.outages.R
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.history.DayTotal
import party.orlyk.outages.history.GroupState
import party.orlyk.outages.history.GroupUpdate
import party.orlyk.outages.history.HistoryStats
import party.orlyk.outages.history.PeriodTotal
import party.orlyk.outages.history.groupUpdates
import party.orlyk.outages.history.historyStats
import party.orlyk.outages.text.changeText
import party.orlyk.outages.text.clockText
import party.orlyk.outages.text.rangesText
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val DaysInWeek = 7

/** What the history screen shows of one place. [stats] is null when there is no day to count. */
data class HistoryView(
    val changes: ChangesView,
    val stats: StatsView?,
)

/** How the schedule of the day named in [title] changed; the newest of [rows] is the first. */
data class ChangesView(
    val title: String,
    val summary: String?,
    val rows: List<ChangeRow>,
    val foot: String,
)

/**
 * One change of the schedule, or with [isFirstSchedule] the hours that the day began with. [bars] are the day's hours
 * before and after it, null unless it changed them.
 */
data class ChangeRow(
    val time: String,
    val timeNote: String?,
    val text: String,
    val bars: Pair<List<TimeRange>, List<TimeRange>>?,
    val isFirstSchedule: Boolean = false,
)

/**
 * The hours without power summed up. [headline] is the hours of the last seven days, or, when none are known, how many
 * days have none. [extra] counts the days that the headline leaves out.
 */
data class StatsView(
    val headline: String,
    val note: String,
    val extra: String?,
    val sections: List<StatSection>,
    val foot: String,
)

/** Rows that share one scale. [description] says them all in a sentence, for a screen reader. */
data class StatSection(
    val label: String,
    val rows: List<StatRow>,
    val description: String,
)

/**
 * The hours of a day or of a longer period. [share] is their part of the section's highest value, from 0 to 1.
 * [value] is null when no hours are known, and [note] then says why.
 */
data class StatRow(
    val label: String,
    val value: String?,
    val share: Float,
    val note: String?,
    val isToday: Boolean = false,
)

/** Puts a group's history in the words of the language that [resources] resolve to. */
class HistoryViewFactory(
    private val resources: Resources,
) {
    private val locale = Locale.forLanguageTag(resources.getString(R.string.date_locale))
    private val hours = DecimalFormat("0.#", DecimalFormatSymbols(locale)).apply { roundingMode = RoundingMode.HALF_UP }

    /**
     * The view of [history] on the Kyiv date [today]. An answer from before [today] names its last day by the date only.
     * [source] is null when the app does not know the source; its id then stands for its name.
     */
    fun view(
        history: HistoryResponse,
        source: SourceInfo?,
        today: LocalDate,
    ): HistoryView {
        val sourceName = source?.name ?: history.sourceId
        val announcesLate = source?.announcesLate == true
        val isCurrent = history.today == today
        return HistoryView(
            changes = changes(history, sourceName, announcesLate, isCurrent),
            stats = historyStats(history)?.let { stats(it, history, sourceName, announcesLate, isCurrent) },
        )
    }

    private fun changes(
        history: HistoryResponse,
        sourceName: String,
        announcesLate: Boolean,
        isCurrent: Boolean,
    ): ChangesView {
        val updates = groupUpdates(history.versions, history.group)
        val ofTheDay = updates.filter { it.old != null && it.publishedAt.date == history.today }
        val date = history.today.text("d MMMM")
        return ChangesView(
            title = if (isCurrent) resources.getString(R.string.history_today, date) else date,
            summary =
                when {
                    !isCurrent -> null
                    updates.isEmpty() -> resources.getString(R.string.today_unknown)
                    ofTheDay.isEmpty() -> resources.getString(R.string.history_no_updates)
                    else -> resources.getQuantityString(R.plurals.history_updates, ofTheDay.size, ofTheDay.size, ofTheDay.first().clock())
                },
            rows =
                updates.map { update ->
                    val isLatest = isCurrent && update == ofTheDay.firstOrNull()
                    ChangeRow(
                        update.clock(),
                        timeNote(update, history.today, isLatest, isCurrent),
                        text(update, date, announcesLate),
                        bars(update),
                        isFirstSchedule = update.old == null && update.new is GroupState.Hours,
                    )
                },
            foot = resources.getString(R.string.history_changes_foot, sourceName, history.group),
        )
    }

    private fun timeNote(
        update: GroupUpdate,
        date: LocalDate,
        isLatest: Boolean,
        isCurrent: Boolean,
    ): String? {
        val published = update.publishedAt.date
        return when {
            isLatest -> resources.getString(R.string.history_latest)
            published == date -> null
            isCurrent && published == date.minus(1, DateTimeUnit.DAY) -> resources.getString(R.string.history_yesterday)
            else -> published.text("dd.MM")
        }
    }

    private fun text(
        update: GroupUpdate,
        date: String,
        announcesLate: Boolean,
    ): String {
        val old = update.old
        return when (val new = update.new) {
            GroupState.Emergency -> {
                resources.getString(R.string.day_emergency)
            }

            GroupState.Waiting -> {
                resources.getString(if (old == GroupState.Emergency) R.string.history_waiting else R.string.history_withdrawn)
            }

            is GroupState.Hours -> {
                val hadNotice = (old as? GroupState.Hours)?.notice == true
                listOfNotNull(
                    hoursText(old, new.ranges, date, announcesLate),
                    when (new.notice) {
                        hadNotice -> null
                        true -> resources.getString(R.string.history_notice)
                        false -> resources.getString(R.string.history_notice_end)
                    },
                ).joinToString("\n")
            }
        }
    }

    /** What an update to the hours [new] says about them, or null when they are the same as in [old]. */
    private fun hoursText(
        old: GroupState?,
        new: List<TimeRange>,
        date: String,
        announcesLate: Boolean,
    ): String? {
        val words = if (new.isEmpty() && announcesLate) resources.getString(R.string.none_announced) else resources.rangesText(new)
        return when (old) {
            null -> {
                val off = if (new.isEmpty()) words else resources.getString(R.string.history_off, words)
                resources.getString(R.string.history_first, date, off)
            }

            is GroupState.Hours -> {
                if (old.ranges == new) {
                    null
                } else {
                    resources.changeText(old.ranges, new, announcesLate).replaceFirstChar { it.titlecase(locale) }
                }
            }

            GroupState.Emergency, GroupState.Waiting -> {
                resources.getString(R.string.history_back, words)
            }
        }
    }

    private fun bars(update: GroupUpdate): Pair<List<TimeRange>, List<TimeRange>>? {
        val old = (update.old as? GroupState.Hours)?.ranges
        val new = (update.new as? GroupState.Hours)?.ranges
        return if (old == null || new == null || old == new) null else old to new
    }

    private fun stats(
        stats: HistoryStats,
        history: HistoryResponse,
        sourceName: String,
        announcesLate: Boolean,
        isCurrent: Boolean,
    ): StatsView {
        val week = stats.week
        val hoursKnown = week.minutesOff != null
        val isLastWeek = isCurrent && stats.days.size == DaysInWeek
        val since = week.start.text("d MMMM")
        val counts = week.unknownDays()
        return StatsView(
            headline = week.minutesOff?.let(::hoursText) ?: counts.first(),
            note =
                when {
                    isLastWeek -> resources.getString(if (hoursKnown) R.string.history_week_note else R.string.history_week_unknown)
                    else -> resources.getString(if (hoursKnown) R.string.history_since_note else R.string.history_since_unknown, since)
                },
            extra = plus(if (hoursKnown) counts else counts.drop(1)),
            sections =
                listOfNotNull(
                    section(R.string.history_days, stats.days, { it.minutesOff }) { day, share ->
                        row(
                            day,
                            share,
                            isCurrent && day.date == history.today,
                        )
                    },
                    section(R.string.history_weeks, stats.weeks, { it.minutesOff }) { week, share -> row(week, weekLabel(week), share) },
                    section(
                        R.string.history_months,
                        stats.months,
                        { it.minutesOff },
                    ) { month, share -> row(month, monthLabel(month), share) },
                ),
            foot =
                resources.getString(
                    if (announcesLate) R.string.history_stats_foot_late else R.string.history_stats_foot,
                    sourceName,
                    history.group,
                ),
        )
    }

    private fun <T> section(
        label: Int,
        totals: List<T>,
        minutesOff: (T) -> Int?,
        row: (T, Float) -> StatRow,
    ): StatSection? {
        if (totals.isEmpty()) return null
        val longest = totals.maxOf { minutesOff(it) ?: 0 }
        val zero = hoursText(0)
        val rows =
            totals.map { total ->
                val minutes = minutesOff(total) ?: 0
                // A minute or two is written as zero hours, and a bar beside that would contradict it.
                row(total, if (hoursText(minutes) == zero) 0f else minutes / longest.toFloat())
            }
        val name = resources.getString(label)
        val spoken = rows.joinToString("; ") { "${it.label} — ${listOfNotNull(it.value, it.note).joinToString(" ")}" }
        return StatSection(name, rows, "$name: $spoken")
    }

    private fun row(
        day: DayTotal,
        share: Float,
        isToday: Boolean,
    ) = StatRow(
        label = if (isToday) resources.getString(R.string.history_today_row) else day.date.text("EEE, dd.MM"),
        value = day.minutesOff?.let(::hoursText),
        share = share,
        note =
            when {
                day.minutesOff != null -> null
                day.emergency -> resources.getString(R.string.history_emergency)
                else -> resources.getString(R.string.history_unread)
            },
        isToday = isToday,
    )

    private fun row(
        period: PeriodTotal,
        label: String,
        share: Float,
    ): StatRow {
        val counts = period.unknownDays()
        val note = if (period.minutesOff == null) counts.joinToString(", ") else plus(counts)
        return StatRow(label, period.minutesOff?.let(::hoursText), share, note)
    }

    /** How many of the period's days have no known hours, by the reason; the days under emergency come first. */
    private fun PeriodTotal.unknownDays(): List<String> =
        listOf(R.plurals.history_emergency_days to emergencyDays, R.plurals.history_unread_days to unreadDays)
            .filter { (_, count) -> count > 0 }
            .map { (words, count) -> resources.getQuantityString(words, count, count) }

    private fun plus(counts: List<String>): String? = if (counts.isEmpty()) null else "+ ${counts.joinToString(", ")}"

    private fun weekLabel(week: PeriodTotal): String {
        val end = week.end.text("d MMM")
        return when {
            week.start == week.end -> end
            week.start.month == week.end.month -> "${week.start.day}–$end"
            else -> "${week.start.text("d MMM")}–$end"
        }
    }

    private fun monthLabel(month: PeriodTotal): String {
        val name = month.start.text("LLLL")
        return when {
            month.start.day != 1 -> resources.getString(R.string.history_month_from, name, month.start.day)
            month.end.plus(1, DateTimeUnit.DAY).day != 1 -> resources.getString(R.string.history_month_to, name, month.end.day)
            else -> name
        }
    }

    private fun hoursText(minutes: Int): String = resources.getString(R.string.history_hours, hours.format(minutes / 60.0))

    private fun GroupUpdate.clock() = clockText(publishedAt.hour * 60 + publishedAt.minute)

    private fun LocalDate.text(pattern: String): String = DateTimeFormatter.ofPattern(pattern, locale).format(toJavaLocalDate())
}
