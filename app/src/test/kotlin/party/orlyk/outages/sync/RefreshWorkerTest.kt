@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.sync

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.push.TopicSync
import party.orlyk.outages.testing.FakeTopicSubscriber
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.NEW_REGION
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.place
import party.orlyk.outages.testing.scheduleBody
import party.orlyk.outages.testing.sourcesBody
import party.orlyk.outages.testing.unreachableServer
import party.orlyk.outages.testing.version
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class RefreshWorkerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val now = Instant.parse("2026-12-16T12:05:00Z")
    private val clock = MutableClock(now)
    private val today = LocalDate(2026, 12, 16)

    private lateinit var db: OutagesDatabase
    private var workManager: WorkManagerImpl? = null

    @Before
    fun setUp() {
        db = inMemoryDatabase()
    }

    @After
    fun tearDown() {
        db.close()
        // The test WorkManager keeps a database open; an unclosed one makes Robolectric log when it is collected.
        workManager?.closeDatabase()
        WorkManagerImpl.setDelegate(null)
    }

    private fun startWorkManager(configuration: Configuration = Configuration.Builder().build()): WorkManager {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
        workManager = WorkManagerImpl.getInstance(context)
        return WorkManager.getInstance(context)
    }

    private fun topicSync(
        places: PlaceRepository,
        subscriber: FakeTopicSubscriber = FakeTopicSubscriber(),
        pushEnabled: Boolean = false,
    ) = TopicSync(
        places,
        PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("push.preferences_pb") }),
        lazyOf(subscriber),
        PushAvailability { pushEnabled },
        clock,
    )

    private fun sourceList(api: ServerApi) =
        SourceList(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("sources.preferences_pb") }), api)

    /** A server that answers `/v1/sources` with [list] and [listStatus], and any schedule request with today's group 3.1. */
    private fun server(
        list: String,
        listStatus: HttpStatusCode = HttpStatusCode.OK,
    ): ServerApi {
        val schedule = scheduleBody(now - 1.minutes, version(today, LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY))
        val http =
            HttpClient(
                MockEngine { request ->
                    val json = headersOf(HttpHeaders.ContentType, "application/json")
                    if (request.url.encodedPath == "/v1/sources") {
                        respond(list, listStatus, json)
                    } else {
                        respond(schedule, HttpStatusCode.OK, json)
                    }
                },
            )
        return ServerApi(http, "https://server.test", "outages-android/test")
    }

    @Test
    fun aRefreshAlsoRefreshesTheSourceList() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            val api = server(sourcesBody(NEW_REGION))
            val sync = SyncEngine(api, FallbackReaders { null }, store, places, clock)
            val sources = sourceList(api)

            refreshWorker(sync, ChangeDispatcher(emptySet()), topicSync(places), sources = sources).doWork()

            assertEquals(listOf(NEW_REGION), sources.current())
        }

    @Test
    fun aSourceListThatCannotBeReadDoesNotFailRefresh() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            val api = server("down", HttpStatusCode.ServiceUnavailable)
            val sync = SyncEngine(api, FallbackReaders { null }, store, places, clock)
            val sources = sourceList(api)
            val subscriber = FakeTopicSubscriber()
            val topics = topicSync(places, subscriber, pushEnabled = true)

            val result = refreshWorker(sync, ChangeDispatcher(emptySet()), topics, sources = sources).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(HOME_TODAY, store.daysFrom(today).singleOrNull()?.ranges)
            assertEquals(SourceList.BuiltIn, sources.current())
            assertEquals(listOf("loe-3.1"), subscriber.subscribeCalls)
        }

    private fun refreshWorker(
        sync: SyncEngine,
        dispatcher: ChangeDispatcher,
        topicSync: TopicSync,
        input: Data = Data.EMPTY,
        sources: SourceList = sourceList(unreachableServer()),
    ): RefreshWorker =
        TestListenableWorkerBuilder<RefreshWorker>(context, input)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker = RefreshWorker(appContext, workerParameters, sync, dispatcher, sources, topicSync)
                },
            ).build()

    @Test
    fun dispatchesChangesAndSucceeds() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            store.apply(version(today, LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY).groupSchedules())
            val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))
            val republishedAt = LocalDateTime(2026, 12, 16, 14, 20)
            val body = scheduleBody(now - 1.minutes, version(today, republishedAt, "3.1" to moved))
            val http =
                HttpClient(
                    MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) },
                )
            val sync =
                SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), FallbackReaders { null }, store, places, clock)
            val received = mutableListOf<List<AppliedChange>>()
            val dispatcher = ChangeDispatcher(setOf(ChangeListener { received += it }))
            val worker = refreshWorker(sync, dispatcher, topicSync(places))

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, republishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
        }

    @Test
    fun aRequestedSourceIsRefreshedWithoutPlaces() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            val body = scheduleBody(now - 1.minutes, version(today, LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY))
            val http =
                HttpClient(
                    MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) },
                )
            val sync =
                SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), FallbackReaders { null }, store, places, clock)

            refreshWorker(sync, ChangeDispatcher(emptySet()), topicSync(places), workDataOf("sourceId" to "loe")).doWork()

            assertEquals(HOME_TODAY, store.daysFrom(today).singleOrNull()?.ranges)
        }

    @Test
    fun refreshSyncsTheTopicsOfThePlaces() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            val http =
                HttpClient(
                    MockEngine {
                        respond(
                            scheduleBody(now - 1.minutes),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                )
            val sync =
                SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), FallbackReaders { null }, store, places, clock)
            val subscriber = FakeTopicSubscriber()

            val result = refreshWorker(sync, ChangeDispatcher(emptySet()), topicSync(places, subscriber, pushEnabled = true)).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf("loe-3.1"), subscriber.subscribeCalls)
        }

    @Test
    fun topicSyncFailureDoesNotFailRefresh() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            store.apply(version(today, LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY).groupSchedules())
            val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))
            val republishedAt = LocalDateTime(2026, 12, 16, 14, 20)
            val body = scheduleBody(now - 1.minutes, version(today, republishedAt, "3.1" to moved))
            val http =
                HttpClient(
                    MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) },
                )
            val sync =
                SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), FallbackReaders { null }, store, places, clock)
            val received = mutableListOf<List<AppliedChange>>()
            val dispatcher = ChangeDispatcher(setOf(ChangeListener { received += it }))
            val subscriber = FakeTopicSubscriber().apply { failOn = "loe-3.1" }
            val worker = refreshWorker(sync, dispatcher, topicSync(places, subscriber, pushEnabled = true))

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(listOf("loe-3.1"), subscriber.subscribeCalls)
            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, republishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
        }

    @Test
    fun hangingTopicSyncDoesNotHoldTheRefresh() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            val http =
                HttpClient(
                    MockEngine {
                        respond(
                            scheduleBody(now - 1.minutes),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                )
            val sync =
                SyncEngine(ServerApi(http, "https://server.test", "outages-android/test"), FallbackReaders { null }, store, places, clock)
            val subscriber = FakeTopicSubscriber().apply { hangOn = "loe-3.1" }
            val begun = currentTime

            val result = refreshWorker(sync, ChangeDispatcher(emptySet()), topicSync(places, subscriber, pushEnabled = true)).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(30_000, currentTime - begun)
        }

    @Test
    fun stoppedWorkerStillDispatchesTheChangesItStored() =
        runTest {
            val store = ScheduleStore(db, clock)
            val places = PlaceRepository(db, clock)
            db.placeDao().insert(place(1, "Дім", "3.1"))
            store.apply(version(today, LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY).groupSchedules())
            // The server's answer is stale and the server was last fresh 20 minutes ago, so the worker goes on to read LOE.
            store.updateSync("loe") { it.copy(serverFreshAt = now - 20.minutes) }
            val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))
            val republishedAt = LocalDateTime(2026, 12, 16, 14, 20)
            val body = scheduleBody(now - 2.hours, version(today, republishedAt, "3.1" to moved))
            val http =
                HttpClient(
                    MockEngine { respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json")) },
                )
            val loeEntered = CompletableDeferred<Unit>()
            val loeRelease = CompletableDeferred<Unit>()
            val loe =
                object : ScheduleSource {
                    override val info = LoeSource.INFO

                    override suspend fun fetchCurrent(): CurrentResult {
                        loeEntered.complete(Unit)
                        loeRelease.await()
                        return CurrentResult(emptyList(), emptyList())
                    }
                }
            val sync =
                SyncEngine(
                    ServerApi(http, "https://server.test", "outages-android/test"),
                    FallbackReaders { loe },
                    store,
                    places,
                    clock,
                )
            val received = mutableListOf<List<AppliedChange>>()
            val worker = refreshWorker(sync, ChangeDispatcher(setOf(ChangeListener { received += it })), topicSync(places))

            val running = launch(Dispatchers.Default) { worker.doWork() }
            loeEntered.await()
            running.cancel()
            loeRelease.complete(Unit)
            running.join()

            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, republishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
        }

    @Test
    fun periodicIntervalFollowsPush() {
        val workManager = startWorkManager()

        RefreshScheduler(context, PushAvailability { false }).ensurePeriodic()
        val withoutPush = workManager.getWorkInfosForUniqueWork("refresh").get().single()

        assertEquals(TimeUnit.MINUTES.toMillis(15), withoutPush.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, withoutPush.constraints.requiredNetworkType)

        RefreshScheduler(context, PushAvailability { true }).ensurePeriodic()
        val withPush = workManager.getWorkInfosForUniqueWork("refresh").get().single()

        assertEquals(TimeUnit.MINUTES.toMillis(60), withPush.periodicityInfo?.repeatIntervalMillis)
    }

    @Test
    fun refreshNowQueuesOneRequestThatNeedsTheNetwork() {
        val workManager = startWorkManager()
        val scheduler = RefreshScheduler(context, PushAvailability { false })

        scheduler.refreshNow()
        scheduler.refreshNow()

        val queued = workManager.getWorkInfosForUniqueWork("refresh-now").get().single()
        assertEquals(NetworkType.CONNECTED, queued.constraints.requiredNetworkType)
    }

    @Test
    fun refreshSourceTellsTheWorkerWhichSource() {
        val requested = mutableListOf<String?>()
        val recording =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker {
                    requested += workerParameters.inputData.getString(RefreshWorker.SourceId)
                    return object : Worker(appContext, workerParameters) {
                        override fun doWork() = Result.success()
                    }
                }
            }
        val workManager =
            startWorkManager(
                Configuration
                    .Builder()
                    .setWorkerFactory(recording)
                    .setExecutor(SynchronousExecutor())
                    .build(),
            )

        RefreshScheduler(context, PushAvailability { false }).refreshSource("loe")
        val queued = workManager.getWorkInfosForUniqueWork("refresh-source-loe").get().single()
        WorkManagerTestInitHelper.getTestDriver(context)!!.setAllConstraintsMet(queued.id)

        assertEquals(listOf<String?>("loe"), requested)
    }
}
