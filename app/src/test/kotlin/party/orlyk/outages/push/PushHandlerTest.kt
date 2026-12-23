package party.orlyk.outages.push

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.sync.PushAvailability
import party.orlyk.outages.sync.RefreshScheduler
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.NEW_REGION
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.pushPayload
import party.orlyk.outages.testing.sourcesBody
import party.orlyk.outages.testing.unreachableServer
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class PushHandlerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sourceStore by lazy {
        PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("sources.preferences_pb") })
    }
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val today = LocalDate(2026, 12, 16)
    private val tomorrow = today.plus(1, DateTimeUnit.DAY)
    private val firstPublishedAt = LocalDateTime(2026, 12, 15, 21, 32)
    private val movedPublishedAt = LocalDateTime(2026, 12, 16, 14, 20)
    private val moved = listOf(TimeRange(360, 570), TimeRange(1020, 1230))
    private val received = mutableListOf<List<AppliedChange>>()

    private lateinit var db: OutagesDatabase
    private lateinit var store: ScheduleStore
    private lateinit var workManager: WorkManagerImpl

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        store = ScheduleStore(db, clock)
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        workManager = WorkManagerImpl.getInstance(context)
    }

    @After
    fun tearDown() {
        db.close()
        // The test WorkManager keeps a database open; an unclosed one makes Robolectric log when it is collected.
        workManager.closeDatabase()
        WorkManagerImpl.setDelegate(null)
    }

    private fun handler(listener: ChangeListener = ChangeListener { received += it }) =
        PushHandler(
            store,
            ChangeDispatcher(setOf(listener)),
            RefreshScheduler(context, PushAvailability { false }),
            SourceList(sourceStore, unreachableServer()),
        )

    private suspend fun storeHomeToday() {
        store.apply(version(today, firstPublishedAt, "3.1" to HOME_TODAY).groupSchedules())
    }

    private fun changedToday() = pushPayload(PushType.SCHEDULE_CHANGED, today, movedPublishedAt, moved, previous = HOME_TODAY).toData()

    private fun refreshRequests(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork("refresh-now").get()

    private suspend fun storedRanges(date: LocalDate) = db.groupDayDao().find("loe", date, "3.1")?.ranges

    @Test
    fun appliesPayloadAndDispatches() =
        runTest {
            storeHomeToday()

            handler().handle(changedToday())

            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, movedPublishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
            assertEquals(moved, storedRanges(today))
        }

    @Test
    fun publishedPayloadStoresDay() =
        runTest {
            storeHomeToday()
            val publishedAt = LocalDateTime(2026, 12, 16, 17, 0)

            handler().handle(pushPayload(PushType.PUBLISHED, tomorrow, publishedAt, HOME_TOMORROW).toData())

            val change =
                AppliedChange.FirstPublished(
                    GroupSchedule("loe", "3.1", tomorrow, publishedAt, HOME_TOMORROW),
                )
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
            assertEquals(HOME_TOMORROW, storedRanges(tomorrow))
        }

    @Test
    fun duplicatePushNotifiesOnce() =
        runTest {
            storeHomeToday()
            val handler = handler()

            handler.handle(changedToday())
            handler.handle(changedToday())

            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, movedPublishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf(change), received.flatten())
        }

    @Test
    fun stalePushAfterNewerIgnored() =
        runTest {
            storeHomeToday()
            val handler = handler()
            handler.handle(changedToday())
            received.clear()

            handler.handle(pushPayload(PushType.SCHEDULE_CHANGED, today, firstPublishedAt, HOME_TODAY, previous = moved).toData())

            assertEquals(listOf<List<AppliedChange>>(emptyList()), received)
            assertEquals(moved, storedRanges(today))
        }

    @Test
    fun malformedPayloadRequestsRefresh() =
        runTest {
            handler().handle(mapOf("payload" to "{bad"))

            assertEquals(WorkInfo.State.ENQUEUED, refreshRequests().single().state)
            assertTrue(received.isEmpty())
        }

    @Test
    fun unknownTypeRequestsRefresh() =
        runTest {
            val data = changedToday().mapValues { it.value.replace("SCHEDULE_CHANGED", "SOMETHING_NEW") }

            handler().handle(data)

            assertEquals(WorkInfo.State.ENQUEUED, refreshRequests().single().state)
            assertTrue(received.isEmpty())
        }

    @Test
    fun unknownSourceIgnored() =
        runTest {
            handler().handle(pushPayload(PushType.PUBLISHED, today, movedPublishedAt, moved, sourceId = "dtek").toData())

            assertNull(db.groupDayDao().find("dtek", today, "3.1"))
            assertTrue(received.isEmpty())
            assertTrue(refreshRequests().isEmpty())
        }

    @Test
    fun appliesAPushForARegionFromTheServersList() =
        runTest {
            sourceStore.edit { it[stringPreferencesKey("sources")] = sourcesBody(NEW_REGION) }
            val payload = pushPayload(PushType.PUBLISHED, today, movedPublishedAt, moved, group = "1.1", sourceId = "new-region")

            handler().handle(payload.toData())

            assertEquals(moved, db.groupDayDao().find("new-region", today, "1.1")?.ranges)
        }

    @Test
    fun cancelledHandlerStillDispatchesTheChangeItStored() =
        runTest {
            storeHomeToday()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val handler =
                handler(
                    ChangeListener { changes ->
                        entered.complete(Unit)
                        release.await()
                        received += changes
                    },
                )

            val running = launch(Dispatchers.Default) { handler.handle(changedToday()) }
            entered.await()
            running.cancel()
            release.complete(Unit)
            running.join()

            val change = AppliedChange.Changed(GroupSchedule("loe", "3.1", today, movedPublishedAt, moved), old = HOME_TODAY)
            assertEquals(listOf<List<AppliedChange>>(listOf(change)), received)
        }
}
