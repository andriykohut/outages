package party.orlyk.outages.di

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import party.orlyk.outages.alarm.AlarmKind
import party.orlyk.outages.alarm.HandledAlarms
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.Settings
import party.orlyk.outages.push.TopicSyncListener
import party.orlyk.outages.push.TopicSyncWorker
import party.orlyk.outages.sync.RefreshWorker
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.alarmOf
import party.orlyk.outages.ui.state.MainViewModel
import party.orlyk.outages.ui.state.PlaceCardFactory
import party.orlyk.outages.ui.state.PlaceFlowViewModel
import party.orlyk.outages.ui.state.SettingsViewModel
import party.orlyk.outages.widget.WidgetUpdater
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class AppGraphTest {
    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val graph = createGraphFactory<AppGraph.Factory>().create(application, MutableClock(Instant.parse("2026-12-16T12:05:00Z")))

    @Test
    fun storesAreSingletons() {
        assertSame(graph.scheduleStore, graph.scheduleStore)
        assertSame(graph.placeRepository, graph.placeRepository)
        assertSame(graph.settingsStore, graph.settingsStore)
        assertSame(graph.changeDispatcher, graph.changeDispatcher)
    }

    @Test
    fun databaseOnDiskStoresPlaces() =
        runTest {
            val id = graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

            assertEquals(listOf(id), graph.placeRepository.places().map { it.id })
        }

    @Test
    fun settingsPersistInTheirDataStore() =
        runTest {
            graph.settingsStore.update { it.copy(quietEnd = LocalTime(8, 30)) }

            assertEquals(LocalTime(8, 30), graph.settingsStore.current().quietEnd)
        }

    @Test
    fun dispatchWithoutChangesPostsNothingAndPlansTheAlarms() =
        runTest {
            graph.changeDispatcher.dispatch()

            assertEquals(0, shadowOf(application.getSystemService(NotificationManager::class.java)).size())
            assertNotNull(application.alarmOf(AlarmKind.SUMMARY))
            graph.database.close()
        }

    @Test
    fun theChangeNotifierAlertsThroughTheDispatcher() =
        runTest {
            shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
            val schedule = GroupSchedule("loe", "3.1", LocalDate(2026, 12, 17), LocalDateTime(2026, 12, 16, 14, 0), HOME_TOMORROW)

            graph.changeDispatcher.dispatch(listOf(AppliedChange.Changed(schedule, old = emptyList())))

            assertEquals(1, shadowOf(application.getSystemService(NotificationManager::class.java)).size())
            graph.database.close()
        }

    @Test
    fun everyBuiltInSourceHasAFallbackReader() {
        val http = graph.httpClient
        val readers =
            graph.fallbackReaders(graph.loeSource(http, "agent"), graph.yasnoClient(http, "agent"), http, "agent", Clock.System)

        assertEquals(SourceList.BuiltIn.map { it.id }, SourceList.BuiltIn.map { readers.reader(it.id)?.info?.id })
        assertNull(readers.reader("new-region"))
        assertNull(readers.reader("kharkiv"))
        assertNull(readers.reader("kirovohrad"))
        assertNull(readers.reader("chernihiv"))
        assertNull(readers.reader("dtek-oem"))
        assertNull(readers.reader("dtek-krem"))
        assertNull(readers.reader("vinnytsia"))
    }

    @Test
    fun viewModelFactoryBuildsTheScreenViewModels() {
        val provider = ViewModelProvider(ViewModelStore(), graph.viewModelFactory)

        assertIs<MainViewModel>(provider[MainViewModel::class.java])
        assertIs<PlaceFlowViewModel>(provider[PlaceFlowViewModel::class.java])
        assertIs<SettingsViewModel>(provider[SettingsViewModel::class.java])
    }

    @Test
    fun workerFactoryBuildsRefreshWorker() {
        val worker = TestListenableWorkerBuilder<RefreshWorker>(application).setWorkerFactory(graph.workerFactory).build()

        assertIs<RefreshWorker>(worker)
    }

    @Test
    fun workerFactoryBuildsTopicSyncWorker() {
        val worker = TestListenableWorkerBuilder<TopicSyncWorker>(application).setWorkerFactory(graph.workerFactory).build()

        assertIs<TopicSyncWorker>(worker)
    }

    @Test
    fun alarmSchedulerIsASingletonAndListensForChanges() {
        assertSame(graph.alarmScheduler, graph.alarmScheduler)
        assertTrue(graph.changeListeners.any { it === graph.alarmScheduler })
    }

    @Test
    fun topicSyncIsASingletonAndListensForChanges() {
        assertSame(graph.topicSync, graph.topicSync)
        assertTrue(graph.changeListeners.any { it is TopicSyncListener })
    }

    @Test
    fun widgetUpdaterListensForChanges() {
        assertTrue(graph.changeListeners.any { it is WidgetUpdater })
    }

    @Test
    fun placeCardFactoryIsAnEntryPoint() {
        assertIs<PlaceCardFactory>(graph.placeCardFactory)
    }

    @Test
    fun pushAvailabilityRequiresFirebaseAndPlayServices() {
        assertTrue(isPushAvailable(hasFirebaseApp = true, playServicesResult = ConnectionResult.SUCCESS))
        assertFalse(isPushAvailable(hasFirebaseApp = true, playServicesResult = ConnectionResult.SERVICE_MISSING))
        assertFalse(isPushAvailable(hasFirebaseApp = true, playServicesResult = ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED))
        assertFalse(isPushAvailable(hasFirebaseApp = false, playServicesResult = ConnectionResult.SUCCESS))

        assertFalse(graph.pushAvailability(application).enabled())
    }

    @Test
    @Config(shadows = [FakeGoogleApiAvailability::class])
    fun pushAvailabilityHonoursGooglePlayServicesStatus() {
        val options =
            FirebaseOptions
                .Builder()
                .setApplicationId("1:1234567890:android:abcdef123456")
                .setApiKey("test-api-key")
                .setProjectId("test-project")
                .build()
        val firebaseApp = FirebaseApp.initializeApp(application, options)
        try {
            FakeGoogleApiAvailability.status = ConnectionResult.SERVICE_MISSING
            assertFalse(graph.pushAvailability(application).enabled())

            FakeGoogleApiAvailability.status = ConnectionResult.SUCCESS
            assertTrue(graph.pushAvailability(application).enabled())
        } finally {
            firebaseApp.delete()
        }
    }

    @Test
    fun corruptedDataStoresRecoverToDefaults() =
        runTest {
            for (name in listOf("settings", "alarm_state")) {
                val file = application.preferencesDataStoreFile(name)
                file.parentFile?.mkdirs()
                file.writeBytes(byteArrayOf(0xFF.toByte(), 0x00, 0x7F, 0x42))
            }

            assertEquals(Settings(), graph.settingsStore.current())
            assertEquals(HandledAlarms(null, null, null), graph.alarmState.read(Instant.parse("2026-12-16T12:05:00Z")))
        }
}

@Implements(GoogleApiAvailability::class)
class FakeGoogleApiAvailability {
    @Implementation
    fun isGooglePlayServicesAvailable(context: Context): Int = status

    companion object {
        var status: Int = ConnectionResult.SERVICE_MISSING
    }
}
