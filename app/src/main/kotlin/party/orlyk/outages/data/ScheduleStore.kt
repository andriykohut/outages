package party.orlyk.outages.data

import androidx.room3.withWriteTransaction
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.db.GroupDay
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.db.SourceSync
import kotlin.time.Clock
import kotlin.time.Instant

/** The outage [ranges] of group [groupId] of [sourceId] on [date], as the source published them at [publishedAt]. */
data class GroupSchedule(
    val sourceId: String,
    val groupId: String,
    val date: LocalDate,
    val publishedAt: LocalDateTime,
    val ranges: List<TimeRange>,
)

/** One [GroupSchedule] per group of this version. */
fun ScheduleVersion.groupSchedules(): List<GroupSchedule> =
    groups.map { (groupId, ranges) -> GroupSchedule(sourceId, groupId, date, publishedAt, ranges) }

/** The schedule this push announces for its group. */
fun PushPayload.groupSchedule(): GroupSchedule = GroupSchedule(sourceId, group, date, publishedAt, ranges)

/** A schedule that [ScheduleStore.apply] stored and that the user may want to hear about. */
sealed interface AppliedChange {
    val schedule: GroupSchedule

    /** The ranges of an already stored day changed from [old] to the ones in [schedule]. */
    data class Changed(
        override val schedule: GroupSchedule,
        val old: List<TimeRange>,
    ) : AppliedChange

    /**
     * [schedule] is the first one stored for its group and day. [previousDayKnown] tells whether the group's schedule
     * for the day before was stored already, which separates a newly published day from a first sync that merely
     * filled an empty store.
     */
    data class FirstPublished(
        override val schedule: GroupSchedule,
        val previousDayKnown: Boolean,
    ) : AppliedChange
}

/** The schedules fetched for the saved places' groups and the freshness of each source. */
@Inject
@SingleIn(AppScope::class)
class ScheduleStore(
    private val db: OutagesDatabase,
    private val clock: Clock,
) {
    private val dayDao = db.groupDayDao()
    private val syncDao = db.sourceSyncDao()

    /**
     * Stores [schedules] in one transaction and returns the ones worth an alert, in the order given.
     *
     * Each entry is compared with the stored row for its source, date and group:
     * - no row: the entry is inserted and reported as [AppliedChange.FirstPublished];
     * - the stored row was published later than the entry: the entry is ignored, so a late or replayed delivery never
     *   brings back older times;
     * - the same ranges: only the publication and receipt times are updated, and nothing is reported;
     * - other ranges: the row is replaced and reported as [AppliedChange.Changed].
     *
     * [AppliedChange.FirstPublished.previousDayKnown] looks only at rows stored before this call, so a first sync
     * that delivers today and tomorrow together reports neither as following a known day.
     */
    suspend fun apply(schedules: List<GroupSchedule>): List<AppliedChange> =
        db.withWriteTransaction {
            val receivedAt = clock.now()
            val insertedHere = mutableSetOf<DayKey>()
            schedules.mapNotNull { applyOne(it, receivedAt, insertedHere) }
        }

    private suspend fun applyOne(
        schedule: GroupSchedule,
        receivedAt: Instant,
        insertedHere: MutableSet<DayKey>,
    ): AppliedChange? {
        val key = DayKey(schedule.sourceId, schedule.date, schedule.groupId)
        val stored = dayDao.find(key.sourceId, key.date, key.groupId)
        val row = GroupDay(key.sourceId, key.date, key.groupId, schedule.ranges, schedule.publishedAt, receivedAt)
        if (stored == null) {
            // Today's row, inserted a moment ago by this same call, must not make tomorrow look like a day that
            // followed a known one.
            val previous = key.copy(date = key.date.minus(1, DateTimeUnit.DAY))
            val previousDayKnown = previous !in insertedHere && dayDao.find(previous.sourceId, previous.date, previous.groupId) != null
            dayDao.upsert(row)
            insertedHere += key
            return AppliedChange.FirstPublished(schedule, previousDayKnown)
        }
        if (stored.publishedAt > schedule.publishedAt) return null
        dayDao.upsert(row)
        return if (stored.ranges == schedule.ranges) null else AppliedChange.Changed(schedule, old = stored.ranges)
    }

    /** Deletes the stored days dated before [date] and returns how many rows that removed. */
    suspend fun pruneBefore(date: LocalDate): Int = dayDao.deleteBefore(date)

    /** Emits the stored days dated [date] or later, again after every change to the stored days. */
    fun observeFrom(date: LocalDate): Flow<List<GroupDay>> = dayDao.observeFrom(date)

    /** The stored days dated [date] or later. */
    suspend fun daysFrom(date: LocalDate): List<GroupDay> = dayDao.from(date)

    /** Emits the sync state of every source that has one, again after every change. */
    fun observeSync(): Flow<List<SourceSync>> = syncDao.observeAll()

    /** The sync state of [sourceId]; a row with no events yet when none is stored. */
    suspend fun sync(sourceId: String): SourceSync = syncDao.find(sourceId) ?: SourceSync(sourceId)

    /** Replaces the sync state of [sourceId] with what [transform] makes of the current one, in one transaction. */
    suspend fun updateSync(
        sourceId: String,
        transform: (SourceSync) -> SourceSync,
    ) {
        db.withWriteTransaction {
            syncDao.upsert(transform(sync(sourceId)))
        }
    }

    private data class DayKey(
        val sourceId: String,
        val date: LocalDate,
        val groupId: String,
    )
}
