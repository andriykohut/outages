package party.orlyk.outages.core.source.yasno

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.merged
import kotlin.time.Instant

/**
 * Strict parser for YASNO's planned-outages document of one distribution operator.
 *
 * The document is an object with one entry per group of the operator, each holding `today`,
 * `tomorrow` and `updatedOn`. A day has a `date` (midnight in Kyiv), a `status` and `slots` of
 * minutes of that day. All groups name the same two dates, tomorrow being the day after today.
 * The status says what a day means for a group:
 *
 * - `ScheduleApplies`: the slots, each `Definite` (an outage) or `NotPlanned`, cover 0 to 1440
 *   without gaps, in any order. Where they overlap, a `Definite` one holds.
 * - `NoOutages`: no outages; every slot is `NotPlanned`.
 * - `WaitingForSchedule`: not published yet; the slots are ignored.
 * - `EmergencyShutdowns`: emergency shutdowns replace the schedule; the slots are ignored.
 *
 * Keys beyond these are ignored. Any other deviation rejects the whole document.
 */
object YasnoScheduleParser {
    private const val MINUTES_PER_DAY = 1440
    private const val OUTAGE = "Definite"
    private const val NO_OUTAGE = "NotPlanned"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Parses [document] into the schedules of [info]'s groups: always two versions, today's and
     * tomorrow's.
     *
     * A group without outages maps to an empty list, a group under emergency shutdowns is in
     * [ScheduleVersion.emergency], and a group that waits for a schedule is in neither, so a day
     * that no group has a schedule for yet is a version without any group. Outage slots that
     * overlap or touch become one range. [ScheduleVersion.publishedAt] is the latest `updatedOn`
     * of any group, the same for both days; it can be older than the day it schedules.
     *
     * @throws ScheduleParseException if the document deviates from the format or its groups are
     * not exactly those of [info].
     */
    fun parse(
        info: SourceInfo,
        document: JsonObject,
    ): List<ScheduleVersion> {
        val groups = decode(info, document)
        val publishedAt = groups.values.maxOf { instant(it.updatedOn) }.toLocalDateTime(Kyiv.zone)
        val today = commonDate(groups.values.map { it.today })
        val tomorrow = commonDate(groups.values.map { it.tomorrow })
        if (tomorrow != today.plus(1, DateTimeUnit.DAY)) fail("tomorrow $tomorrow is not the day after today $today")
        return listOf(
            version(info, today, publishedAt, groups.mapValues { it.value.today }),
            version(info, tomorrow, publishedAt, groups.mapValues { it.value.tomorrow }),
        )
    }

    private fun decode(
        info: SourceInfo,
        document: JsonObject,
    ): Map<String, Group> {
        val unknown = document.keys - info.groups.toSet()
        if (unknown.isNotEmpty()) fail("unknown groups: ${unknown.joinToString()}")
        val missing = info.groups - document.keys
        if (missing.isNotEmpty()) fail("missing groups: ${missing.joinToString()}")
        return info.groups.associateWith { id ->
            try {
                json.decodeFromJsonElement(Group.serializer(), document.getValue(id))
            } catch (e: SerializationException) {
                fail("group $id: ${e.message}")
            }
        }
    }

    private fun instant(text: String): Instant = Instant.parseOrNull(text) ?: fail("not a time: \"$text\"")

    private fun commonDate(days: List<Day>): LocalDate {
        val dates = days.map { it.date }.distinct()
        val text = dates.singleOrNull() ?: fail("the dates of the groups differ: ${dates.joinToString()}")
        val local = instant(text).toLocalDateTime(Kyiv.zone)
        if (local.time != LocalTime(0, 0)) fail("date is not midnight in Kyiv: \"$text\"")
        return local.date
    }

    private fun version(
        info: SourceInfo,
        date: LocalDate,
        publishedAt: LocalDateTime,
        days: Map<String, Day>,
    ): ScheduleVersion {
        val hours = LinkedHashMap<String, List<TimeRange>>()
        val emergency = LinkedHashSet<String>()
        for ((group, day) in days) {
            when (day.status) {
                "ScheduleApplies" -> {
                    hours[group] = outages(group, day.slots)
                }

                "NoOutages" -> {
                    day.slots.firstOrNull { it.type != NO_OUTAGE }?.let { fail("group $group: ${it.type} slot on a day without outages") }
                    hours[group] = emptyList()
                }

                "WaitingForSchedule" -> {}

                "EmergencyShutdowns" -> {
                    emergency += group
                }

                else -> {
                    fail("group $group: unknown status \"${day.status}\"")
                }
            }
        }
        return ScheduleVersion(info.id, date, publishedAt, hours, emergency)
    }

    private fun outages(
        group: String,
        slots: List<Slot>,
    ): List<TimeRange> {
        fun failCoverage(): Nothing =
            fail("group $group: slots do not cover 0 to $MINUTES_PER_DAY: ${slots.joinToString { "${it.start}-${it.end}" }}")

        fun ranges(slots: List<Slot>) = slots.map { TimeRange(it.start, it.end) }.merged()

        for (slot in slots) {
            if (slot.type != OUTAGE && slot.type != NO_OUTAGE) fail("group $group: unknown slot type \"${slot.type}\"")
            if (slot.start !in 0..<slot.end || slot.end > MINUTES_PER_DAY) failCoverage()
        }
        if (ranges(slots) != listOf(TimeRange(0, MINUTES_PER_DAY))) failCoverage()
        return ranges(slots.filter { it.type == OUTAGE })
    }

    private fun fail(reason: String): Nothing = throw ScheduleParseException(reason)

    @Serializable
    private class Group(
        val today: Day,
        val tomorrow: Day,
        val updatedOn: String,
    )

    @Serializable
    private class Day(
        val date: String,
        val status: String,
        val slots: List<Slot>,
    )

    @Serializable
    private class Slot(
        val start: Int,
        val end: Int,
        val type: String,
    )
}
