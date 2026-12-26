package party.orlyk.outages.core.source.vinnytsia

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
import party.orlyk.outages.core.source.ranges
import java.util.BitSet
import kotlin.time.Instant

/** What a file says: when the pages were read ([readAt]) and the schedule of each published day in date order. */
internal class VinnytsiaFile(
    val readAt: Instant,
    val versions: List<ScheduleVersion>,
)

/**
 * Strict parser for the files with the hours that Вінницяобленерго's site shows for one address of each group.
 *
 * A file is an object with these keys; others are ignored:
 *
 * - `readAt`: the time at which the first of the addresses was read, such as `2026-12-26T13:45:11Z`.
 * - `days`: an object with an entry for each day that the site shows, such as `2026-12-26`. A day has an entry for each
 *   group, by the name that the site gives with the hours, not by the group that the address is expected to have. It is the
 *   list of the group's outages in order, such as `["18:00-20:00", "22:00-24:00"]`, which is empty for a group without any.
 *   A day that the site does not show is left out, because an empty one would say that nobody has an outage.
 *
 * Any other form rejects the whole file.
 */
internal object VinnytsiaFileParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses [text] into a version for each day in it, published at `readAt`, because the site does not say when it changed
     * the hours. Outages that touch are one.
     *
     * @throws ScheduleParseException if the file deviates from the format, a day's groups are not exactly those of [info], or
     * a day is before the one of `readAt` in Kyiv or more than [MAX_DAYS_AHEAD] days after it.
     */
    fun parse(
        info: SourceInfo,
        text: String,
    ): VinnytsiaFile {
        val file =
            try {
                json.decodeFromString(File.serializer(), text)
            } catch (e: IllegalArgumentException) {
                fail("unexpected file: ${e.message}")
            }
        val publishedAt = file.readAt.toLocalDateTime(Kyiv.zone)
        val expected = publishedAt.date..publishedAt.date.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY)
        val versions =
            file.days.entries.sortedBy { it.key }.map { (date, day) ->
                if (date !in expected) fail("$date: not a day that a page of ${publishedAt.date} can show")
                if (day.keys != info.groups.toSet()) fail("$date: unexpected groups: ${day.keys.joinToString()}")
                ScheduleVersion(
                    info.id,
                    date,
                    publishedAt,
                    info.groups.associateWith { hours(day.getValue(it), "$date, group $it") },
                )
            }
        return VinnytsiaFile(file.readAt, versions)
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
        val minutes = BitSet()
        outageHours(spans, where).forEach { minutes.set(it.start, it.end) }
        return ranges(minutes)
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)

    @Serializable
    private class File(
        val readAt: Instant,
        val days: Map<LocalDate, Map<String, List<String>>>,
    )
}
