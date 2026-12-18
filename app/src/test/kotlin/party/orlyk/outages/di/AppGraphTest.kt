package party.orlyk.outages.di

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.TestListenableWorkerBuilder
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import party.orlyk.outages.sync.RefreshWorker
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.ui.state.MainViewModel
import party.orlyk.outages.ui.state.PlaceFlowViewModel
import party.orlyk.outages.ui.state.SettingsViewModel
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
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
    fun dispatchWithoutListenersIsANoOp() =
        runTest {
            graph.changeDispatcher.dispatch()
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
}
