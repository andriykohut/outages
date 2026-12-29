package party.orlyk.outages.core.source.dtek

import kotlinx.datetime.DateTimeArithmeticException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.dottedDateTime
import party.orlyk.outages.core.source.halfHourRanges
import kotlin.time.Instant

private const val HOURS = 24
private const val GROUP_PREFIX = "GPV"

/**
 * What a file says: when the page was read ([readAt]), the day that the page calls today, the schedules in date order, and
 * whether the page tells of emergency shutdowns that may upset today's hours ([notice]).
 */
internal class DtekFile(
    val readAt: Instant,
    val today: LocalDate,
    val versions: List<ScheduleVersion>,
    val notice: Boolean,
)

/**
 * Strict parser for the files with what a shutdowns page of ДТЕК says.
 *
 * A file is an object with these keys; others are ignored:
 *
 * - `readAt`: the time at which the page was read, such as `2026-12-26T08:00:10Z`.
 * - `fact`: the object `DisconSchedule.fact` of the page. Its `today` and the keys of its `data` are days, as the Unix time
 *   of their midnight in Kyiv, and `update` is when ДТЕК last changed the hours, in Kyiv's time. A day has an entry for
 *   each group, such as `GPV1.1`, with the hours `1` to `24`. Without any published day `data` is an empty list. It is null
 *   for a page without a schedule, as ДТЕК can show it during emergency shutdowns in the whole network.
 * - `attention`: an object with the `text` of the page's banner, or null for none.
 *
 * Any other form rejects the whole file.
 */
internal object DtekFileParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val dayType = MapSerializer(String.serializer(), MapSerializer(String.serializer(), String.serializer()))

    /** The first and the second half of an hour for each value that it can have in the page. */
    private val halves =
        mapOf(
            "yes" to listOf(Power.ON, Power.ON),
            "no" to listOf(Power.OFF, Power.OFF),
            "first" to listOf(Power.OFF, Power.ON),
            "second" to listOf(Power.ON, Power.OFF),
            "maybe" to listOf(Power.MAYBE_OFF, Power.MAYBE_OFF),
            "mfirst" to listOf(Power.MAYBE_OFF, Power.ON),
            "msecond" to listOf(Power.ON, Power.MAYBE_OFF),
        )

    private val blanks = Regex("[\\s\u00a0]+")
    private val sentenceEnd = Regex("[.!?](?=[\\s\u00a0]|$)|\n")
    private val emergency = Regex("""(?:екстрен|аварійн)\p{L}{0,4} відключен""", RegexOption.IGNORE_CASE)

    /**
     * Says that emergency shutdowns are over. Nothing may stand between the words: "will be called off", or schedules that
     * are called off because of the shutdowns, are not the end of these.
     */
    val over =
        Regex(
            """(?:екстрен|аварійн)\p{L}{0,4} відключення(?: електроенергії)? (?:скасован|припинен|завершен)\p{L}{0,2}|""" +
                """(?:скасован|припинен|завершен)\p{L}{0,2} (?:екстрен|аварійн)\p{L}{0,4} відключення""",
            RegexOption.IGNORE_CASE,
        )

    /**
     * The sentence for shutdowns in the whole network, as ДТЕК wrote it for Kyiv and for Dnipro on 23 December 2026. Every
     * other sentence about emergency shutdowns is only a notice, so that an unusual name of a place cannot hide the hours
     * of a whole region.
     */
    private const val EVERYWHERE = "За наказом НЕК Укренерго введені екстрені відключення електроенергії"

    /**
     * Parses [document] into the schedules of [info]'s groups: a version for each published day, and one without any group
     * for today or tomorrow if it is not published. During emergency shutdowns in the whole network today and the published
     * days have every group under emergency. If the page has no schedule, there is only the version for today.
     *
     * @throws ScheduleParseException if the file deviates from the format, a day's groups are not exactly those of [info], or
     * the page has no schedule while its banner does not tell of emergency shutdowns in the whole network.
     */
    fun parse(
        info: SourceInfo,
        document: JsonObject,
    ): DtekFile {
        val file =
            try {
                json.decodeFromJsonElement(File.serializer(), document)
            } catch (e: SerializationException) {
                fail("unexpected file: ${e.message}")
            }
        val readAt = Instant.parseOrNull(file.readAt) ?: fail("readAt is not a time: \"${file.readAt}\"")
        val banner = file.attention.text.orEmpty()
        val everywhere = banner.split(sentenceEnd).any { oneLine(it).equals(EVERYWHERE, ignoreCase = true) }
        if (file.fact == null) {
            if (!everywhere) fail("no schedule, and the banner is \"${oneLine(banner).take(100)}\"")
            val at = readAt.toLocalDateTime(Kyiv.zone)
            val version = ScheduleVersion(info.id, at.date, at, emptyMap(), emergency = info.groups.toSet())
            return DtekFile(readAt, at.date, listOf(version), notice = false)
        }
        val today = midnight(file.fact.today.toString())
        val publishedAt = dottedDateTime(file.fact.update)
        val days = days(file.fact.data).mapValues { (date, day) -> rows(info, date, day) }
        val notice = !everywhere && emergency.containsMatchIn(over.replace(oneLine(banner), ""))
        val versions =
            (days.keys + today + today.plus(1, DateTimeUnit.DAY)).sorted().map { date ->
                val rows = days[date]
                when {
                    everywhere && (rows != null || date == today) -> {
                        ScheduleVersion(info.id, date, publishedAt, emptyMap(), emergency = info.groups.toSet())
                    }

                    rows != null -> {
                        ScheduleVersion(
                            info.id,
                            date,
                            publishedAt,
                            groups = rows.mapValues { ranges(it.value, Power.OFF) },
                            possible = rows.mapValues { ranges(it.value, Power.MAYBE_OFF) },
                        )
                    }

                    else -> {
                        ScheduleVersion(info.id, date, publishedAt, emptyMap())
                    }
                }
            }
        return DtekFile(readAt, today, versions, notice)
    }

    private fun oneLine(text: String): String = blanks.replace(text, " ").trim()

    private fun days(data: JsonElement): Map<LocalDate, JsonElement> =
        when {
            data is JsonObject -> data.entries.associate { midnight(it.key) to it.value }
            data is JsonArray && data.isEmpty() -> emptyMap()
            else -> fail("data is neither an object nor an empty list")
        }

    /** Returns the 48 half-hours of each group of [info] on [date]. */
    private fun rows(
        info: SourceInfo,
        date: LocalDate,
        day: JsonElement,
    ): Map<String, List<Power>> {
        val groups =
            try {
                json.decodeFromJsonElement(dayType, day)
            } catch (e: SerializationException) {
                fail("$date: ${e.message}")
            }
        val expected = info.groups.mapTo(mutableSetOf()) { GROUP_PREFIX + it }
        if (groups.keys != expected) fail("$date: unexpected groups: ${groups.keys.joinToString()}")
        return info.groups.associateWith { group ->
            val hours = groups.getValue(GROUP_PREFIX + group)
            if (hours.size != HOURS) fail("$date, group $group: ${hours.size} hours")
            (1..HOURS).flatMap { hour ->
                val value = hours[hour.toString()] ?: fail("$date, group $group: no hour $hour")
                halves[value] ?: fail("$date, group $group, hour $hour: unknown value \"$value\"")
            }
        }
    }

    private fun ranges(
        row: List<Power>,
        power: Power,
    ): List<TimeRange> = halfHourRanges(row.indices.filter { row[it] == power })

    private fun midnight(seconds: String): LocalDate {
        val local =
            try {
                seconds.toLongOrNull()?.let { Instant.fromEpochSeconds(it).toLocalDateTime(Kyiv.zone) }
            } catch (_: DateTimeArithmeticException) {
                null
            }
        if (local?.time != LocalTime(0, 0)) fail("not midnight in Kyiv: \"$seconds\"")
        return local.date
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)

    private enum class Power { ON, OFF, MAYBE_OFF }

    @Serializable
    private class File(
        val readAt: String,
        val fact: Fact?,
        val attention: Attention,
    )

    @Serializable
    private class Fact(
        val update: String,
        val today: Long,
        val data: JsonElement,
    )

    @Serializable
    private class Attention(
        val text: String?,
    )
}
