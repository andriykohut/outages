package party.orlyk.outages.sync

import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What one [SyncEngine.refresh] found: the [changes] that were stored and [failedSources], the sources it got no data for. */
data class SyncResult(
    val changes: List<AppliedChange>,
    val failedSources: Set<String>,
)

/**
 * Brings the stored schedules of the saved places' sources up to date, from the server first and from the source
 * itself when the server cannot supply fresh data.
 */
@Inject
@SingleIn(AppScope::class)
class SyncEngine(
    private val api: ServerApi,
    private val readers: FallbackReaders,
    private val store: ScheduleStore,
    private val places: PlaceRepository,
    private val clock: Clock,
) {
    private val mutex = Mutex()

    /**
     * Refreshes every source that a place uses, and [requestedSource] if there is one, one at a time, then deletes the
     * stored days older than a week.
     *
     * A source is read from the server first. The server's answer is fresh when its `checkedAt` is at most 30 minutes
     * old. If the server failed or was not fresh, the source itself is read directly, but only when the server has
     * given no fresh answer for 10 minutes and the device has not tried the source in the last 15 minutes. A source is in
     * [SyncResult.failedSources] when neither path gave it data; a server answer that is stale still counts as data.
     * A server answer is not applied when the server read the source before the device's last known reading of it.
     *
     * Calls are serialised, so a call that arrives during another waits for it and then refreshes again.
     */
    suspend fun refresh(requestedSource: String? = null): SyncResult =
        mutex.withLock {
            val changes = mutableListOf<AppliedChange>()
            val failed = mutableSetOf<String>()
            for (sourceId in (places.places().map { it.sourceId } + listOfNotNull(requestedSource)).distinct()) {
                if (!refreshSource(sourceId, changes)) failed += sourceId
            }
            store.pruneBefore(Kyiv.today(clock).minus(RetentionDays, DateTimeUnit.DAY))
            SyncResult(changes, failed)
        }

    /** Appends what changed to [changes] and returns whether the server or the source itself gave data for [sourceId]. */
    private suspend fun refreshSource(
        sourceId: String,
        changes: MutableList<AppliedChange>,
    ): Boolean {
        val now = clock.now()
        val response =
            try {
                api.schedule(sourceId)
            } catch (e: ServerException) {
                Log.w(Tag, "The server could not supply $sourceId", e)
                null
            }
        if (response != null) {
            // A source can change a day without moving its publication time, so an older answer can carry the same
            // time as a later direct reading and would replace it. A reading stored as later than now was taken
            // while the device's clock was ahead, and does not count.
            val lastRead = store.sync(sourceId).checkedAt?.takeIf { it <= now }
            val readAt = response.checkedAt
            if (lastRead == null || (readAt != null && readAt >= lastRead)) {
                changes += store.applyVersions(response.days.filter { it.sourceId == sourceId })
            }
            val fresh = readAt?.let { now - it <= FreshWindow } == true
            store.updateSync(sourceId) {
                it.copy(
                    checkedAt = listOfNotNull(lastRead, readAt).maxOrNull(),
                    serverFreshAt = if (fresh) now else it.serverFreshAt,
                )
            }
            if (fresh) return true
        }
        return readDirectly(sourceId, now, changes) || response != null
    }

    /** Reads [sourceId] itself if the rate limits allow; returns whether that gave data. */
    private suspend fun readDirectly(
        sourceId: String,
        now: Instant,
        changes: MutableList<AppliedChange>,
    ): Boolean {
        val reader = readers.reader(sourceId) ?: return false
        val sync = store.sync(sourceId)
        if (sync.serverFreshAt.isWithin(ServerQuiet, now)) return false
        if (sync.loeAttemptAt.isWithin(AttemptInterval, now)) return false
        // Recorded before the request, so a failed or cancelled attempt still counts against the limit.
        store.updateSync(sourceId) { it.copy(loeAttemptAt = now) }
        val result =
            try {
                reader.fetchCurrent()
            } catch (e: SourceFetchException) {
                Log.w(Tag, "Reading $sourceId directly failed", e)
                return false
            }
        result.parseFailures.forEach { Log.w(Tag, "A $sourceId document did not parse", it) }
        if (result.versions.isEmpty()) return false
        changes += store.applyVersions(result.versions)
        store.updateSync(sourceId) { it.copy(checkedAt = now) }
        return true
    }

    /**
     * Whether this is less than [window] before [now]. A time later than [now] is not: it was stored while the device's
     * clock was ahead.
     */
    private fun Instant?.isWithin(
        window: Duration,
        now: Instant,
    ): Boolean = this != null && now - this in Duration.ZERO..<window

    private companion object {
        const val Tag = "SyncEngine"
        const val RetentionDays = 7
        val FreshWindow = 30.minutes
        val ServerQuiet = 10.minutes
        val AttemptInterval = 15.minutes
    }
}
