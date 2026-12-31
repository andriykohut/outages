@file:OptIn(ExperimentalCoroutinesApi::class)

package party.orlyk.outages.ui.state

import android.app.Application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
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
import org.robolectric.annotation.Config
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeDispatcher
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.LanguageStore
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.sync.PushAvailability
import party.orlyk.outages.sync.RefreshScheduler
import party.orlyk.outages.sync.ServerApi
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MainDispatcherRule
import party.orlyk.outages.testing.NEW_REGION
import party.orlyk.outages.testing.SchedulerClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.changeLanguage
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.place
import party.orlyk.outages.testing.sourcesBody
import party.orlyk.outages.testing.version
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class PlaceFlowViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private var serverSources = sourcesBody()
    private val sources by lazy {
        val engine =
            MockEngine(
                MockEngineConfig().apply {
                    // On the test's dispatcher, so that virtual time does not run on while the answer is on its way.
                    dispatcher = main.dispatcher
                    addHandler { respond(serverSources) }
                },
            )
        SourceList(
            PreferenceDataStoreFactory.create(
                scope = CoroutineScope(main.dispatcher),
                produceFile = { tmp.newFile("sources.preferences_pb") },
            ),
            ServerApi(HttpClient(engine), "https://server.test", "outages-android/test"),
        )
    }

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val res = context.resources
    private val clock = SchedulerClock(main.scheduler, Instant.parse("2026-12-16T12:05:00Z"))
    private val received = mutableListOf<List<AppliedChange>>()

    private lateinit var db: OutagesDatabase
    private lateinit var places: PlaceRepository
    private lateinit var store: ScheduleStore
    private lateinit var workManager: WorkManagerImpl

    @Before
    fun setUp() {
        db = inMemoryDatabase(main.dispatcher)
        places = PlaceRepository(db, clock)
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

    /** A view model whose state is being collected, so that its state flow runs. */
    private fun TestScope.viewModel(listener: ChangeListener = ChangeListener { received += it }): PlaceFlowViewModel {
        val viewModel =
            PlaceFlowViewModel(
                places,
                store,
                ChangeDispatcher(setOf(listener)),
                RefreshScheduler(context, PushAvailability { false }),
                PlaceCardFactory(res),
                sources,
                LanguageStore(context),
                res,
                clock,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.newPlace(listener: ChangeListener = ChangeListener { received += it }): PlaceFlowViewModel {
        val viewModel = viewModel(listener)
        viewModel.startNew()
        runCurrent()
        return viewModel
    }

    @Test
    fun textsFollowAChangeOfTheLanguage() =
        runTest {
            val viewModel = newPlace()
            assertEquals("30 хв", viewModel.state.value.headsUpText)

            context.changeLanguage("en")
            runCurrent()

            assertEquals("30 min", viewModel.state.value.headsUpText)
        }

    @Test
    fun newDraftDefaults() =
        runTest {
            val viewModel = newPlace()

            val state = viewModel.state.value
            assertEquals(
                PlaceDraft(null, "Дім", null, null, changeAlerts = true, headsUpMinutes = 30, powerBackAlerts = false, countdown = false),
                state.draft,
            )
            assertEquals("30 хв", state.headsUpText)
            assertTrue(state.isNew)
            assertFalse(state.canSave)
        }

    /** A draft that is null and not loading tells the editor that its place is gone. */
    @Test
    fun loadsUntilTheStoredDaysAreRead() =
        runTest {
            val viewModel = viewModel()

            assertTrue(viewModel.state.value.loading)
            runCurrent()
            assertFalse(viewModel.state.value.loading)
        }

    @Test
    fun regionsFollowTheList() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            runCurrent()
            assertEquals(
                listOf(
                    "volyn",
                    "dtek-dnem",
                    "cek",
                    "zakarpattia",
                    "zaporizhzhia",
                    "prykarpattia",
                    "dtek-kem",
                    "loe",
                    "mykolaiv",
                    "poltava",
                    "rivne",
                    "sumy",
                    "ternopil",
                    "ternopil-south",
                    "khmelnytskyi",
                    "cherkasy",
                    "chernivtsi",
                ),
                viewModel.state.value.regions
                    .map { it.sourceId },
            )

            val renumbered = LoeSource.INFO.copy(groups = listOf("1.1", "1.2"))
            serverSources = sourcesBody(*(SourceList.BuiltIn.drop(1) + renumbered + NEW_REGION).toTypedArray())
            sources.refresh()
            runCurrent()

            val state = viewModel.state.value
            assertEquals(
                listOf(
                    "volyn",
                    "dtek-dnem",
                    "cek",
                    "zakarpattia",
                    "zaporizhzhia",
                    "prykarpattia",
                    "dtek-kem",
                    "loe",
                    "mykolaiv",
                    "new-region",
                    "poltava",
                    "rivne",
                    "sumy",
                    "ternopil",
                    "ternopil-south",
                    "khmelnytskyi",
                    "cherkasy",
                    "chernivtsi",
                ),
                state.regions.map { it.sourceId },
            )
            assertEquals(
                RegionOption("new-region", "Нова область", "Оператор"),
                state.regions.single { it.sourceId == "new-region" },
            )
            assertEquals(listOf("1.1", "1.2"), state.groups)
        }

    @Test
    fun regionsAreInUkrainianAlphabeticalOrder() =
        runTest {
            fun source(
                region: String,
                name: String,
            ) = NEW_REGION.copy(id = "$region/$name", region = region, name = name)
            serverSources =
                sourcesBody(
                    source("Львівська область", "Львівобленерго"),
                    source("Київ", "ДТЕК Київські електромережі"),
                    source("Івано-Франківська область", "Прикарпаттяобленерго"),
                    source("Дніпропетровська область", "ЦЕК"),
                    source("Дніпропетровська область", "ДТЕК Дніпровські електромережі"),
                )
            sources.refresh()
            val viewModel = viewModel()
            runCurrent()

            assertEquals(
                listOf(
                    "Дніпропетровська область" to "ДТЕК Дніпровські електромережі",
                    "Дніпропетровська область" to "ЦЕК",
                    "Івано-Франківська область" to "Прикарпаттяобленерго",
                    "Київ" to "ДТЕК Київські електромережі",
                    "Львівська область" to "Львівобленерго",
                ),
                viewModel.state.value.regions
                    .map { it.region to it.sourceName },
            )
        }

    @Test
    fun aPlaceOfASourceOutsideTheListIsNamedByItsId() =
        runTest {
            val id = db.placeDao().insert(place(0, "Дім", "3.1", sourceId = "gone"))
            val viewModel = viewModel()

            viewModel.startEdit(id)
            runCurrent()

            assertEquals("3.1 · gone", viewModel.state.value.groupLine)
        }

    @Test
    fun choosingARegionRequestsItsSchedule() =
        runTest {
            val viewModel = newPlace()

            viewModel.chooseRegion("loe")

            val queued =
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWork("refresh-source-loe")
                    .get()
                    .single()
            assertEquals(WorkInfo.State.ENQUEUED, queued.state)
        }

    @Test
    fun secondPlaceName() =
        runTest {
            db.placeDao().insert(place(1, "Дім", "3.1"))

            val viewModel = newPlace()

            assertEquals(
                "Місце 2",
                viewModel.state.value.draft
                    ?.name,
            )
        }

    @Test
    fun saveNewInsertsAndDispatchesOnce() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")

            val id = viewModel.save()

            assertEquals(listOf(place(id, "Дім", "3.1", createdAt = clock.now()).copy(position = 1)), places.places())
            assertEquals(1, received.size)
        }

    @Test
    fun saveRequestsRefresh() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")

            viewModel.save()

            val queued =
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWork("refresh-now")
                    .get()
                    .single()
            assertEquals(WorkInfo.State.ENQUEUED, queued.state)
        }

    @Test
    fun doubleSaveInsertsOnePlace() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")

            val ids = listOf(async { viewModel.save() }, async { viewModel.save() }).awaitAll()
            runCurrent()

            assertEquals(listOf(places.places().single().id), ids.distinct())
            assertEquals(
                ids.first(),
                viewModel.state.value.draft
                    ?.placeId,
            )
            assertFalse(viewModel.state.value.isNew)
            assertEquals(1, received.size)
            assertEquals(
                WorkInfo.State.ENQUEUED,
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWork("refresh-now")
                    .get()
                    .single()
                    .state,
            )
        }

    @Test
    fun cancelledSaveStillDispatchesAndRefreshes() =
        runTest {
            val listenerReached = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val viewModel =
                newPlace(
                    ChangeListener {
                        listenerReached.complete(Unit)
                        release.await()
                        received += it
                    },
                )
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")
            val saving = launch { viewModel.save() }
            listenerReached.await()

            saving.cancel()
            release.complete(Unit)
            runCurrent()

            assertEquals(1, places.places().size)
            assertEquals(
                places.places().single().id,
                viewModel.state.value.draft
                    ?.placeId,
            )
            assertEquals(1, received.size)
            assertEquals(
                WorkInfo.State.ENQUEUED,
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWork("refresh-now")
                    .get()
                    .single()
                    .state,
            )
        }

    @Test
    fun editUpdatesSamePlace() =
        runTest {
            val original = place(0, "Дім", "3.1", createdAt = Instant.parse("2026-12-01T10:00:00Z"))
            val id = db.placeDao().insert(original)
            val viewModel = viewModel()
            viewModel.startEdit(id)
            runCurrent()
            assertEquals(
                PlaceDraft(id, "Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30, powerBackAlerts = false, countdown = false),
                viewModel.state.value.draft,
            )
            assertFalse(viewModel.state.value.isNew)

            viewModel.setName("Квартира")
            assertEquals(id, viewModel.save())

            assertEquals(listOf(original.copy(id = id, name = "Квартира")), places.places())
        }

    @Test
    fun powerBackAlertsAreSavedAndLoadedBack() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")
            viewModel.setPowerBackAlerts(true)
            val id = viewModel.save()
            assertEquals(true, places.place(id)?.powerBackAlerts)

            val editor = viewModel()
            editor.startEdit(id)
            runCurrent()
            assertEquals(
                true,
                editor.state.value.draft
                    ?.powerBackAlerts,
            )
            editor.setPowerBackAlerts(false)
            editor.save()

            assertEquals(false, places.place(id)?.powerBackAlerts)
        }

    @Test
    fun countdownIsSavedAndLoadedBack() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")
            viewModel.setCountdown(true)
            val id = viewModel.save()
            assertEquals(true, places.place(id)?.countdown)

            val editor = viewModel()
            editor.startEdit(id)
            runCurrent()
            assertEquals(
                true,
                editor.state.value.draft
                    ?.countdown,
            )
            editor.setCountdown(false)
            editor.save()

            assertEquals(false, places.place(id)?.countdown)
        }

    @Test
    fun blankNameCannotSave() =
        runTest {
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("3.1")
            runCurrent()
            assertTrue(viewModel.state.value.canSave)

            viewModel.setName("  ")
            runCurrent()
            assertFalse(viewModel.state.value.canSave)

            viewModel.setName(" Дім ")
            runCurrent()
            assertTrue(viewModel.state.value.canSave)

            viewModel.setName("а".repeat(41))
            runCurrent()
            assertFalse(viewModel.state.value.canSave)

            viewModel.setName("а".repeat(40))
            runCurrent()
            assertTrue(viewModel.state.value.canSave)
        }

    @Test
    fun leadClampsAtEnds() =
        runTest {
            val viewModel = newPlace()

            viewModel.increaseLead()
            runCurrent()
            assertEquals(
                45,
                viewModel.state.value.draft
                    ?.headsUpMinutes,
            )

            repeat(10) { viewModel.decreaseLead() }
            runCurrent()
            assertEquals(
                5,
                viewModel.state.value.draft
                    ?.headsUpMinutes,
            )
            assertEquals("5 хв", viewModel.state.value.headsUpText)
            assertFalse(viewModel.state.value.canDecrease)
            assertTrue(viewModel.state.value.canIncrease)

            repeat(10) { viewModel.increaseLead() }
            runCurrent()
            assertEquals(
                120,
                viewModel.state.value.draft
                    ?.headsUpMinutes,
            )
            assertEquals("120 хв", viewModel.state.value.headsUpText)
            assertTrue(viewModel.state.value.canDecrease)
            assertFalse(viewModel.state.value.canIncrease)
        }

    @Test
    fun groupPreviewIsTodayForGroup() =
        runTest {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            store.apply(version(LocalDate(2026, 12, 16), published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY).groupSchedules())
            val viewModel = newPlace()
            assertNull(viewModel.state.value.groupPreview)

            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("2.1")
            runCurrent()

            val state = viewModel.state.value
            assertEquals(WORK_TODAY, state.groupPreview?.ranges)
            assertEquals("14:05", state.groupPreview?.nowLabel)
            assertEquals(LoeScheduleParser.GROUPS, state.groups)
            assertEquals("Львівська область · Львівобленерго", state.regionLine)
            assertEquals("2.1 · Львівобленерго", state.groupLine)

            viewModel.chooseGroup("1.1")
            runCurrent()

            assertNull(
                viewModel.state.value.groupPreview
                    ?.ranges,
            )
            assertEquals(
                "Графік на сьогодні ще не отримано",
                viewModel.state.value.groupPreview
                    ?.text,
            )
        }

    @Test
    fun previewHasPossibleOutagesOnlyOfASourceThatAnnouncesLate() =
        runTest {
            serverSources = sourcesBody(*(SourceList.BuiltIn + KhersonSource.INFO).toTypedArray())
            sources.refresh()
            for (sourceId in listOf("loe", "kherson")) {
                val day = version(LocalDate(2026, 12, 16), LocalDateTime(2026, 12, 16, 8, 0), "2.1" to emptyList(), sourceId = sourceId)
                store.apply(day.copy(possible = mapOf("2.1" to HOME_TODAY)).groupSchedules())
            }
            val viewModel = newPlace()
            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("2.1")
            runCurrent()
            assertEquals(
                "без відключень" to emptyList<TimeRange>(),
                viewModel.state.value.groupPreview
                    ?.run { text to possible },
            )

            viewModel.chooseRegion("kherson")
            viewModel.chooseGroup("2.1")
            runCurrent()
            assertEquals(
                "відключень не оголошено" to HOME_TODAY,
                viewModel.state.value.groupPreview
                    ?.run { text to possible },
            )
        }

    @Test
    fun previewOfAGroupUnderEmergency() =
        runTest {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            store.apply(version(LocalDate(2026, 12, 16), published, emergency = setOf("2.1")).groupSchedules())
            val viewModel = newPlace()

            viewModel.chooseRegion("loe")
            viewModel.chooseGroup("2.1")
            runCurrent()

            val preview = checkNotNull(viewModel.state.value.groupPreview)
            assertNull(preview.ranges)
            assertEquals("Екстрені відключення: графік не діє", preview.text)
        }

    @Test
    fun deleteDispatches() =
        runTest {
            val id = db.placeDao().insert(place(0, "Дім", "3.1"))
            val viewModel = viewModel()
            viewModel.startEdit(id)
            runCurrent()

            viewModel.delete()
            runCurrent()

            assertEquals(emptyList(), places.places())
            assertNull(viewModel.state.value.draft)
            assertEquals(1, received.size)
        }

    @Test
    fun cancelledDeleteStillCompletesAndDispatches() =
        runTest {
            val id = db.placeDao().insert(place(0, "Дім", "3.1"))
            val listenerReached = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val viewModel =
                viewModel(
                    ChangeListener {
                        listenerReached.complete(Unit)
                        release.await()
                        received += it
                    },
                )
            viewModel.startEdit(id)
            runCurrent()

            val deleting = launch { viewModel.delete() }
            listenerReached.await()

            deleting.cancel()
            release.complete(Unit)
            runCurrent()

            assertEquals(emptyList(), places.places())
            assertNull(viewModel.state.value.draft)
            assertEquals(1, received.size)
        }

    @Test
    fun saveOnDeletedPlaceIsANoOp() =
        runTest {
            val id = db.placeDao().insert(place(0, "Дім", "3.1"))
            val viewModel = viewModel()
            viewModel.startEdit(id)
            runCurrent()
            places.delete(id)
            viewModel.setName("Квартира")

            assertEquals(id, viewModel.save())

            assertEquals(emptyList(), places.places())
            assertEquals(0, received.size)
        }
}
