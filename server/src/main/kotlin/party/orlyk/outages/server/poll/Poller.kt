package party.orlyk.outages.server.poll

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.datetime.toKotlinLocalDateTime
import org.slf4j.LoggerFactory
import party.orlyk.outages.core.api.PushPayload
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.api.topicFor
import party.orlyk.outages.core.diff.diff
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.ArchiveSource
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.server.push.PushSender
import party.orlyk.outages.server.store.RecordResult
import party.orlyk.outages.server.store.VersionStore
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** How long the history goes back: versions dated more than this many days before today are pruned. */
internal const val RETENTION_DAYS = 365

/**
 * Takes one source's published schedules into [store] and tells devices through [push] about the
 * changes that matter to them.
 *
 * Which pushes are due follows only from what [store] returns when a version is recorded, so a
 * restarted process never repeats a push for a version that an earlier process stored. The pushes
 * of a poll are sent after all of its versions are stored, so that an outage of the push service
 * does not hold up the schedule. A crash in between loses those pushes instead of repeating them.
 */
class Poller(
    private val source: ScheduleSource,
    private val store: VersionStore,
    private val push: PushSender,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(Poller::class.java)
    val sourceId get() = source.info.id

    /** A version that was stored and what the store said about it. */
    private class StoredVersion(
        val version: ScheduleVersion,
        val result: RecordResult.Inserted,
    )

    /** An answer for a date, by its [contentHash], that is older than the stored latest version; first given at [since]. */
    private class AnswerThatWentBack(
        val contentHash: String,
        val since: Instant,
    )

    private val answersThatWentBack = mutableMapOf<LocalDate, AnswerThatWentBack>()

    /**
     * Fetches the source's current schedules, stores the new ones and then sends the pushes they call for,
     * returning when the last push is done. The source is marked as fetched successfully before the pushes, and
     * only when every published document was understood.
     *
     * @throws SourceFetchException if the fetch failed; nothing is stored.
     * @throws ScheduleParseException if a published document was not understood, after the documents
     * that were understood have been stored and pushed. Its message joins those of every such document.
     * Either way the failure is first recorded as the source's last error. So is any other exception except
     * cancellation, whether it comes before the source is marked or while the pushes are sent, but by its class
     * only: `/health` is public, and the message can hold details of the server.
     */
    suspend fun pollOnce() {
        val failure =
            try {
                poll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceFetchException) {
                throw e
            } catch (e: Exception) {
                // The store can be what failed, and then it fails here too.
                runCatching { store.markError(sourceId, SourceErrorKind.INTERNAL, e.javaClass.name, clock.now()) }
                    .onFailure(e::addSuppressed)
                throw e
            }
        if (failure != null) throw failure
    }

    /** Does the work of [pollOnce], but returns the [ScheduleParseException] instead of throwing it. */
    private suspend fun poll(): ScheduleParseException? {
        val current =
            try {
                source.fetchCurrent()
            } catch (e: SourceFetchException) {
                recordError(SourceErrorKind.UNREACHABLE, e)
                throw e
            }
        val stored = current.versions.mapNotNull { record(it) }
        val failure =
            current.parseFailures.takeIf { it.isNotEmpty() }?.let { failures ->
                ScheduleParseException(failures.joinToString("; ") { it.message.orEmpty() })
            }
        if (failure == null) {
            // For a date that this answer leaves out, the run of equal answers has ended.
            answersThatWentBack.keys.retainAll(current.versions.mapTo(mutableSetOf()) { it.date })
            store.markSuccess(sourceId, clock.now())
        } else {
            recordError(SourceErrorKind.FORMAT, failure)
        }
        stored.forEach { pushChanges(it) }
        return failure
    }

    /**
     * Stores every version of [archive] dated within the last [RETENTION_DAYS] days when the store holds
     * nothing for this source yet, without pushing: the archive is history, and having it stored keeps the
     * first polls of a fresh database from announcing it as newly published. Returns the number of versions
     * stored, 0 when the store was not empty and the archive was not fetched.
     *
     * @throws SourceFetchException if the archive could not be fetched.
     */
    suspend fun backfillIfEmpty(archive: ArchiveSource): Int {
        if (!store.isEmpty(sourceId)) return 0
        val fetchedAt = clock.now()
        return fetchArchive(archive).count { store.record(it, fetchedAt) is RecordResult.Inserted }
    }

    /**
     * Records every version of [archive] dated within the last [RETENTION_DAYS] days like [pollOnce] records
     * a polled one, so a version of today or later that polling missed still triggers its push. An archived
     * version published at the same time as the stored latest version of its date is skipped, so it never
     * replaces that version. Returns the number of versions stored.
     *
     * @throws SourceFetchException if the archive could not be fetched.
     */
    suspend fun syncArchive(archive: ArchiveSource): Int =
        fetchArchive(archive).count { version ->
            // The store gives a publishedAt tie to the version stored last, which for polls is the order LOE
            // sent them in. An archived version can be one LOE replaced long ago under the same timestamp.
            val latest = store.latest(version.sourceId, version.date)
            val stored = if (latest?.publishedAt == version.publishedAt) null else record(version)
            stored?.let { pushChanges(it) }
            stored != null
        }

    private fun recordError(
        kind: SourceErrorKind,
        e: Exception,
    ) {
        store.markError(sourceId, kind, e.message.orEmpty(), clock.now())
    }

    /** Fetches [archive] and returns its versions dated within the last [RETENTION_DAYS] days, which pruning keeps. */
    private suspend fun fetchArchive(archive: ArchiveSource): List<ScheduleVersion> {
        val result = archive.fetchArchive()
        if (result.unparseable > KNOWN_UNPARSEABLE_ARCHIVE_ENTRIES) {
            log.warn("{} archived schedules could not be parsed", result.unparseable)
        }
        val oldestKept = Kyiv.today(clock).minus(RETENTION_DAYS, DateTimeUnit.DAY)
        return result.versions.filter { it.date >= oldestKept }
    }

    /** Stores [polled] as [toStore] gives it. Returns null when nothing was stored. */
    private fun record(polled: ScheduleVersion): StoredVersion? {
        val version = toStore(polled) ?: return null
        val result = store.record(version, clock.now())
        if (result !is RecordResult.Inserted) return null
        log.info("{}: stored the schedule for {} published at {}", sourceId, version.date, version.publishedAt)
        return StoredVersion(version, result)
    }

    /**
     * Returns [polled] with the publication time to store and push it under, or null when it is not to be stored.
     *
     * A version with neither hours nor emergency only says that its date waits for a schedule. It is stored when it
     * ends an emergency, that is, when the stored latest version of the date has groups under emergency, and is
     * skipped otherwise.
     *
     * The versions of a source with an archive keep their time. Any other source's answer is its current state, so one
     * that differs from the stored latest version of its date has to become the latest, and devices order versions by
     * publication time:
     * - published in a later second than the latest, it keeps its time;
     * - published in the same second, it gets the time one millisecond after the latest;
     * - published in an earlier second, it gets that time too, but only once it has been the answer for its date in
     *   every successful poll for more than [STALE_ANSWER_LIMIT]. Until then it can be an outdated copy and is not
     *   stored. The wait is kept in memory, so a restart starts it again.
     */
    private fun toStore(polled: ScheduleVersion): ScheduleVersion? {
        val latest = store.latest(sourceId, polled.date)
        val wentBack = answersThatWentBack.remove(polled.date)
        val waits = polled.groups.isEmpty() && polled.emergency.isEmpty()
        if (waits && latest?.emergency.isNullOrEmpty()) return null
        if (latest == null || Capability.ARCHIVE in source.info.capabilities) return polled
        if (polled.contentHash == latest.contentHash) return polled

        val second = polled.publishedAt.wholeSecond()
        val latestSecond = latest.publishedAt.wholeSecond()
        if (second > latestSecond) return polled
        if (second < latestSecond) {
            val now = clock.now()
            val answer = wentBack?.takeIf { it.contentHash == polled.contentHash } ?: AnswerThatWentBack(polled.contentHash, now)
            if (now - answer.since <= STALE_ANSWER_LIMIT) {
                answersThatWentBack[polled.date] = answer
                return null
            }
        }
        val next =
            latest.publishedAt
                .toJavaLocalDateTime()
                .plusNanos(NANOS_PER_MILLISECOND)
                .toKotlinLocalDateTime()
        return polled.copy(publishedAt = next)
    }

    private fun LocalDateTime.wholeSecond() = LocalDateTime(date, LocalTime.fromSecondOfDay(time.toSecondOfDay()))

    /**
     * Pushes the version of [stored] to the devices of the groups it concerns, all groups at the same time, and returns
     * when every push is done:
     * - a version that did not become the latest for its date gets no push;
     * - a date before today gets no push, because a schedule for a past day is of no use to a device;
     * - the first version of today or a later date is a PUBLISHED push for every group, because no device
     *   has seen a schedule for that date yet;
     * - otherwise each group whose ranges differ from the latest version before it, or that has come under emergency,
     *   gets a SCHEDULE_CHANGED push, and so does every group when a notice of emergency shutdowns appears or goes;
     * - a group's first hours for a date get no push if they have no outage and the source
     *   [announces late][SourceInfo.announcesLate]: they only say that nothing was announced so far.
     *
     * A change of nothing but the hours in which an outage is only possible gets no push: they cause no alert, and the app
     * reads the schedule whenever it is opened.
     *
     * A server started on an empty database does not announce the archived schedules of a source that has an
     * archive: [backfillIfEmpty] stores them first, so the polls that follow find them already stored. Without
     * an archive, the first poll pushes what the source publishes.
     */
    private suspend fun pushChanges(stored: StoredVersion) {
        val version = stored.version
        if (!stored.result.isNewLatest || version.date < Kyiv.today(clock)) return

        val previous = stored.result.previousLatest
        val type = if (previous == null) PushType.PUBLISHED else PushType.SCHEDULE_CHANGED
        coroutineScope {
            for (change in diff(previous, version)) {
                if (source.info.announcesLate && change.old == null && change.new.isEmpty() && !change.emergency) continue
                val payload =
                    PushPayload(
                        type = type,
                        sourceId = version.sourceId,
                        group = change.group,
                        date = version.date,
                        publishedAt = version.publishedAt,
                        ranges = change.new,
                        previous = change.old,
                        emergency = change.emergency,
                        emergencyNoticeAt = change.emergencyNoticeAt,
                        possible = version.possible?.get(change.group),
                    )
                launch { push.send(topicFor(version.sourceId, change.group), payload) }
            }
        }
    }

    private companion object {
        /** LOE's archive holds one malformed placeholder from 2024, which is no reason to warn. */
        const val KNOWN_UNPARSEABLE_ARCHIVE_ENTRIES = 1

        const val NANOS_PER_MILLISECOND = 1_000_000L

        /** YASNO allows caches to keep an answer for 5 minutes, so what is still the answer after twice that is current. */
        val STALE_ANSWER_LIMIT = 10.minutes
    }
}
