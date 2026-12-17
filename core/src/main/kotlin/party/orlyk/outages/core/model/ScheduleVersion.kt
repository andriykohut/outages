package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.Serializable
import java.security.MessageDigest

/**
 * One published schedule for one [date] from the source [sourceId].
 *
 * [groups] maps a group id such as "3.1" to its outage ranges in chronological order;
 * a group with no outages maps to an empty list. [publishedAt] is the source's own
 * publication time in Europe/Kyiv wall-clock time.
 */
@Serializable
data class ScheduleVersion(
    val sourceId: String,
    val date: LocalDate,
    val publishedAt: LocalDateTime,
    val groups: Map<String, List<TimeRange>>,
) {
    /**
     * Lowercase hex SHA-256 of the schedule's content: [sourceId], [date] and the
     * ranges of each group, taken in group-id order. [publishedAt] and the map's
     * iteration order do not affect it, so two versions with equal content hash equally.
     * Computed on access and not serialized.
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
                }
            return MessageDigest
                .getInstance("SHA-256")
                .digest(canonical.toByteArray(Charsets.UTF_8))
                .toHexString()
        }
}
