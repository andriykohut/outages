package party.orlyk.outages.text

import android.content.res.Resources
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.format
import party.orlyk.outages.core.source.SourceInfo
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Which day a schedule belongs to, relative to the Kyiv date at the time it is shown. */
enum class DayLabel { TODAY, TOMORROW }

/** The wall-clock "HH:mm" for [minutes] after midnight; 1440 reads "24:00". */
internal fun clockText(minutes: Int): String = "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

/** The ranges as "06:00–09:30, 16:30–20:00", or the words for "no outages" when there are none. */
fun Resources.rangesText(ranges: List<TimeRange>): String =
    if (ranges.isEmpty()) getString(R.string.no_outages) else ranges.joinToString(", ") { it.format() }

/** The ranges as "02:00–06:00, 08:00–12:00", with a word joiner after each dash that keeps a range on one line. */
fun possibleText(ranges: List<TimeRange>): String = ranges.joinToString(", ") { it.format().replace("–", "–\u2060") }

/**
 * What moved between [old] and [new], leaving out the ranges both lists share.
 *
 * Ranges that were only added read "додано 21:00–23:00" and ranges that were only cancelled read "скасовано 16:30–20:00",
 * so long as the other list still has ranges. Otherwise both sides are shown as "old ranges → new ranges", and a side with
 * no ranges reads as "no outages": "без відключень → 21:00–23:00" for the first outage of a day, and
 * "16:30–20:00 → без відключень" for the last one cancelled. With [announcesLate], as in [SourceInfo.announcesLate], these two
 * read as added and cancelled too, because a day without ranges is then not known to have no outages.
 */
fun Resources.changeText(
    old: List<TimeRange>,
    new: List<TimeRange>,
    announcesLate: Boolean = false,
): String {
    val removed = old.filter { it !in new }
    val added = new.filter { it !in old }
    return when {
        removed.isEmpty() && (old.isNotEmpty() || announcesLate) -> getString(R.string.change_added, rangesText(added))
        added.isEmpty() && (new.isNotEmpty() || announcesLate) -> getString(R.string.change_cancelled, rangesText(removed))
        else -> "${rangesText(removed)} → ${rangesText(added)}"
    }
}

/**
 * The spoken description of a day bar, such as "Сьогодні без світла з 06:00 до 09:30 і з 16:30 до 20:00".
 * The spans are joined with ", ", and the last one with the word for "and". The hours of [possible], if there are any,
 * follow as "Можливі відключення з 02:00 до 06:00". With [announcesLate], as in [SourceInfo.announcesLate], a day without
 * ranges reads as one with no outage announced.
 */
fun Resources.dayBarDescription(
    day: DayLabel,
    ranges: List<TimeRange>,
    possible: List<TimeRange> = emptyList(),
    announcesLate: Boolean = false,
): String {
    val label = getString(if (day == DayLabel.TODAY) R.string.day_today else R.string.day_tomorrow)
    val outages =
        when {
            ranges.isNotEmpty() -> getString(R.string.bar_off, label, spokenSpans(ranges))
            announcesLate -> getString(R.string.bar_none_announced, label)
            else -> getString(R.string.bar_none, label)
        }
    return if (possible.isEmpty()) outages else getString(R.string.bar_possible, outages, spokenSpans(possible))
}

private fun Resources.spokenSpans(ranges: List<TimeRange>): String {
    val spans = ranges.map { getString(R.string.bar_span, clockText(it.start), clockText(it.end)) }
    if (spans.size == 1) return spans.single()
    return "${spans.dropLast(1).joinToString(", ")} ${getString(R.string.bar_and)} ${spans.last()}"
}

/**
 * The date as "Середа, 16 грудня", with the first letter upper-cased.
 * The language is the one the app's strings resolve to ([R.string.date_locale]), not the device's, so the header
 * never reads in a language the rest of the screen does not.
 */
fun Resources.dateHeader(date: LocalDate): String {
    val locale = Locale.forLanguageTag(getString(R.string.date_locale))
    return DateTimeFormatter
        .ofPattern("EEEE, d MMMM", locale)
        .format(date.toJavaLocalDate())
        .replaceFirstChar { it.titlecase(locale) }
}

/**
 * The name of the data source and when it was last checked, such as "Львівобленерго · оновлено 3 хв тому".
 * A null [checkedAt] means never; an age under a minute, including a negative one from clock skew, reads "just now";
 * an age of 24 hours or more is the Kyiv date and time.
 */
fun Resources.sourceLine(
    sourceName: String,
    checkedAt: Instant?,
    now: Instant,
): String = getString(R.string.source_line, sourceName, freshness(checkedAt, now))

/** The place's name and group on one line, such as "Дім · 3.1". */
fun Resources.placeLabel(
    name: String,
    group: String,
): String = getString(R.string.place_label, name, group)

private fun Resources.freshness(
    checkedAt: Instant?,
    now: Instant,
): String {
    if (checkedAt == null) return getString(R.string.fresh_never)
    val age = now - checkedAt
    if (age < 1.minutes) return getString(R.string.fresh_now)
    if (age < 1.hours) return getString(R.string.fresh_min, age.inWholeMinutes.toInt())
    if (age < 1.days) return getString(R.string.fresh_h, age.inWholeHours.toInt())
    val kyiv = checkedAt.toLocalDateTime(Kyiv.zone)
    val date = "${kyiv.day.toString().padStart(2, '0')}.${kyiv.month.number.toString().padStart(2, '0')}"
    return getString(R.string.fresh_date, date, clockText(kyiv.hour * 60 + kyiv.minute))
}
