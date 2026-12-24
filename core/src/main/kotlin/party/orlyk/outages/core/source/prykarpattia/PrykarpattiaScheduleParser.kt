package party.orlyk.outages.core.source.prykarpattia

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.dottedDate
import party.orlyk.outages.core.source.dottedDateTime
import party.orlyk.outages.core.source.outageHours

/**
 * Strict parser for the answers of the schedule API of Прикарпаттяобленерго.
 *
 * The API answers for one group at a time, with a list of the days that have a schedule. A listed day without hours is
 * a day without outages for the group.
 */
internal object PrykarpattiaScheduleParser {
    /** The only status seen on a range of hours. Another one could mean that the hours are not certain. */
    private const val OUTAGE = 1

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses [answers], by the group each was asked for, into one version for each date, in date order. A group whose
     * answer lacks a date that others have is left out of that date's version.
     *
     * The API gives each group's day its own times, so a version is published at the latest of them.
     *
     * A date is a parse failure of its own, beside the versions of the others, if it or its times are not in the known
     * format, or an answer has it for other groups than the one asked for, with an unknown status or with hours that
     * make no sense.
     *
     * @throws ScheduleParseException if an answer is not a list of days or lists a date twice.
     */
    fun parse(
        info: SourceInfo,
        answers: Map<String, JsonArray>,
    ): CurrentResult {
        val byDate =
            answers
                .flatMap { (group, answer) -> days(group, answer).map { group to it } }
                .groupBy { (_, day) -> day.eventDate }
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        for ((date, days) in byDate) {
            try {
                versions += version(info, date, days)
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions.sortedBy { it.date }, failures)
    }

    private fun days(
        group: String,
        answer: JsonArray,
    ): List<Day> {
        val days =
            try {
                json.decodeFromJsonElement(ListSerializer(Day.serializer()), answer)
            } catch (e: SerializationException) {
                throw ScheduleParseException("group $group: unexpected answer: ${e.message}")
            }
        val dates = days.map { it.eventDate }
        if (dates.distinct() != dates) throw ScheduleParseException("group $group: a date is listed twice: ${dates.joinToString()}")
        return days
    }

    private fun version(
        info: SourceInfo,
        date: String,
        days: List<Pair<String, Day>>,
    ): ScheduleVersion =
        ScheduleVersion(
            sourceId = info.id,
            date = dottedDate(date),
            publishedAt = days.flatMap { (_, day) -> listOfNotNull(day.createdAt, day.scheduleApprovedSince) }.maxOf { dottedDateTime(it) },
            groups = days.associate { (group, day) -> group to hours(group, day) },
        )

    private fun hours(
        group: String,
        day: Day,
    ): List<TimeRange> {
        val where = "${day.eventDate}, group $group"
        if (day.queues.keys != setOf(group)) throw ScheduleParseException("$where: the answer is for ${day.queues.keys}")
        val ranges = day.queues.getValue(group)
        ranges.firstOrNull { it.status != OUTAGE }?.let { throw ScheduleParseException("$where: unknown status ${it.status}") }
        return outageHours(ranges.map { it.from to it.to }, where)
    }

    @Serializable
    private class Day(
        val eventDate: String,
        val queues: Map<String, List<Range>>,
        val createdAt: String,
        val scheduleApprovedSince: String?,
    )

    @Serializable
    private class Range(
        val from: String,
        val to: String,
        val status: Int,
    )
}
