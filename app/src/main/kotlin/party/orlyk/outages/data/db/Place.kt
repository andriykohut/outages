package party.orlyk.outages.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import kotlin.time.Instant

/**
 * A saved place: a [name] the user chose for the outage [groupId] of [sourceId] that the place belongs to.
 *
 * [changeAlerts] turns the alert on a schedule change on or off, [headsUpMinutes] is how long before an outage starts
 * the heads-up alert fires, [powerBackAlerts] turns the alert at the scheduled end of an outage on or off, and [countdown]
 * turns the pinned countdown to an outage and to its end on or off. [id] is 0 until the place is inserted.
 *
 * Places are listed by [position], and those with the same one by [createdAt]. Positions can have gaps.
 */
@Entity(tableName = "places")
data class Place(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sourceId: String,
    val groupId: String,
    val changeAlerts: Boolean = true,
    val headsUpMinutes: Int = 30,
    val createdAt: Instant,
    @ColumnInfo(defaultValue = "0") val powerBackAlerts: Boolean = false,
    @ColumnInfo(defaultValue = "0") val countdown: Boolean = false,
    @ColumnInfo(defaultValue = "0") val position: Int = 0,
)
