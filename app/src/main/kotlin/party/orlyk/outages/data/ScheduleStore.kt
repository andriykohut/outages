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
import party.orlyk.outages.data.db.knownRanges
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The outage [ranges] of group [groupId] of [sourceId] on [date], as the source published them at [publishedAt]. With
 * [emergency], emergency shutdowns replace the schedule of the day and [ranges] is empty. With [emergencyNoticeAt] the
 * source announced at that time emergency shutdowns that [ranges] leaves out, so the hours may not hold. [possible] are the
 * hours in which an outage is only possible, null when the source does not mark them.
 */
data class GroupSchedule(
    val sourceId: String,
    val groupId: String,
    val date: LocalDate,
    val publishedAt: LocalDateTime,
    val ranges: List<TimeRange>,
    val emergency: Boolean = false,
    val emergencyNoticeAt: LocalDateTime? = null,
    val possible: List<TimeRange>? = null,
)

/** One [GroupSchedule] per group of this version, those under emergency included. */
fun ScheduleVersion.groupSchedules(): List<GroupSchedule> =
    groups.map { (groupId, ranges) ->
        GroupSchedule(
            sourceId,
            groupId,
            date,
            publishedAt,
            ranges,
            emergencyNoticeAt = emergencyNoticeAt,
            possible = possible?.get(groupId),
        )
    } +
        emergency.map { GroupSchedule(sourceId, it, date, publishedAt, emptyList(), emergency = true) }

/** The schedule this push announces for its group. */
fun PushPayload.groupSchedule(): GroupSchedule =
    GroupSchedule(sourceId, group, date, publishedAt, ranges, emergency, emergencyNoticeAt, possible)

/** A schedule that [ScheduleStore.apply] stored and that the user may want to hear about. */
sealed interface AppliedChange {
    val schedule: GroupSchedule

    /**
     * An already stored day changed to what [schedule] says: other ranges, emergency shutdowns that started or ended, or
     * a notice of them. [old] is null when the stored day was under emergency. [noticeStarted] is true when [schedule]
     * has a notice and the stored day had none; [old] and the new ranges can then be equal.
     */
    data class Changed(
        override val schedule: GroupSchedule,
        val old: List<TimeRange>?,
        val noticeStarted: Boolean = false,
    ) : AppliedChange

    /** [schedule] is the first one stored for its group and day; it may have been published long before it was stored. */
    data class FirstPublished(
        override val schedule: GroupSchedule,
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
     * - the same ranges, or emergency before and after, and no notice that starts: the row is updated and nothing is
     *   reported, also when a notice ends or the hours in which an outage is only possible change;
     * - anything else: the row is replaced and reported as [AppliedChange.Changed].
     *
     * The first row of a day under emergency is not reported when the day before is stored under emergency too.
     */
    suspend fun apply(schedules: List<GroupSchedule>): List<AppliedChange> = db.withWriteTransaction { applyAll(schedules) }

    /**
     * Stores the schedules of [versions], which are all that a source says about their dates, as [apply] does and returns
     * the same.
     *
     * In the same transaction, a stored day under emergency is deleted, without being reported, when the version of its
     * date has its group neither with hours nor under emergency: the group waits for a schedule. A row published later than
     * that version stays, and so does a row with hours.
     */
    suspend fun applyVersions(versions: List<ScheduleVersion>): List<AppliedChange> =
        db.withWriteTransaction {
            versions.forEach { deleteEndedEmergencies(it) }
            applyAll(versions.flatMap { it.groupSchedules() })
        }

    private suspend fun deleteEndedEmergencies(version: ScheduleVersion) {
        val ended =
            dayDao.underEmergency(version.sourceId, version.date).filter {
                it.groupId !in version.groups && it.groupId !in version.emergency && it.publishedAt <= version.publishedAt
            }
        dayDao.delete(ended)
    }

    private suspend fun applyAll(schedules: List<GroupSchedule>): List<AppliedChange> {
        val receivedAt = clock.now()
        return schedules.mapNotNull { applyOne(it, receivedAt) }
    }

    private suspend fun applyOne(
        schedule: GroupSchedule,
        receivedAt: Instant,
    ): AppliedChange? {
        val stored = dayDao.find(schedule.sourceId, schedule.date, schedule.groupId)
        val row =
            GroupDay(
                schedule.sourceId,
                schedule.date,
                schedule.groupId,
                schedule.ranges,
                schedule.publishedAt,
                receivedAt,
                schedule.emergency,
                schedule.emergencyNoticeAt,
                schedule.possible,
            )
        if (stored == null) {
            val goesOn = schedule.emergency && underEmergencyTheDayBefore(schedule)
            dayDao.upsert(row)
            return if (goesOn) null else AppliedChange.FirstPublished(schedule)
        }
        if (stored.publishedAt > schedule.publishedAt) return null
        dayDao.upsert(row)
        val noticeStarted = stored.emergencyNoticeAt == null && row.emergencyNoticeAt != null
        if (stored.knownRanges == row.knownRanges && !noticeStarted) return null
        return AppliedChange.Changed(schedule, old = stored.knownRanges, noticeStarted)
    }

    private suspend fun underEmergencyTheDayBefore(schedule: GroupSchedule): Boolean =
        dayDao.find(schedule.sourceId, schedule.date.minus(1, DateTimeUnit.DAY), schedule.groupId)?.emergency == true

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
}
