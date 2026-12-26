package party.orlyk.outages.core.source.zhytomyr

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.SPAN
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.outageHours
import kotlin.time.Instant

/** What a file says: when the page was read ([readAt]) and the schedules in date order. */
internal class ZhytomyrFile(
    val readAt: Instant,
    val versions: List<ScheduleVersion>,
)

/**
 * Strict parser for the files with what the schedules page of Житомиробленерго says.
 *
 * A file is an object with these keys; others are ignored:
 *
 * - `readAt`: the time at which the page was read, such as `2026-12-26T13:45:11Z`.
 * - `days`: an object with an entry for today and for each later day on the page, such as `2026-12-26`. A day has an entry
 *   for each group: the list of its outages in order, such as `["18:00-20:00", "22:00-24:00"]`, which is empty for a group
 *   without any. While the page says that the schedules are not in force, there are no days.
 * - `emergency`: whether emergency shutdowns are the reason why the schedules are not in force.
 *
 * Any other form rejects the whole file.
 */
internal object ZhytomyrFileParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses [text] into a version for each day in it, published at `readAt`, because the page does not say when the hours
     * changed. A file without today gives a version without hours for it, with every group under emergency if the file says
     * so.
     *
     * @throws ScheduleParseException if the file deviates from the format, a day's groups are not exactly those of [info], or
     * a day is before the one of `readAt` in Kyiv or more than [MAX_DAYS_AHEAD] days after it.
     */
    fun parse(
        info: SourceInfo,
        text: String,
    ): ZhytomyrFile {
        val file =
            try {
                json.decodeFromString(File.serializer(), text)
            } catch (e: IllegalArgumentException) {
                fail("unexpected file: ${e.message}")
            }
        if (file.emergency && file.days.isNotEmpty()) fail("hours during emergency shutdowns")
        val publishedAt = file.readAt.toLocalDateTime(Kyiv.zone)
        val today = publishedAt.date
        val expected = today..today.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY)
        val versions =
            (file.days.keys + today).sorted().map { date ->
                if (date !in expected) fail("$date: not a day that a page of $today can show")
                val day = file.days[date]
                if (day != null && day.keys != info.groups.toSet()) {
                    fail("$date: unexpected groups: ${day.keys.joinToString()}")
                }
                ScheduleVersion(
                    info.id,
                    date,
                    publishedAt,
                    groups = day.orEmpty().mapValues { (group, written) -> hours(written, "$date, group $group") },
                    emergency = if (file.emergency) info.groups.toSet() else emptySet(),
                )
            }
        return ZhytomyrFile(file.readAt, versions)
    }

    private fun hours(
        written: List<String>,
        where: String,
    ): List<TimeRange> {
        val spans =
            written.map { range ->
                val (from, to) = SPAN.matchEntire(range)?.destructured ?: fail("$where: not a range: \"$range\"")
                from to to
            }
        return outageHours(spans, where)
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)

    @Serializable
    private class File(
        val readAt: Instant,
        val days: Map<LocalDate, Map<String, List<String>>>,
        val emergency: Boolean,
    )
}
