package party.orlyk.outages.push

import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import com.google.firebase.messaging.RemoteMessage
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.pushPayload
import kotlin.test.assertEquals
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = TestOutagesApp::class)
class OutagesMessagingServiceTest {
    private val app = ApplicationProvider.getApplicationContext<OutagesApp>()
    private val today = LocalDate(2026, 12, 16)
    private val push =
        pushPayload(PushType.PUBLISHED, today, LocalDateTime(2026, 12, 16, 14, 20), HOME_TODAY)
            .toData()
            .let { RemoteMessage.Builder("loe-3.1").setData(it).build() }

    /**
     * The work that the application queued when it started would read the network, so it is cancelled, and the work
     * queued from here on goes to a WorkManager that runs nothing by itself.
     */
    @Before
    fun setUp() {
        val startedByTheApplication = WorkManagerImpl.getInstance(app)
        startedByTheApplication.cancelAllWork().result.get()
        startedByTheApplication.closeDatabase()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.graph = createGraphFactory<AppGraph.Factory>().create(app, MutableClock(Instant.parse("2026-12-16T12:05:00Z")))
    }

    @After
    fun tearDown() {
        app.graph.database.close()
        WorkManagerImpl.getInstance(app).closeDatabase()
        WorkManagerImpl.setDelegate(null)
    }

    private fun refreshRequests(): List<WorkInfo> = WorkManager.getInstance(app).getWorkInfosForUniqueWork("refresh-now").get()

    @Test
    fun storesTheReceivedPush() =
        runTest {
            Robolectric.setupService(OutagesMessagingService::class.java).onMessageReceived(push)

            assertEquals(
                HOME_TODAY,
                app.graph.database
                    .groupDayDao()
                    .find("loe", today, "3.1")
                    ?.ranges,
            )
            assertEquals(emptyList(), refreshRequests())
        }

    @Test
    fun aPushThatCannotBeAppliedRequestsARefresh() =
        runTest {
            app.graph.database.close()

            Robolectric.setupService(OutagesMessagingService::class.java).onMessageReceived(push)

            assertEquals(WorkInfo.State.ENQUEUED, refreshRequests().single().state)
        }
}
