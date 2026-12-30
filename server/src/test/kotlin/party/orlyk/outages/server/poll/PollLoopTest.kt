@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.server.poll

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import party.orlyk.outages.core.source.ArchiveResult
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceRateLimitedException
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.server.store.VersionStore
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class PollLoopTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var store: VersionStore
    private val source = FakeScheduleSource()
    private val archive = FakeArchiveSource()
    private val push = RecordingPushSender()
    private val start = Instant.parse("2026-12-16T10:00:00Z")

    private val fetchFailure: () -> CurrentResult = { throw SourceFetchException("down") }
    private val parseFailure: () -> CurrentResult = { CurrentResult(emptyList(), listOf(ScheduleParseException("unknown line"))) }
    private val success: () -> CurrentResult = { CurrentResult(emptyList(), emptyList()) }

    @BeforeEach
    fun openStore() {
        store = VersionStore(tempDir.resolve("outages.db").toString())
    }

    @AfterEach
    fun closeStore() = store.close()

    private fun TestScope.loop(archiveInterval: Duration = 6.hours): PollLoop {
        val clock = virtualClock(start)
        return PollLoop(Poller(source, store, push, clock), archive, store, clock, archiveInterval = archiveInterval)
    }

    /** Makes the source answer successive fetches with [outcomes], then succeed; returns the seconds at which each fetch happened. */
    private fun TestScope.scriptPolls(vararg outcomes: () -> CurrentResult): List<Long> {
        val remaining = ArrayDeque(outcomes.toList())
        val pollTimes = mutableListOf<Long>()
        source.respond = {
            pollTimes += testScheduler.currentTime / 1000
            (remaining.removeFirstOrNull() ?: success)()
        }
        return pollTimes
    }

    /** Makes the archive answer successive fetches with [outcomes], then with an empty archive; returns the seconds at which each fetch happened. */
    private fun TestScope.recordArchiveFetches(vararg outcomes: () -> ArchiveResult): List<Long> {
        val remaining = ArrayDeque(outcomes.toList())
        val fetchTimes = mutableListOf<Long>()
        archive.respond = {
            fetchTimes += testScheduler.currentTime / 1000
            remaining.removeFirstOrNull()?.invoke() ?: ArchiveResult(emptyList(), 0)
        }
        return fetchTimes
    }

    private suspend fun TestScope.runFor(duration: Duration) {
        advanceTimeBy(duration)
        runCurrent()
    }

    @Test
    fun backsOffOnFailuresAndResets() =
        runTest {
            val pollTimes = scriptPolls(fetchFailure, fetchFailure, success)
            backgroundScope.launch { loop().run() }

            runFor(840.seconds)

            assertEquals(listOf(0L, 240, 720, 840), pollTimes)
        }

    @Test
    fun backoffCapsAtFifteenMinutes() =
        runTest {
            val pollTimes = scriptPolls(*Array(6) { fetchFailure })
            backgroundScope.launch { loop().run() }

            runFor(3420.seconds)

            assertEquals(listOf(0L, 240, 720, 1620, 2520, 3420), pollTimes)
        }

    @Test
    fun aMaxBackoffOfThePollIntervalKeepsThePaceAfterFailures() =
        runTest {
            val pollTimes = scriptPolls(*Array(3) { fetchFailure })
            backgroundScope.launch {
                val clock = virtualClock(start)
                PollLoop(Poller(source, store, push, clock), null, store, clock, 5.minutes, maxBackoff = 5.minutes).run()
            }

            runFor(1200.seconds)

            assertEquals(listOf(0L, 300, 600, 900, 1200), pollTimes)
        }

    @Test
    fun rateLimitingBacksOffLikeAnyFetchFailure() =
        runTest {
            val pollTimes = scriptPolls({ throw SourceRateLimitedException("429") }, success)
            backgroundScope.launch { loop().run() }

            runFor(240.seconds)

            assertEquals(listOf(0L, 240), pollTimes)
        }

    @Test
    fun parseFailureWaitsTheNormalIntervalAndKeepsTheBackoff() =
        runTest {
            val pollTimes = scriptPolls(fetchFailure, fetchFailure, parseFailure, fetchFailure, success, success)
            backgroundScope.launch { loop().run() }

            runFor(1860.seconds)

            assertEquals(listOf(0L, 240, 720, 840, 1740, 1860), pollTimes)
        }

    @Test
    fun unexpectedPollFailureWaitsTheNormalInterval() =
        runTest {
            val pollTimes = scriptPolls({ error("boom") }, success)
            backgroundScope.launch { loop().run() }

            runFor(120.seconds)

            assertEquals(listOf(0L, 120), pollTimes)
        }

    @Test
    fun aStoreThatFailsDoesNotStopPolling() =
        runTest {
            val pollTimes = scriptPolls()
            backgroundScope.launch { loop().run() }
            runCurrent()
            store.close()

            runFor(240.seconds)

            assertEquals(listOf(0L, 120, 240), pollTimes)
        }

    @Test
    fun archiveFailuresDoNotStopPolling() =
        runTest {
            val archiveTimes = mutableListOf<Long>()
            archive.respond = {
                archiveTimes += testScheduler.currentTime / 1000
                error("archive boom")
            }
            val pollTimes = scriptPolls()
            backgroundScope.launch { loop(archiveInterval = 10.minutes).run() }

            runFor(720.seconds)

            assertEquals(listOf(0L, 600), archiveTimes)
            assertEquals(listOf(0L, 120, 240, 360, 480, 600, 720), pollTimes)
        }

    @Test
    fun failedBackfillWaitsTheBackoffBeforeTheFirstPoll() =
        runTest {
            archive.respond = { throw SourceRateLimitedException("429") }
            val pollTimes = scriptPolls()
            backgroundScope.launch { loop().run() }

            runFor(360.seconds)

            assertEquals(listOf(240L, 360), pollTimes)
        }

    @Test
    fun dueArchiveSyncWaitsForAPollThatDoesNotFail() =
        runTest {
            val archiveTimes = recordArchiveFetches()
            val pollTimes = scriptPolls(success, success, success, success, success, fetchFailure)
            backgroundScope.launch { loop(archiveInterval = 10.minutes).run() }

            runFor(840.seconds)

            assertEquals(listOf(0L, 120, 240, 360, 480, 600, 840), pollTimes)
            assertEquals(listOf(0L, 840), archiveTimes)
        }

    @Test
    fun failedArchiveSyncBacksOffBeforeTheNextPoll() =
        runTest {
            val archiveTimes = recordArchiveFetches({ ArchiveResult(emptyList(), 0) }, { throw SourceFetchException("archive down") })
            val pollTimes = scriptPolls()
            backgroundScope.launch { loop(archiveInterval = 10.minutes).run() }

            runFor(960.seconds)

            assertEquals(listOf(0L, 600), archiveTimes)
            assertEquals(listOf(0L, 120, 240, 360, 480, 600, 840, 960), pollTimes)
        }

    @Test
    fun pollsWithoutAnArchive() =
        runTest {
            val pollTimes = scriptPolls()
            val clock = virtualClock(start)
            backgroundScope.launch { PollLoop(Poller(source, store, push, clock), null, store, clock, 180.seconds).run() }

            runCurrent()
            assertEquals(listOf(0L), pollTimes)

            runFor(180.seconds)
            assertEquals(listOf(0L, 180), pollTimes)
        }

    @Test
    fun aFailingSourceDoesNotSlowAnother() =
        runTest {
            val clock = virtualClock(start)
            val failing = FakeScheduleSource(LoeSource.INFO.copy(id = "other"))
            failing.respond = { throw SourceFetchException("down") }
            val pollTimes = scriptPolls()
            for (polled in listOf(failing, source)) {
                backgroundScope.launch { PollLoop(Poller(polled, store, push, clock), null, store, clock, 180.seconds).run() }
            }

            runFor(540.seconds)

            assertEquals(listOf(0L, 180, 360, 540), pollTimes)
            assertEquals(2, failing.calls)
        }

    @Test
    fun cancellationEndsTheLoop() =
        runTest {
            archive.respond = { awaitCancellation() }
            val job = launch { loop().run() }
            runCurrent()

            job.cancel()
            runCurrent()

            assertTrue(job.isCancelled)
            assertEquals(0, source.calls)
        }

    @Test
    fun syncsTheArchiveEveryArchiveInterval() =
        runTest {
            val archiveTimes = mutableListOf<Long>()
            archive.respond = {
                archiveTimes += testScheduler.currentTime / 1000
                ArchiveResult(emptyList(), 0)
            }
            scriptPolls()
            backgroundScope.launch { loop(archiveInterval = 10.minutes).run() }

            runFor(1200.seconds)

            assertEquals(listOf(0L, 600, 1200), archiveTimes)
        }

    @Test
    fun prunesOncePerKyivDay() =
        runTest {
            val tooOld = LocalDate(2025, 12, 15)
            val oldest = LocalDate(2025, 12, 16)
            val published = LocalDateTime(2025, 12, 14, 12, 0)
            store.record(scheduleVersion(tooOld, published), start)
            store.record(scheduleVersion(oldest, published), start)
            scriptPolls()
            backgroundScope.launch { loop().run() }

            runCurrent()

            assertNull(store.latest("loe", tooOld))
            assertNotNull(store.latest("loe", oldest))

            advanceTimeBy(1.hours)
            val anotherOld = LocalDate(2025, 1, 1)
            store.record(scheduleVersion(anotherOld, published), start)
            advanceTimeBy(10.hours + 59.minutes)

            assertNotNull(store.latest("loe", anotherOld))

            runFor(1.minutes)

            assertNull(store.latest("loe", anotherOld))
        }
}
