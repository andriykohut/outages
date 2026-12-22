package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.inMemoryDatabase
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class ChangeNotifierTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val today = LocalDate(2026, 12, 16)
    private val tomorrow = today.plus(1, DateTimeUnit.DAY)
    private val yesterday = today.minus(1, DateTimeUnit.DAY)
    private val published = LocalDateTime(2026, 12, 16, 14, 0)
    private val manager = application.getSystemService(NotificationManager::class.java)

    private lateinit var db: OutagesDatabase
    private lateinit var places: PlaceRepository
    private lateinit var changeNotifier: ChangeNotifier

    @Before
    fun setUp() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = inMemoryDatabase()
        places = PlaceRepository(db, clock)
        val settings = SettingsStore(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))
        val notifier = Notifier(application, settings, clock, DeviceZone { Kyiv.zone }, application.resources)
        changeNotifier = ChangeNotifier(places, notifier, clock)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun schedule(
        date: LocalDate,
        ranges: List<TimeRange>,
        group: String = "3.1",
    ) = GroupSchedule("loe", group, date, published, ranges)

    private fun changed(
        date: LocalDate,
        old: List<TimeRange>,
        new: List<TimeRange>,
        group: String = "3.1",
    ): AppliedChange = AppliedChange.Changed(schedule(date, new, group), old)

    private fun firstPublished(
        date: LocalDate,
        ranges: List<TimeRange>,
    ): AppliedChange = AppliedChange.FirstPublished(schedule(date, ranges))

    /** Saves a place that the user added at [addedAt], by default the day before the schedules of these tests were published. */
    private suspend fun addPlace(
        name: String = "Дім",
        group: String = "3.1",
        changeAlerts: Boolean = true,
        addedAt: Instant = Instant.parse("2026-12-15T12:05:00Z"),
    ) {
        val now = clock.now
        clock.now = addedAt
        places.add(name, "loe", group, changeAlerts, headsUpMinutes = 30)
        clock.now = now
    }

    private val posted: List<Notification> get() = shadowOf(manager).allNotifications

    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)

    private fun Notification.text() = extras.getString(Notification.EXTRA_TEXT)

    @Test
    fun laterTodayChangeNotifies() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(today, HOME_TODAY, listOf(TimeRange(360, 570), TimeRange(1020, 1230)))))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік змінився", n.title())
            assertEquals("16:30–20:00 → 17:00–20:30", n.text())
            assertEquals(Channels.CHANGES, n.channelId)
        }

    @Test
    fun pastPartOnlyChangeIsSilent() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(today, HOME_TODAY, listOf(TimeRange(360, 600), TimeRange(990, 1200)))))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun todayChangeIgnoresAlreadyEndedRanges() =
        runTest {
            addPlace()
            val morning = TimeRange(360, 570)
            val afternoon = TimeRange(990, 1200)
            val evening = TimeRange(1260, 1380)

            // Morning 06:00–09:30 has already ended by 14:05; dropping it alongside adding 21:00–23:00 must report an addition, not a move.
            changeNotifier.onChange(listOf(changed(today, listOf(morning, afternoon), listOf(afternoon, evening))))
            assertEquals("додано 21:00–23:00", posted.single().text())

            manager.cancelAll()
            changeNotifier.onChange(listOf(changed(today, listOf(morning), listOf(evening))))
            assertEquals("без відключень → 21:00–23:00", posted.single().text())
        }

    @Test
    fun todayChangeKeepsInProgressOutageUnclipped() =
        runTest {
            addPlace()
            val morning = TimeRange(360, 570)

            changeNotifier.onChange(
                listOf(
                    changed(
                        today,
                        listOf(morning, TimeRange(780, 900)),
                        listOf(TimeRange(780, 960)),
                    ),
                ),
            )

            val n = posted.single()
            assertEquals("13:00–15:00 → 13:00–16:00", n.text())
        }

    @Test
    fun tomorrowChangeNotifies() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420), TimeRange(870, 1080)))))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік змінився", n.title())
            assertEquals("14:00–17:30 → 14:30–18:00", n.text())
        }

    @Test
    fun pastDateNeverNotifies() =
        runTest {
            addPlace()

            changeNotifier.onChange(
                listOf(
                    changed(yesterday, HOME_TODAY, listOf(TimeRange(360, 570))),
                    firstPublished(yesterday, HOME_TODAY),
                ),
            )

            assertEquals(emptyList(), posted)
        }

    @Test
    fun switchOffSuppresses() =
        runTest {
            addPlace(changeAlerts = false)

            changeNotifier.onChange(
                listOf(
                    changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420))),
                    firstPublished(tomorrow, HOME_TOMORROW),
                ),
            )

            assertEquals(emptyList(), posted)
        }

    @Test
    fun otherGroupNeverNotifies() =
        runTest {
            addPlace(group = "3.1")

            changeNotifier.onChange(
                listOf(
                    changed(tomorrow, WORK_TODAY, listOf(TimeRange(570, 700)), group = "2.1"),
                    AppliedChange.FirstPublished(schedule(tomorrow, WORK_TODAY, group = "2.1")),
                ),
            )

            assertEquals(emptyList(), posted)
        }

    @Test
    fun twoPlacesSameGroupNotifyEach() =
        runTest {
            addPlace("Дім")
            addPlace("Мама")

            changeNotifier.onChange(listOf(changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420)))))

            assertEquals(2, posted.size)
            assertEquals(setOf("Дім · 3.1: графік змінився", "Мама · 3.1: графік змінився"), posted.map { it.title() }.toSet())
            assertEquals(
                2,
                manager.activeNotifications
                    .map { it.id }
                    .toSet()
                    .size,
            )
        }

    @Test
    fun newerChangeForTheSamePlaceAndDateReplacesTheEarlierOne() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420)))))
            changeNotifier.onChange(listOf(changed(tomorrow, listOf(TimeRange(210, 420)), listOf(TimeRange(240, 420)))))

            val n = posted.single()
            assertEquals("03:30–07:00 → 04:00–07:00", n.text())
        }

    @Test
    fun tomorrowPublished() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(firstPublished(tomorrow, HOME_TOMORROW)))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік на завтра", n.title())
            assertEquals("03:30–07:00, 14:00–17:30", n.text())
            assertEquals(Channels.PUBLISHED, n.channelId)
        }

    @Test
    fun todayPublished() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(firstPublished(today, HOME_TODAY)))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік на сьогодні", n.title())
            assertEquals("06:00–09:30, 16:30–20:00", n.text())
            assertEquals(Channels.PUBLISHED, n.channelId)
        }

    @Test
    fun scheduleOlderThanThePlaceIsNotAnnounced() =
        runTest {
            addPlace(addedAt = Instant.parse("2026-12-16T12:01:00Z"))

            changeNotifier.onChange(ScheduleStore(db, clock).apply(listOf(schedule(today, HOME_TODAY))))
            changeNotifier.onChange(ScheduleStore(db, clock).apply(listOf(schedule(tomorrow, HOME_TOMORROW))))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun aPlaceAddedWhileTheClockWasAheadStillGetsNewSchedules() =
        runTest {
            addPlace(addedAt = Instant.parse("2027-01-16T12:05:00Z"))

            changeNotifier.onChange(listOf(firstPublished(tomorrow, HOME_TOMORROW)))

            assertEquals(1, posted.size)
        }

    @Test
    fun firstScheduleAfterDaysWithoutOneIsAnnounced() =
        runTest {
            addPlace()

            changeNotifier.onChange(ScheduleStore(db, clock).apply(listOf(schedule(tomorrow, HOME_TOMORROW))))

            assertEquals("Дім · 3.1: графік на завтра", posted.single().title())
        }

    @Test
    fun todayAndTomorrowThatArriveTogetherAreBothAnnounced() =
        runTest {
            addPlace()

            changeNotifier.onChange(ScheduleStore(db, clock).apply(listOf(schedule(today, HOME_TODAY), schedule(tomorrow, HOME_TOMORROW))))

            assertEquals(
                setOf("Дім · 3.1: графік на сьогодні", "Дім · 3.1: графік на завтра"),
                posted.map { it.title() }.toSet(),
            )
        }

    @Test
    fun quietHoursPostSilently() =
        runTest {
            addPlace()
            val change = listOf(changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420))))

            clock.now = Instant.parse("2026-12-16T21:30:00Z")
            changeNotifier.onChange(change)
            val quiet = posted.single()

            assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, NotificationCompat.getGroupAlertBehavior(quiet))
            assertFalse(NotificationCompat.isGroupSummary(quiet))

            manager.cancelAll()
            clock.now = Instant.parse("2026-12-16T12:05:00Z")
            changeNotifier.onChange(change)

            assertEquals(NotificationCompat.GROUP_ALERT_ALL, NotificationCompat.getGroupAlertBehavior(posted.single()))
        }

    @Test
    fun noChangesPostNothing() =
        runTest {
            addPlace()

            changeNotifier.onChange(emptyList())

            assertEquals(emptyList(), posted)
        }

    @Test
    fun futurePartClipsTheOngoingRangeAndDropsThePast() {
        val ranges = listOf(TimeRange(360, 570), TimeRange(780, 900), TimeRange(990, 1200))

        assertEquals(listOf(TimeRange(845, 900), TimeRange(990, 1200)), futurePart(ranges, 845))
        assertEquals(emptyList(), futurePart(ranges, 1200))
        assertEquals(ranges, futurePart(ranges, 0))
        assertEquals(listOf(TimeRange(990, 1200)), futurePart(ranges, 900))
    }
}
