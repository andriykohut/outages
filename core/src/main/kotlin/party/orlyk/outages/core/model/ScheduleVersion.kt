package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * One published schedule for one [date] from the source [sourceId].
 *
 * [groups] maps a group id such as "3.1" to its outage ranges in chronological order;
 * a group with no outages maps to an empty list. [publishedAt] is the publication time in
 * Europe/Kyiv wall-clock time that versions of a date are ordered by. It is the source's own, or the
 * time of the source's answer when the source names none. Where the current answer of a source without
 * an archive has no later time than the version it replaces, our server publishes a time slightly later
 * than that version's.
 *
 * [emergency] holds the groups for which the source says the day's schedule does not apply because
 * emergency shutdowns are in force. Their hours are unknown, so none of them is a key of [groups].
 *
 * [emergencyNoticeAt] is the Kyiv wall-clock time at which the source announced emergency shutdowns that its hours
 * leave out: [groups] is still the published schedule, but on [date] it may not hold. Null without such a notice.
 *
 * [possible] maps the groups of [groups] to the ranges, in chronological order and outside their outages, in which the source
 * says that an outage is only possible. It is null when the source does not mark such hours; a day without any has empty lists.
 *
 * A group of the source that is in neither [groups] nor [emergency] has no published schedule for the day. A version without
 * any group says so of the whole day.
 *
 * @throws IllegalArgumentException if a group is both in [emergency] and in [groups].
 */
@Serializable
data class ScheduleVersion(
    val sourceId: String,
    val date: LocalDate,
    val publishedAt: LocalDateTime,
    val groups: Map<String, List<TimeRange>>,
    val emergency: Set<String> = emptySet(),
    val emergencyNoticeAt: LocalDateTime? = null,
    val possible: Map<String, List<TimeRange>>? = null,
) {
    init {
        require(emergency.none { it in groups }) { "Groups with both hours and emergency: ${emergency.filter { it in groups }}" }
    }

    /**
     * Lowercase hex SHA-256 of the schedule's content: [sourceId], [date], the
     * ranges of each group and the groups under [emergency], each taken in group-id order, [emergencyNoticeAt],
     * and the [possible] ranges of each group in group-id order.
     * [publishedAt] and the iteration order of the map and the set do not affect it, so two
     * versions with equal content hash equally. Computed on access and not serialized.
     */
    val contentHash: String
        get() {
            val canonical =
                buildString {
                    append(sourceId).append('\n').append(date)
                    for ((group, ranges) in groups.entries.sortedBy { it.key }) {
                        append('\n').append(group).append(':')
                        ranges.joinTo(this, ",") { "${it.start}-${it.end}" }
                    }
                    // Appended only when present: stored hashes of days without emergency have no such line.
                    if (emergency.isNotEmpty()) {
                        append("\n!")
                        emergency.sorted().joinTo(this, ",")
                    }
                    // Appended only when present, for the same reason.
                    if (emergencyNoticeAt != null) append("\n?").append(emergencyNoticeAt)
                    for ((group, ranges) in possible.orEmpty().entries.sortedBy { it.key }) {
                        append("\n~").append(group).append(':')
                        ranges.joinTo(this, ",") { "${it.start}-${it.end}" }
                    }
                }
            return MessageDigest
                .getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .toHexString()
        }
}
