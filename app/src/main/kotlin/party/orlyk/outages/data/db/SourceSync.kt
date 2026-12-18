package party.orlyk.outages.data.db

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlin.time.Instant

/**
 * What the device knows about how fresh the data of [sourceId] is. A null field means the event has not happened yet.
 *
 * [checkedAt] is when the server last fetched the source successfully, [serverFreshAt] is when the device last got
 * data from the server, and [loeAttemptAt] is when the device last tried LOE directly.
 */
@Entity(tableName = "source_sync")
data class SourceSync(
    @PrimaryKey val sourceId: String,
    val checkedAt: Instant? = null,
    val serverFreshAt: Instant? = null,
    val loeAttemptAt: Instant? = null,
)
