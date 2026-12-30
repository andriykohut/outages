package party.orlyk.outages.server.poll

import kotlinx.coroutines.delay
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import org.slf4j.LoggerFactory
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.ArchiveSource
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.server.store.VersionStore
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Drives [poller] for the lifetime of the server: one poll every [pollInterval], an archive sync every
 * [archiveInterval] when the source has an [archive] (null means no backfill and no sync), and a once-a-day
 * prune of versions dated more than [RETENTION_DAYS] days before today.
 *
 * After each consecutive [SourceFetchException] (a rate-limited answer included), whether from a poll, the
 * archive backfill or an archive sync, the wait before the next poll doubles, up to [maxBackoff], and returns
 * to [pollInterval] after a successful poll. An archive sync that falls due when a poll has just failed that
 * way waits for the next poll that does not, so the source is never asked again right after a failed request.
 * A [ScheduleParseException] means the source changed its format, which waiting longer does not fix:
 * it is logged, the normal [pollInterval] applies and the backoff is neither raised nor reset.
 *
 * No failure ends the loop except coroutine cancellation.
 */
class PollLoop(
    private val poller: Poller,
    private val archive: ArchiveSource?,
    private val store: VersionStore,
    private val clock: Clock,
    private val pollInterval: Duration = 120.seconds,
    private val archiveInterval: Duration = 6.hours,
    private val maxBackoff: Duration = MAX_BACKOFF,
) {
    private val log = LoggerFactory.getLogger(PollLoop::class.java)

    /**
     * Backfills an empty store from the [archive], then polls forever. The first poll follows the backfill at
     * once unless the backfill failed with a [SourceFetchException]; the archive sync and the prune run after a
     * poll when they are due, a sync [archiveInterval] after the previous attempt and a prune on the first poll
     * of each Kyiv day.
     */
    suspend fun run() {
        var backoff = pollInterval

        /** Doubles the backoff after [what] failed with [failure] and returns it as the wait before the next poll. */
        fun backOff(
            what: String,
            failure: SourceFetchException,
        ): Duration {
            backoff = (backoff * 2).coerceAtMost(maxBackoff)
            log.warn("{}: {} failed: {}; next poll in {}", poller.sourceId, what, failure.message, backoff)
            return backoff
        }

        if (archive != null) {
            attempt("Archive backfill") {
                val stored = poller.backfillIfEmpty(archive)
                if (stored > 0) log.info("{}: backfilled {} archived schedules", poller.sourceId, stored)
            }?.let { delay(backOff("Archive backfill", it)) }
        }
        var lastArchiveSync = clock.now()
        var lastPruneDay: LocalDate? = null
        while (true) {
            var wait = pollInterval
            var pollFetchFailed = false
            try {
                poller.pollOnce()
                backoff = pollInterval
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceFetchException) {
                wait = backOff("Poll", e)
                pollFetchFailed = true
            } catch (e: ScheduleParseException) {
                log.warn("{}: the schedule format is not understood: {}", poller.sourceId, e.message)
            } catch (e: Exception) {
                log.error("{}: poll failed", poller.sourceId, e)
            }

            if (archive != null && !pollFetchFailed && clock.now() - lastArchiveSync >= archiveInterval) {
                lastArchiveSync = clock.now()
                attempt("Archive sync") {
                    val stored = poller.syncArchive(archive)
                    if (stored > 0) log.info("{}: archive sync stored {} schedules", poller.sourceId, stored)
                }?.let { wait = backOff("Archive sync", it) }
            }

            val today = Kyiv.today(clock)
            if (today != lastPruneDay) {
                lastPruneDay = today
                attempt("Prune") {
                    val pruned = store.pruneBefore(today.minus(RETENTION_DAYS, DateTimeUnit.DAY))
                    if (pruned > 0) log.info("Pruned {} old schedules", pruned)
                }
            }

            delay(wait)
        }
    }

    /**
     * Runs [block] and returns the [SourceFetchException] it failed with, or null. Any other failure except
     * cancellation is logged and swallowed.
     */
    private suspend fun attempt(
        what: String,
        block: suspend () -> Unit,
    ): SourceFetchException? {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SourceFetchException) {
            return e
        } catch (e: Exception) {
            log.error("{}: {} failed", poller.sourceId, what, e)
        }
        return null
    }

    companion object {
        val MAX_BACKOFF = 15.minutes
    }
}
