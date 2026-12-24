@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.push

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.sync.PushAvailability
import party.orlyk.outages.testing.FakeTopicSubscriber
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.inMemoryDatabase
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class TopicSyncTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val start = Instant.parse("2026-12-16T12:05:00Z")
    private val clock = MutableClock(start)
    private val subscriber = FakeTopicSubscriber()

    private lateinit var db: OutagesDatabase
    private lateinit var places: PlaceRepository
    private lateinit var state: DataStore<Preferences>
    private lateinit var workManager: WorkManagerImpl

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        places = PlaceRepository(db, clock)
        state = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("push.preferences_pb") })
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

    private fun topicSync(pushEnabled: Boolean = true) =
        TopicSync(places, state, lazyOf(subscriber), PushAvailability { pushEnabled }, clock)

    private suspend fun addPlace(group: String): Long = places.add("Місце $group", "loe", group, changeAlerts = true, headsUpMinutes = 30)

    private fun topicWork(): List<WorkInfo> = WorkManager.getInstance(context).getWorkInfosForUniqueWork("topics").get()

    private fun worker(topicSync: TopicSync): TopicSyncWorker =
        TestListenableWorkerBuilder<TopicSyncWorker>(context)
            .setWorkerFactory(
                object : WorkerFactory() {
                    override fun createWorker(
                        appContext: Context,
                        workerClassName: String,
                        workerParameters: WorkerParameters,
                    ): ListenableWorker = TopicSyncWorker(appContext, workerParameters, topicSync)
                },
            ).build()

    @Test
    fun subscribesToPlaceGroups() =
        runTest {
            addPlace("3.1")
            addPlace("2.1")
            val topicSync = topicSync()

            topicSync.sync()

            assertEquals(setOf("loe-2.1", "loe-3.1"), subscriber.subscribeCalls.toSet())
            assertEquals(setOf("loe-2.1", "loe-3.1"), topicSync.subscribed())
            assertTrue(subscriber.unsubscribeCalls.isEmpty())
        }

    @Test
    fun unsubscribesRemovedGroup() =
        runTest {
            addPlace("3.1")
            val second = addPlace("2.1")
            val topicSync = topicSync()
            topicSync.sync()

            places.delete(second)
            topicSync.sync()

            assertEquals(listOf("loe-2.1"), subscriber.unsubscribeCalls)
            assertEquals(setOf("loe-3.1"), topicSync.subscribed())
        }

    @Test
    fun sharedGroupStaysSubscribed() =
        runTest {
            addPlace("3.1")
            val second = addPlace("3.1")
            val topicSync = topicSync()
            topicSync.sync()

            places.delete(second)
            topicSync.sync()

            assertTrue(subscriber.unsubscribeCalls.isEmpty())
            assertEquals(setOf("loe-3.1"), topicSync.subscribed())
        }

    @Test
    fun failureRemembersAttemptedTopics() =
        runTest {
            addPlace("3.1")
            val removed = addPlace("2.1")
            val topicSync = topicSync()
            topicSync.sync()
            clock.now = start + 1.hours
            places.delete(removed)
            addPlace("1.1")
            subscriber.failOn = "loe-1.1"

            assertFailsWith<IOException> { topicSync.sync() }

            assertEquals(listOf("loe-3.1", "loe-2.1", "loe-3.1", "loe-1.1"), subscriber.subscribeCalls)
            assertEquals(setOf("loe-3.1", "loe-2.1", "loe-1.1"), topicSync.subscribed())
            assertEquals(start.toEpochMilliseconds(), state.data.first()[longPreferencesKey("last_full_sync_millis")])
            assertEquals(ListenableWorker.Result.retry(), worker(topicSync).doWork())
        }

    @Test
    fun hangingSubscriberTimesOut() =
        runTest {
            addPlace("3.1")
            addPlace("2.1")
            subscriber.hangOn = "loe-2.1"
            val topicSync = topicSync()
            val begun = currentTime

            assertFailsWith<IOException> { topicSync.sync() }

            assertEquals(30_000, currentTime - begun)
            assertEquals(setOf("loe-3.1", "loe-2.1"), topicSync.subscribed())
        }

    @Test
    fun abandonedTopicIsUnsubscribedLater() =
        runTest {
            addPlace("3.1")
            val abandoned = addPlace("2.1")
            val topicSync = topicSync()
            subscriber.failOn = "loe-2.1"
            assertFailsWith<IOException> { topicSync.sync() }
            subscriber.failOn = null
            places.delete(abandoned)

            topicSync.sync()

            assertEquals(listOf("loe-2.1"), subscriber.unsubscribeCalls)
            assertEquals(setOf("loe-3.1"), topicSync.subscribed())
        }

    @Test
    fun dueAfterADay() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync()
            topicSync.sync()

            clock.now = start + 23.hours
            topicSync.syncIfDue()
            assertEquals(listOf("loe-3.1"), subscriber.subscribeCalls)

            clock.now = start + 24.hours
            topicSync.syncIfDue()
            assertEquals(listOf("loe-3.1", "loe-3.1"), subscriber.subscribeCalls)
        }

    @Test
    fun aSyncRecordedWhileTheClockWasAheadDoesNotDelayTheNext() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync()
            clock.now = start + 240.hours
            topicSync.sync()

            clock.now = start
            topicSync.syncIfDue()

            assertEquals(listOf("loe-3.1", "loe-3.1"), subscriber.subscribeCalls)
        }

    @Test
    fun syncIfDueFollowsPlaceChanges() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync()
            topicSync.syncIfDue()
            addPlace("2.1")

            topicSync.syncIfDue()

            assertEquals(setOf("loe-2.1", "loe-3.1"), topicSync.subscribed())
            assertEquals(listOf("loe-3.1", "loe-3.1", "loe-2.1"), subscriber.subscribeCalls)
        }

    @Test
    fun disabledPushDoesNothing() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync(pushEnabled = false)

            topicSync.sync()
            topicSync.syncIfDue()
            TopicSyncListener(topicSync, context, PushAvailability { false }).onChange(emptyList())

            assertTrue(subscriber.subscribeCalls.isEmpty())
            assertTrue(subscriber.unsubscribeCalls.isEmpty())
            assertTrue(topicSync.subscribed().isEmpty())
            assertTrue(topicWork().isEmpty())
        }

    @Test
    fun listenerQueuesTopicWorkWhenPlacesChanged() =
        runTest {
            addPlace("3.1")
            val listener = TopicSyncListener(topicSync(), context, PushAvailability { true })

            listener.onChange(emptyList())
            listener.onChange(emptyList())

            val queued = topicWork().filter { it.state == WorkInfo.State.ENQUEUED }.single()
            assertEquals(NetworkType.CONNECTED, queued.constraints.requiredNetworkType)
        }

    @Test
    fun listenerLeavesTopicsAlone() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync()
            topicSync.sync()

            TopicSyncListener(topicSync, context, PushAvailability { true }).onChange(emptyList())

            assertTrue(topicWork().isEmpty())
        }

    @Test
    fun workerSyncsTopics() =
        runTest {
            addPlace("3.1")
            val topicSync = topicSync()

            assertEquals(ListenableWorker.Result.success(), worker(topicSync).doWork())

            assertEquals(setOf("loe-3.1"), topicSync.subscribed())
        }
}
