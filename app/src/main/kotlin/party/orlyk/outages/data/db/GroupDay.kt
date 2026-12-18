package party.orlyk.outages.data.db

import androidx.room3.Entity
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import kotlin.time.Instant

/**
 * The outage [ranges] of group [groupId] of [sourceId] on [date], as the source published them at [publishedAt]
 * (Europe/Kyiv wall clock) and as the device last stored them at [receivedAt]. An empty list is a published day
 * without outages.
 */
@Entity(tableName = "group_days", primaryKeys = ["sourceId", "date", "groupId"])
data class GroupDay(
    val sourceId: String,
    val date: LocalDate,
    val groupId: String,
    val ranges: List<TimeRange>,
    val publishedAt: LocalDateTime,
    val receivedAt: Instant,
)
