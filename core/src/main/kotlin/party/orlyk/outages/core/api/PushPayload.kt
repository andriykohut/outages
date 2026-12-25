package party.orlyk.outages.core.api

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import party.orlyk.outages.core.model.TimeRange

/**
 * Why a push was sent: [SCHEDULE_CHANGED] when the ranges of a date, or its notice of emergency
 * shutdowns, changed after an earlier publication, [PUBLISHED] when the schedule of a date, today or later, was seen for the first time.
 * The app words a [PUBLISHED] push from [PushPayload.date], as today's or as tomorrow's schedule.
 */
enum class PushType { SCHEDULE_CHANGED, PUBLISHED }

/**
 * The content of one push notification for [group] of [sourceId] on [date]: its new [ranges] and,
 * when the group had an earlier schedule for [date], the [previous] ones. [publishedAt] is the
 * publication time of the [party.orlyk.outages.core.model.ScheduleVersion] that the push comes from, which
 * can be later than the source's own. With [emergency] the source says emergency shutdowns replace
 * the schedule of [date]; [ranges] is then empty and says nothing about outages. [emergencyNoticeAt] is
 * the version's own: with it, [ranges] may not hold on [date]. [possible] are the group's ranges in the version's
 * [possible][party.orlyk.outages.core.model.ScheduleVersion.possible], null when the source does not mark them.
 *
 * It travels as an FCM data message to a topic, where FCM caps the data (keys and values, in UTF-8)
 * at 2048 bytes; [toData] puts the whole object into a single "payload" entry.
 *
 * @throws IllegalArgumentException if [emergency] is true and [ranges] is not empty.
 */
@Serializable
data class PushPayload(
    val type: PushType,
    val sourceId: String,
    val group: String,
    val date: LocalDate,
    val publishedAt: LocalDateTime,
    val ranges: List<TimeRange>,
    val previous: List<TimeRange>?,
    val emergency: Boolean = false,
    val emergencyNoticeAt: LocalDateTime? = null,
    val possible: List<TimeRange>? = null,
) {
    init {
        require(!emergency || ranges.isEmpty()) { "An emergency push cannot carry ranges: $ranges" }
    }

    /** The FCM data map for this payload: the single key "payload" holding its JSON ([ApiJson]). */
    fun toData(): Map<String, String> = mapOf(DATA_KEY to ApiJson.json.encodeToString(serializer(), this))

    companion object {
        private const val DATA_KEY = "payload"

        /**
         * Decodes the payload that [toData] produced.
         *
         * @throws IllegalArgumentException if [data] has no "payload" entry or its value is not a valid
         * payload JSON (a `SerializationException`, which is an `IllegalArgumentException`).
         */
        fun fromData(data: Map<String, String>): PushPayload {
            val json = requireNotNull(data[DATA_KEY]) { "Push data has no \"$DATA_KEY\" entry" }
            return ApiJson.json.decodeFromString(serializer(), json)
        }
    }
}

/** The FCM topic that devices subscribe to for [group] of the source [sourceId], such as "loe-3.1". */
fun topicFor(
    sourceId: String,
    group: String,
): String = "$sourceId-$group"
