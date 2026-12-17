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
 * [archiveInterval], and a once-a-day prune of versions dated more than 365 days before today.
 *
 * After each consecutive [SourceFetchException] (a rate-limited answer included) the wait before the
 * next poll doubles, up to 15 minutes, and returns to [pollInterval] after a successful poll.
 * A [ScheduleParseException] means the source changed its format, which waiting longer does not fix:
 * it is logged, the normal [pollInterval] applies and the backoff is neither raised nor reset.
 *
 * No failure ends the loop except coroutine cancellation.
 */
class PollLoop(
    private val poller: Poller,
    private val archive: ArchiveSource,
    private val store: VersionStore,
    private val clock: Clock,
    private val pollInterval: Duration = 120.seconds,
    private val archiveInterval: Duration = 6.hours,
) {
    private val log = LoggerFactory.getLogger(PollLoop::class.java)

    /**
     * Backfills an empty store, then polls forever. The first poll follows the backfill at once; the
     * archive sync and the prune run after a poll when they are due, a sync [archiveInterval] after the
     * previous attempt and a prune on the first poll of each Kyiv day.
     */
    suspend fun run() {
        attempt("Archive backfill") {
            val stored = poller.backfillIfEmpty(archive)
            if (stored > 0) log.info("Backfilled {} archived schedules", stored)
        }
        var backoff = pollInterval
        var lastArchiveSync = clock.now()
        var lastPruneDay: LocalDate? = null
        while (true) {
            var wait = pollInterval
            try {
                poller.pollOnce()
                backoff = pollInterval
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceFetchException) {
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF)
                wait = backoff
                log.warn("Poll failed: {}; next poll in {}", e.message, wait)
            } catch (e: ScheduleParseException) {
                log.error("The source's schedule format is not understood", e)
            } catch (e: Exception) {
                log.error("Poll failed", e)
            }

            if (clock.now() - lastArchiveSync >= archiveInterval) {
                lastArchiveSync = clock.now()
                attempt("Archive sync") {
                    val stored = poller.syncArchive(archive)
                    if (stored > 0) log.info("Archive sync stored {} schedules", stored)
                }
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

    /** Runs [block], logging instead of propagating any failure other than cancellation. */
    private suspend fun attempt(
        what: String,
        block: suspend () -> Unit,
    ) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error("{} failed", what, e)
        }
    }

    private companion object {
        const val RETENTION_DAYS = 365
        val MAX_BACKOFF = 15.minutes
    }
}
