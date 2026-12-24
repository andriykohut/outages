package party.orlyk.outages.sync

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.place
import party.orlyk.outages.testing.scheduleBody
import party.orlyk.outages.testing.version
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class SyncEngineTest {
    private val start = Instant.parse("2026-12-16T12:05:00Z")
    private val clock = MutableClock(start)
    private val today = LocalDate(2026, 12, 16)
    private val tomorrow = LocalDate(2026, 12, 17)
    private val published = LocalDateTime(2026, 12, 16, 8, 0)

    private val todayVersion = version(today, published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY)
    private val tomorrowVersion = version(tomorrow, published, "3.1" to HOME_TOMORROW)

    /** What the stand-in server answers with; null is HTTP 503. */
    private var serverBody: String? = null
    private val serverRequests = AtomicInteger()
    private val loe = FakeLoe()

    private lateinit var db: OutagesDatabase
    private lateinit var store: ScheduleStore
    private lateinit var places: PlaceRepository
    private lateinit var engine: SyncEngine

    private class FakeLoe : ScheduleSource {
        override val info = LoeSource.INFO
        var calls = 0
        var result: () -> CurrentResult = { CurrentResult(emptyList(), emptyList()) }

        override suspend fun fetchCurrent(): CurrentResult {
            calls++
            return result()
        }
    }

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        store = ScheduleStore(db, clock)
        places = PlaceRepository(db, clock)
        engine = syncEngine()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun syncEngine(onServerRequest: suspend () -> Unit = {}): SyncEngine {
        val http =
            HttpClient(
                MockEngine {
                    serverRequests.incrementAndGet()
                    onServerRequest()
                    serverBody?.let { respond(it, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) }
                        ?: respond("down", HttpStatusCode.ServiceUnavailable)
                },
            )
        val readers = FallbackReaders { id -> loe.takeIf { id == "loe" } }
        return SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), readers, store, places, clock)
    }

    private suspend fun addHome() = db.placeDao().insert(place(1, "Дім", "3.1"))

    private fun loeReturns(vararg versions: ScheduleVersion) {
        loe.result = { CurrentResult(versions.toList(), emptyList()) }
    }

    private suspend fun homeDays() = places.placeDays(today).single()

    @Test
    fun noPlacesNoRequests() =
        runTest {
            val result = engine.refresh()

            assertEquals(0, serverRequests.get())
            assertEquals(0, loe.calls)
            assertEquals(SyncResult(emptyList(), emptySet()), result)
        }

    @Test
    fun appliesServerDays() =
        runTest {
            addHome()
            val checkedAt = start - 2.minutes
            serverBody = scheduleBody(checkedAt, todayVersion, tomorrowVersion)

            val result = engine.refresh()

            val days = homeDays()
            assertEquals(HOME_TODAY, days.today)
            assertEquals(HOME_TOMORROW, days.tomorrow)
            assertEquals(checkedAt, store.sync("loe").checkedAt)
            assertEquals(start, store.sync("loe").serverFreshAt)
            assertEquals(0, loe.calls)
            assertEquals(emptySet(), result.failedSources)
            assertEquals(3, result.changes.size)
        }

    @Test
    fun serverDownUsesLoeRateLimited() =
        runTest {
            addHome()
            loeReturns(todayVersion, tomorrowVersion)

            val first = engine.refresh()

            assertEquals(1, loe.calls)
            assertEquals(HOME_TODAY, homeDays().today)
            assertEquals(start, store.sync("loe").checkedAt)
            assertEquals(start, store.sync("loe").loeAttemptAt)
            assertNull(store.sync("loe").serverFreshAt)
            assertEquals(emptySet(), first.failedSources)

            clock.now = start + 5.minutes
            val tooSoon = engine.refresh()

            assertEquals(1, loe.calls)
            assertEquals(setOf("loe"), tooSoon.failedSources)

            clock.now = start + 16.minutes
            engine.refresh()

            assertEquals(2, loe.calls)
            assertEquals(start + 16.minutes, store.sync("loe").checkedAt)
        }

    @Test
    fun recentServerSuccessSkipsLoe() =
        runTest {
            addHome()
            store.updateSync("loe") { it.copy(serverFreshAt = start - 3.minutes) }

            val result = engine.refresh()

            assertEquals(0, loe.calls)
            assertEquals(setOf("loe"), result.failedSources)
        }

    @Test
    fun staleServerTriggersLoe() =
        runTest {
            addHome()
            store.updateSync("loe") { it.copy(serverFreshAt = start - 20.minutes) }
            serverBody = scheduleBody(start - 2.hours, todayVersion)
            loeReturns(version(tomorrow, published, "3.1" to HOME_TOMORROW))

            engine.refresh()

            val days = homeDays()
            assertEquals(HOME_TODAY, days.today)
            assertEquals(HOME_TOMORROW, days.tomorrow)
            assertEquals(1, loe.calls)
            assertEquals(start, store.sync("loe").checkedAt)
            assertEquals(start - 20.minutes, store.sync("loe").serverFreshAt)
        }

    @Test
    fun nullCheckedAtAppliesDaysButIsNotFresh() =
        runTest {
            addHome()
            serverBody = scheduleBody(null, todayVersion)

            engine.refresh()

            assertEquals(HOME_TODAY, homeDays().today)
            assertNull(store.sync("loe").checkedAt)
            assertNull(store.sync("loe").serverFreshAt)
            assertEquals(1, loe.calls)
        }

    @Test
    fun bothFailingKeepsData() =
        runTest {
            addHome()
            store.apply(todayVersion.groupSchedules())
            val earlier = start - 1.hours
            store.updateSync("loe") { it.copy(checkedAt = earlier) }
            loe.result = { throw SourceFetchException("LOE is down") }

            val result = engine.refresh()

            assertEquals(HOME_TODAY, homeDays().today)
            assertEquals(earlier, store.sync("loe").checkedAt)
            assertEquals(setOf("loe"), result.failedSources)
            assertEquals(emptyList<AppliedChange>(), result.changes)
        }

    @Test
    fun failedLoeAttemptRecordsTimeAndRateLimitsRetry() =
        runTest {
            addHome()
            loe.result = { throw SourceFetchException("LOE is down") }

            val first = engine.refresh()

            assertEquals(1, loe.calls)
            assertEquals(start, store.sync("loe").loeAttemptAt)
            assertEquals(setOf("loe"), first.failedSources)

            clock.now = start + 5.minutes
            val retry = engine.refresh()

            assertEquals(1, loe.calls)
            assertEquals(setOf("loe"), retry.failedSources)
        }

    @Test
    fun parseErrorFromLoeIsFailure() =
        runTest {
            addHome()
            loe.result = { CurrentResult(emptyList(), listOf(ScheduleParseException("unexpected cell"))) }

            val result = engine.refresh()

            assertEquals(setOf("loe"), result.failedSources)
            assertNull(store.sync("loe").checkedAt)
            assertEquals(1, loe.calls)
        }

    @Test
    fun parsedDocumentStillAppliesBesideAFailedOne() =
        runTest {
            addHome()
            loe.result = { CurrentResult(listOf(todayVersion), listOf(ScheduleParseException("tomorrow did not parse"))) }

            val result = engine.refresh()

            assertEquals(HOME_TODAY, homeDays().today)
            assertEquals(emptySet(), result.failedSources)
            assertEquals(start, store.sync("loe").checkedAt)
        }

    @Test
    fun prunesWeekOldDays() =
        runTest {
            addHome()
            store.apply(
                listOf(
                    version(LocalDate(2026, 12, 8), published, "3.1" to HOME_TODAY),
                    version(LocalDate(2026, 12, 9), published, "3.1" to HOME_TODAY),
                ).flatMap { it.groupSchedules() },
            )
            serverBody = scheduleBody(start - 1.minutes, todayVersion)

            engine.refresh()

            val storedDates = store.daysFrom(LocalDate(2026, 1, 1)).map { it.date }.toSet()
            assertEquals(setOf(LocalDate(2026, 12, 9), today), storedDates)
        }

    @Test
    fun sourcesWithoutPlacesAreNotRefreshed() =
        runTest {
            db.placeDao().insert(place(1, "Дім", "3.1", sourceId = "other"))
            serverBody = scheduleBody(start, todayVersion)

            engine.refresh()

            assertEquals(1, serverRequests.get())
            assertEquals(0, loe.calls)
        }

    @Test
    fun refreshCallsDoNotOverlap() =
        runTest {
            addHome()
            val inFlight = AtomicInteger()
            val mostInFlight = AtomicInteger()
            val gate = CompletableDeferred<Unit>()
            val serialised =
                syncEngine {
                    mostInFlight.accumulateAndGet(inFlight.incrementAndGet(), ::maxOf)
                    gate.await()
                    inFlight.decrementAndGet()
                }
            serverBody = scheduleBody(start, todayVersion)

            val calls = List(2) { async(Dispatchers.Default) { serialised.refresh() } }
            // Real time: without the lock the second call would be waiting in the handler by now.
            withContext(Dispatchers.Default) { delay(200) }
            gate.complete(Unit)
            calls.awaitAll()

            assertEquals(1, mostInFlight.get())
            assertEquals(2, serverRequests.get())
        }

    private val homeHours = version(today, published, "3.1" to HOME_TODAY)
    private val homeEmergency = version(today, published, emergency = setOf("3.1"))

    /** Refreshes at minutes 0, 5, 16, 21 and 32 after [start] and returns what each refresh reported. */
    private suspend fun refreshForHalfAnHour(): List<List<AppliedChange>> =
        listOf(0, 5, 16, 21, 32).map {
            clock.now = start + it.minutes
            engine.refresh().changes
        }

    @Test
    fun aStaleServerAnswerDoesNotUndoADirectReading() =
        runTest {
            addHome()
            serverBody = scheduleBody(start - 2.hours, homeHours)
            loeReturns(homeEmergency)

            val reported = refreshForHalfAnHour()

            val hours = homeHours.groupSchedules().single()
            val emergency = homeEmergency.groupSchedules().single()
            val first = listOf(AppliedChange.FirstPublished(hours), AppliedChange.Changed(emergency, old = HOME_TODAY))
            assertEquals(listOf(first) + List(4) { emptyList<AppliedChange>() }, reported)
            assertEquals(true, homeDays().todayEmergency)
        }

    @Test
    fun aStaleServerAnswerDoesNotBringBackAnEmergency() =
        runTest {
            addHome()
            serverBody = scheduleBody(start - 2.hours, homeEmergency)
            loeReturns(homeHours)

            val reported = refreshForHalfAnHour()

            val emergency = homeEmergency.groupSchedules().single()
            val hours = homeHours.groupSchedules().single()
            val first = listOf(AppliedChange.FirstPublished(emergency), AppliedChange.Changed(hours, old = null))
            assertEquals(listOf(first) + List(4) { emptyList<AppliedChange>() }, reported)
            assertEquals(HOME_TODAY, homeDays().today)
        }

    @Test
    fun aServerAnswerInWhichTheDayWaitsEndsTheEmergency() =
        runTest {
            addHome()
            store.apply(homeEmergency.groupSchedules())
            serverBody = scheduleBody(start, version(today, published))

            val result = engine.refresh()

            assertEquals(SyncResult(emptyList(), emptySet()), result)
            assertEquals(emptyList(), store.daysFrom(today))
        }

    @Test
    fun aDirectReadingInWhichEveryDayWaitsEndsTheEmergency() =
        runTest {
            addHome()
            store.apply(homeEmergency.groupSchedules())
            loeReturns(version(today, published), version(tomorrow, published))

            val result = engine.refresh()

            assertEquals(SyncResult(emptyList(), emptySet()), result)
            assertEquals(emptyList(), store.daysFrom(today))
            assertEquals(start, store.sync("loe").checkedAt)
        }

    @Test
    fun aServerAnswerReadAfterTheDirectReadingIsApplied() =
        runTest {
            addHome()
            serverBody = scheduleBody(start - 2.hours, homeHours)
            loeReturns(homeEmergency)
            engine.refresh()

            clock.now = start + 5.minutes
            serverBody = scheduleBody(start + 3.minutes, homeHours)
            engine.refresh()

            assertEquals(HOME_TODAY, homeDays().today)
        }

    @Test
    fun aReadingStoredWhileTheClockWasAheadDoesNotBlockTheServer() =
        runTest {
            addHome()
            clock.now = start + 24.hours
            loeReturns(homeHours)
            engine.refresh()

            clock.now = start
            serverBody = scheduleBody(start, homeEmergency)
            engine.refresh()

            assertEquals(true, homeDays().todayEmergency)
            assertEquals(start, store.sync("loe").checkedAt)
        }

    @Test
    fun timesStoredWhileTheClockWasAheadDoNotBlockADirectReading() =
        runTest {
            addHome()
            store.updateSync("loe") { it.copy(serverFreshAt = start + 5.hours, loeAttemptAt = start + 5.hours) }
            loeReturns(todayVersion)

            engine.refresh()

            assertEquals(1, loe.calls)
            assertEquals(HOME_TODAY, homeDays().today)
        }

    @Test
    fun daysOfAnotherSourceInAServerAnswerAreIgnored() =
        runTest {
            addHome()
            val kyiv = version(today, published, "3.1" to WORK_TODAY, sourceId = "dtek-kem")
            serverBody = scheduleBody(start, todayVersion, kyiv)

            val result = engine.refresh()

            assertEquals(setOf("loe"), result.changes.map { it.schedule.sourceId }.toSet())
            assertEquals(HOME_TODAY, homeDays().today)
        }
}
