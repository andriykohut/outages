package party.orlyk.outages.core.source.ternopil

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.HALF_HOUR
import party.orlyk.outages.core.source.HALF_HOURS
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.halfHourRanges

private const val POWER = "0"
private const val OUTAGE = "1"

/**
 * «Час на перемикання (можлива відсутність електроенергії)»: the half-hour on each side of an outage. It counts as a part
 * of the outage, because the operator does not promise power in it.
 */
private const val SWITCHING = "10"

/** The start of each half-hour of a day, as the API writes it. */
private val STARTS = List(HALF_HOURS) { LocalTime.fromSecondOfDay(it * HALF_HOUR * 60).toString() }

/**
 * Strict parser for the answers of the schedule API of Тернопільобленерго.
 *
 * The API has one record for each day, and answers for an address with the tables that the records have for the groups of
 * that address.
 */
internal object TernopilScheduleParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Returns the days in [answer], none if the API does not know the address, or null if the address is known and no day
     * is published.
     *
     * @throws ScheduleParseException if [answer] is not in the known format.
     */
    fun days(answer: JsonObject): List<TernopilDay>? =
        try {
            json.decodeFromJsonElement(Answer.serializer(), answer).days
        } catch (e: SerializationException) {
            throw ScheduleParseException("unexpected answer: ${e.message?.take(MAX_QUOTE)}")
        }

    /**
     * Parses [answers], the days read for each group of [info], into one version for each date, in date order. The operator
     * names a group by its id and [suffix].
     *
     * A version is published at the latest time of its day in the answers: the operator can change the day while the
     * groups are read, one after another.
     *
     * A date is a parse failure of its own, beside the versions of the others, if it does not have exactly one table for
     * each group, a table is not of 48 half-hours in one of the three known states, or a time is not in the known format.
     */
    fun parse(
        info: SourceInfo,
        suffix: String,
        answers: Map<String, List<TernopilDay>>,
    ): CurrentResult {
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        for (day in answers.values
            .flatten()
            .map { it.dateGraph }
            .distinct()
            .sorted()) {
            try {
                versions += version(info, suffix, day, answers.mapValues { (_, days) -> days.filter { it.dateGraph == day } })
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun version(
        info: SourceInfo,
        suffix: String,
        day: String,
        records: Map<String, List<TernopilDay>>,
    ): ScheduleVersion {
        val midnight = wallClock(day)
        if (midnight != midnight.date.atTime(0, 0)) throw ScheduleParseException("not a day: \"$day\"")
        return ScheduleVersion(
            sourceId = info.id,
            date = midnight.date,
            publishedAt = records.values.flatten().maxOf { wallClock(it.dateCreate) },
            groups =
                records.mapValues { (group, sameDay) ->
                    val where = "${midnight.date}, group $group$suffix"
                    val table =
                        sameDay.mapNotNull { it.dataJson[group + suffix] }.singleOrNull()
                            ?: throw ScheduleParseException("$where: not exactly one table")
                    hours(table.times, where)
                },
        )
    }

    private fun hours(
        times: Map<String, String>,
        where: String,
    ): List<TimeRange> {
        if (times.keys != STARTS.toSet()) throw ScheduleParseException("$where: unexpected half-hours")
        times.entries.firstOrNull { it.value !in setOf(POWER, OUTAGE, SWITCHING) }?.let {
            throw ScheduleParseException("$where: unknown state \"${it.value.take(MAX_QUOTE)}\" at ${it.key}")
        }
        return halfHourRanges(STARTS.indices.filter { times[STARTS[it]] != POWER })
    }

    /** Returns the Kyiv wall-clock time [text]. The API marks its times as UTC, but writes the time of Kyiv. */
    private fun wallClock(text: String): LocalDateTime =
        try {
            LocalDateTime.parse(text.removeSuffix("Z"))
        } catch (_: IllegalArgumentException) {
            throw ScheduleParseException("not a time: \"${text.take(MAX_QUOTE)}\"")
        }

    private const val MAX_QUOTE = 200

    @Serializable
    private class Answer(
        @SerialName("hydra:member") val days: List<TernopilDay>?,
    )
}

/** One day of an answer: the tables by the operator's names of the groups. */
@Serializable
internal class TernopilDay(
    val dateGraph: String,
    val dateCreate: String,
    val dataJson: Map<String, TernopilTable>,
)

/** The state of each half-hour by its start, such as "08:30". */
@Serializable
internal class TernopilTable(
    val times: Map<String, String>,
)
