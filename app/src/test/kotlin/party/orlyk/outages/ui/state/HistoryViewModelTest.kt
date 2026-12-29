@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.ui.state

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HistoryDay
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.sync.ServerApi
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MainDispatcherRule
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.changeLanguage
import party.orlyk.outages.testing.inMemoryDatabase
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class HistoryViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val db = inMemoryDatabase(main.dispatcher)
    private val places = PlaceRepository(db, clock)
    private val paths = mutableListOf<String>()
    private val states = mutableListOf<HistoryUiState>()
    private var serverIsUp = true

    private val history =
        HistoryResponse(
            "loe",
            "3.1",
            LocalDate(2026, 12, 16),
            listOf(HistoryDay(LocalDate(2026, 12, 16), HOME_TODAY)),
            versions = emptyList(),
        )

    private val api =
        ServerApi(
            HttpClient(
                MockEngine(
                    MockEngineConfig().apply {
                        dispatcher = main.dispatcher
                        addHandler { request ->
                            paths += request.url.encodedPath
                            if (!serverIsUp) throw IOException("unreachable")
                            respond(ApiJson.json.encodeToString(history))
                        }
                    },
                ),
            ),
            "https://server.test",
            "outages-android/test",
        )

    @After
    fun close() = db.close()

    /** A view model whose states are collected into [states]. */
    private fun TestScope.viewModel(): HistoryViewModel {
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope, produceFile = { tmp.newFile("sources.preferences_pb") })
        val viewModel = HistoryViewModel(places, SourceList(store, api), api, LanguageStore(app), app.resources, clock)
        backgroundScope.launch { viewModel.state.collect { states += it } }
        return viewModel
    }

    private suspend fun home() = places.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)

    /** Waits for the server's answer, whose body Ktor reads outside the test's virtual time. */
    private suspend fun HistoryViewModel.loaded(): HistoryView =
        assertIs<HistoryUiState.Loaded>(
            state.first {
                it is HistoryUiState.Loaded
            },
        ).view

    @Test
    fun loadsTheHistoryOfThePlacesSource() =
        runTest {
            val viewModel = viewModel()

            viewModel.load(home())
            val view = viewModel.loaded()

            assertEquals(listOf("/v1/sources/loe/groups/3.1/history"), paths)
            assertEquals("7 год", view.stats?.headline)
            assertEquals("Сьогодні, 16 грудня", view.changes.title)
        }

    @Test
    fun failsWithoutAServerAndRecovers() =
        runTest {
            val viewModel = viewModel()
            val home = home()
            serverIsUp = false
            viewModel.load(home)
            runCurrent()
            assertEquals(HistoryUiState.Failed, viewModel.state.value)
            states.clear()

            serverIsUp = true
            viewModel.load(home)
            val view = viewModel.loaded()

            assertEquals(HistoryUiState.Loading, states.first())
            assertEquals("7 год", view.stats?.headline)
        }

    @Test
    fun keepsWhatItShowsWhenAReloadFails() =
        runTest {
            val viewModel = viewModel()
            val home = home()
            viewModel.load(home)
            val shown = viewModel.loaded()
            runCurrent()
            states.clear()

            serverIsUp = false
            viewModel.load(home)
            runCurrent()

            assertEquals(2, paths.size)
            assertEquals(HistoryUiState.Loaded(shown), viewModel.state.value)
            assertEquals(emptyList(), states)
        }

    @Test
    fun whatItKeepsIsNotCalledTodayOnTheNextDay() =
        runTest {
            val viewModel = viewModel()
            viewModel.load(home())
            assertEquals("Сьогодні, 16 грудня", viewModel.loaded().changes.title)

            clock.now += 1.days
            advanceTimeBy(1.minutes)
            runCurrent()

            assertEquals("16 грудня", viewModel.loaded().changes.title)
        }

    @Test
    fun textsFollowAChangeOfTheLanguage() =
        runTest {
            val viewModel = viewModel()
            viewModel.load(home())
            viewModel.loaded()

            app.changeLanguage("en")
            runCurrent()

            assertEquals("7 h", viewModel.loaded().stats?.headline)
        }
}
