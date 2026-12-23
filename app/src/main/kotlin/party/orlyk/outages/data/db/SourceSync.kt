package party.orlyk.outages.data.db

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlin.time.Instant

/**
 * What the device knows about how fresh the data of [sourceId] is. A null field means the event has not happened yet.
 *
 * [checkedAt] is the newest time any path confirmed the source's data: the server's own `checkedAt`, or the device's
 * time after it read the source directly with success. [serverFreshAt] is when the device last received a fresh server
 * answer, meaning one whose `checkedAt` is within 30 minutes; a stale answer, or one without a `checkedAt`, does not
 * set it. [loeAttemptAt] is when the device last tried the source directly.
 */
@Entity(tableName = "source_sync")
data class SourceSync(
    @PrimaryKey val sourceId: String,
    val checkedAt: Instant? = null,
    val serverFreshAt: Instant? = null,
    val loeAttemptAt: Instant? = null,
)
