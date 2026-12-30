package party.orlyk.outages.core.source.mykolaiv

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.time.Instant

private const val SLOTS = 48
private const val MINUTES_PER_SLOT = 30
private const val MIDNIGHT = "00:00:00"

/** The start of each half-hour of a day, as the API writes it. */
private val STARTS =
    List(SLOTS) { "${(it / 2).toString().padStart(2, '0')}:${if (it % 2 == 0) "00" else "30"}:00" }

/** The longest run of [HalfHour.PROBABLY_OFF] that is an outage without any [HalfHour.OFF] next to it. */
private const val LONGEST_SWITCHING_ONLY = 2

/**
 * Strict parser for the answers of the schedule API of Миколаївобленерго.
 *
 * A day is a grid of half-hours by queue. It lists the cells that have a state, and the operator's site shows any other
 * cell as power on. The queues and the half-hours are ids, which two more answers explain.
 */
internal object MykolaivScheduleParser {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses the days in [active] into one version for each, in date order, with the queues named by [queues] and the
     * half-hours by [slots]. A version is published at the latest time of its cells.
     *
     * The hours are those that the operator lists when it announces a schedule: the outages with the half-hours of
     * switching around them. Hours in which an outage is only possible are apart, in [ScheduleVersion.possible].
     *
     * A day is a parse failure of its own, beside the versions of the others, if it does not begin at midnight in Kyiv,
     * has no cells, has a cell with an unknown queue, half-hour or state, or has an outage of the forecast without the
     * switching around it. Of a date that is listed twice the cells are joined, as on the operator's site.
     *
     * @throws ScheduleParseException if [queues] are not exactly the groups of [info] or [slots] are not the 48
     * half-hours of a day.
     */
    fun parse(
        info: SourceInfo,
        queues: JsonArray,
        slots: JsonArray,
        active: JsonArray,
    ): CurrentResult {
        val groupOf = groups(info, queues)
        val slotOf = slots(slots)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        val cellsOf = sortedMapOf<LocalDate, List<Cell>>()
        for (element in active) {
            try {
                val day = decode(Day.serializer(), element, "day")
                val date = midnight(day.from)
                cellsOf[date] = cellsOf[date].orEmpty() + day.series
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        for ((date, cells) in cellsOf) {
            try {
                versions += version(info, date, cells, groupOf, slotOf)
            } catch (e: ScheduleParseException) {
                failures += e
            }
        }
        return CurrentResult(versions, failures)
    }

    private fun groups(
        info: SourceInfo,
        answer: JsonArray,
    ): Map<Int, String> {
        val queues = decode(ListSerializer(Queue.serializer()), answer, "list of queues")
        val groupOf = queues.associate { it.id to it.name }
        if (queues.map { it.name }.sorted() != info.groups.sorted() || groupOf.size != queues.size) {
            throw ScheduleParseException("unexpected queues: ${queues.joinToString { "${it.id}=${it.name}" }}")
        }
        return groupOf
    }

    /** Returns the place in the day, from 0 to 47, of each half-hour's id. */
    private fun slots(answer: JsonArray): Map<Int, Int> {
        val slots = decode(ListSerializer(Slot.serializer()), answer, "list of half-hours").sortedBy { it.start }
        val slotOf = slots.withIndex().associate { (index, slot) -> slot.id to index }
        if (slots.map { it.start } != STARTS || slots.map { it.end } != STARTS.drop(1) + MIDNIGHT || slotOf.size != SLOTS) {
            throw ScheduleParseException("unexpected half-hours: ${slots.joinToString { "${it.id}=${it.start}-${it.end}" }}")
        }
        return slotOf
    }

    private fun version(
        info: SourceInfo,
        date: LocalDate,
        cells: List<Cell>,
        groupOf: Map<Int, String>,
        slotOf: Map<Int, Int>,
    ): ScheduleVersion {
        val rows = info.groups.associateWith { arrayOfNulls<HalfHour>(SLOTS) }
        for (cell in cells) {
            val group = groupOf[cell.queue] ?: throw ScheduleParseException("$date: unknown queue ${cell.queue}")
            val slot = slotOf[cell.slot] ?: throw ScheduleParseException("$date: unknown half-hour ${cell.slot}")
            val state =
                HalfHour.entries.find { it.name == cell.type } ?: throw ScheduleParseException("$date: unknown state \"${cell.type}\"")
            val row = rows.getValue(group)
            // A half-hour can have several cells. This is how the script of the operator's site chooses the one to show.
            if (row[slot] == null || (row[slot] != HalfHour.SURE_OFF && state != HalfHour.POSSIBLE_OUTAGE)) row[slot] = state
        }
        val publishedAt = cells.maxOfOrNull { kyivTime(it.updatedAt) } ?: throw ScheduleParseException("$date: no half-hours")
        val hours = rows.mapValues { (group, row) -> hours(row.asList(), "$date, group $group") }
        return ScheduleVersion(
            info.id,
            date,
            publishedAt,
            groups = hours.mapValues { it.value.outages },
            possible = hours.mapValues { it.value.possible },
        )
    }

    /**
     * Returns the outages and the possible outages in the 48 half-hours of [row]. [where] names the row in the exception's message.
     *
     * The operator puts a half-hour of switching on both sides of an outage and counts it as a part of the outage. So an
     * outage of an hour is two such half-hours alone, and one alone at midnight belongs to an outage of the day before or
     * after. The operator's announcements say that the same colour also marks hours in which the power can go off if the
     * limits are raised, so a longer run, or what is left of it next to an outage, is a possible outage. In the grids until
     * 17 December 2026 the hours of an outage that was called off have this colour too, and are possible ones for the same
     * reason; later grids mark them as [HalfHour.POSSIBLE_OUTAGE], but can leave a half-hour of the switching. So one
     * alone at any other time than midnight is a possible outage too.
     *
     * The operator saves a day cell by cell: first the outages of the forecast, then the switching around them, then the
     * added outages. A row in which an outage of the forecast ends without switching was read too early and would give
     * wrong hours. An added outage can end without it.
     */
    private fun hours(
        row: List<HalfHour?>,
        where: String,
    ): Hours {
        val off = row.map { it == HalfHour.OFF || it == HalfHour.SURE_OFF }
        val on = row.map { it == null || it == HalfHour.ENABLE }
        if (row.indices.any { row[it] == HalfHour.OFF && (on.getOrElse(it - 1) { false } || on.getOrElse(it + 1) { false }) }) {
            throw ScheduleParseException("$where: an outage without switching next to it")
        }
        val switching =
            runs(row.map { it == HalfHour.PROBABLY_OFF }).flatMap { run ->
                val nextToOutage =
                    listOfNotNull(
                        run.first.takeIf { off.getOrElse(it - 1) { false } },
                        run.last.takeIf { off.getOrElse(it + 1) { false } },
                    )
                val alone = run.count() == 1 && run.first in 1..<SLOTS - 1
                when {
                    nextToOutage.isNotEmpty() -> nextToOutage
                    run.count() > LONGEST_SWITCHING_ONLY || alone -> emptyList()
                    else -> run
                }
            }
        val outages = off.mapIndexed { slot, isOff -> isOff || slot in switching }
        val possible =
            row.mapIndexed { slot, state -> !outages[slot] && (state == HalfHour.POSSIBLE_OUTAGE || state == HalfHour.PROBABLY_OFF) }
        return Hours(ranges(outages), ranges(possible))
    }

    /** Returns the time ranges of the half-hours that are true in [flags]. */
    private fun ranges(flags: List<Boolean>): List<TimeRange> =
        runs(flags).map { TimeRange(it.first * MINUTES_PER_SLOT, (it.last + 1) * MINUTES_PER_SLOT) }

    /** Returns the ranges of indices at which [flags] is true without a gap. */
    private fun runs(flags: List<Boolean>): List<IntRange> {
        val starts = flags.indices.filter { flags[it] && !flags.getOrElse(it - 1) { false } }
        val ends = flags.indices.filter { flags[it] && !flags.getOrElse(it + 1) { false } }
        return starts.zip(ends) { start, end -> start..end }
    }

    private fun midnight(text: String): LocalDate {
        val local = kyivTime(text)
        if (local.time != LocalTime(0, 0)) throw ScheduleParseException("not midnight in Kyiv: \"$text\"")
        return local.date
    }

    private fun kyivTime(text: String): LocalDateTime =
        Instant.parseOrNull(text)?.toLocalDateTime(Kyiv.zone) ?: throw ScheduleParseException("not a time: \"$text\"")

    private fun <T> decode(
        type: DeserializationStrategy<T>,
        element: JsonElement,
        what: String,
    ): T =
        try {
            json.decodeFromJsonElement(type, element)
        } catch (e: SerializationException) {
            throw ScheduleParseException("unexpected $what: ${e.message}")
        }

    private class Hours(
        val outages: List<TimeRange>,
        val possible: List<TimeRange>,
    )

    @Serializable
    private class Queue(
        val id: Int,
        val name: String,
    )

    @Serializable
    private class Slot(
        val id: Int,
        val start: String,
        val end: String,
    )

    @Serializable
    private class Day(
        val from: String,
        val series: List<Cell>,
    )

    @Serializable
    private class Cell(
        @SerialName("outage_queue_id") val queue: Int,
        @SerialName("time_series_id") val slot: Int,
        @SerialName("updated_at") val updatedAt: String,
        val type: String,
    )
}

/** The state of a half-hour, named as in the API; the comments are the legend of the operator's site. */
private enum class HalfHour {
    /** «Є світло». */
    ENABLE,

    /** «Прогнозоване відключення». */
    OFF,

    /** «Додаткове відключення»: not in the forecast, added on a later order. */
    SURE_OFF,

    /** «Заживлення/знеструмлення»: the time to switch between queues. */
    PROBABLY_OFF,

    /** «Відключення можливе»: an outage only if the limits grow. */
    POSSIBLE_OUTAGE,
}
