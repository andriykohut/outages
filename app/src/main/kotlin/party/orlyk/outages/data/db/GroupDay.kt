package party.orlyk.outages.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.TimeRange
import kotlin.time.Instant

/**
 * The outage [ranges] of group [groupId] of [sourceId] on [date], as the source published them at [publishedAt]
 * (Europe/Kyiv wall clock) and as the device last stored them at [receivedAt]. An empty list is a published day
 * without outages.
 *
 * With [emergency] the source says emergency shutdowns replace the schedule of the day; [ranges] is then empty and says
 * nothing about outages, so read the hours through [knownRanges].
 *
 * [emergencyNoticeAt] is when the source announced emergency shutdowns that [ranges] leaves out, so that on [date] the
 * hours may not hold; null without such a notice.
 */
@Entity(tableName = "group_days", primaryKeys = ["sourceId", "date", "groupId"])
data class GroupDay(
    val sourceId: String,
    val date: LocalDate,
    val groupId: String,
    val ranges: List<TimeRange>,
    val publishedAt: LocalDateTime,
    val receivedAt: Instant,
    @ColumnInfo(defaultValue = "0")
    val emergency: Boolean = false,
    val emergencyNoticeAt: LocalDateTime? = null,
)

/** The hours without power, or null when emergency shutdowns leave them unknown. */
val GroupDay.knownRanges: List<TimeRange>?
    get() = ranges.takeUnless { emergency }
