package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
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
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.GroupSchedule
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.sync.ServerApi
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.sourcesBody
import party.orlyk.outages.testing.version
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
    private lateinit var sources: SourceList
    private lateinit var changeNotifier: ChangeNotifier

    @Before
    fun setUp() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        db = inMemoryDatabase()
        places = PlaceRepository(db, clock)
        val settings = SettingsStore(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))
        val notifier = Notifier(application, settings, clock, DeviceZone { Kyiv.zone }, application.resources)
        val sourceStore = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("sources.preferences_pb") })
        val server =
            MockEngine { respond(sourcesBody(LoeSource.INFO, KhersonSource.INFO)) }
        sources = SourceList(sourceStore, ServerApi(HttpClient(server), "https://server.test", "outages-android/test"))
        changeNotifier = ChangeNotifier(places, notifier, sources, clock)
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
    fun aDayWithoutAnnouncedOutagesIsNoNewsFromASourceThatAnnouncesLate() =
        runTest {
            sources.refresh()
            val createdAt = clock.now
            clock.now = Instant.parse("2026-12-15T12:05:00Z")
            places.add("Дім", "kherson", "2.1", changeAlerts = true, headsUpMinutes = 30)
            clock.now = createdAt
            val none = GroupSchedule("kherson", "2.1", today, published, emptyList(), possible = HOME_TODAY)
            val evening = listOf(TimeRange(1080, 1260))

            changeNotifier.onChange(listOf(AppliedChange.FirstPublished(none), AppliedChange.FirstPublished(none.copy(date = tomorrow))))
            assertEquals(emptyList(), posted)

            changeNotifier.onChange(listOf(AppliedChange.Changed(none.copy(ranges = evening), old = emptyList())))
            assertEquals("Дім · 2.1: графік змінився", posted.single().title())
            assertEquals("додано 18:00–21:00", posted.single().text())

            manager.cancelAll()
            changeNotifier.onChange(listOf(AppliedChange.FirstPublished(none.copy(ranges = evening))))
            assertEquals("Дім · 2.1: графік на сьогодні", posted.single().title())
        }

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

    private fun emergency(date: LocalDate) = GroupSchedule("loe", "3.1", date, published, emptyList(), emergency = true)

    /** Stores [schedules] and hands what the store reports to the notifier, as a refresh does. */
    private suspend fun apply(vararg schedules: GroupSchedule) = changeNotifier.onChange(ScheduleStore(db, clock).apply(schedules.toList()))

    private fun assertEmergencyAlert(text: String = "Графік сьогодні не діє") {
        val n = posted.single()
        assertEquals("Дім · 3.1: екстрені відключення", n.title())
        assertEquals(text, n.text())
        assertEquals(Channels.CHANGES, n.channelId)
    }

    @Test
    fun emergencyThatReplacesTodaysHoursNotifies() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(AppliedChange.Changed(emergency(today), old = HOME_TODAY)))

            assertEmergencyAlert()
        }

    @Test
    fun aFirstScheduleUnderEmergencyNotifies() =
        runTest {
            addPlace()

            apply(emergency(today))

            assertEmergencyAlert()
        }

    @Test
    fun emergencyOlderThanThePlaceIsNotAnnounced() =
        runTest {
            addPlace(addedAt = Instant.parse("2026-12-16T12:01:00Z"))

            apply(emergency(today))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun emergencyThatGoesOnIntoTodayIsNotAnnouncedAgain() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(emergency(yesterday)))

            apply(emergency(today))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun emergencyThatReplacesTomorrowsHoursNotifies() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(schedule(tomorrow, HOME_TOMORROW)))

            apply(emergency(tomorrow))
            assertEmergencyAlert("Графік на завтра не діє")

            manager.cancelAll()
            apply(emergency(tomorrow))
            assertEquals(emptyList(), posted)
        }

    @Test
    fun emergencyThatReplacesATomorrowWithoutOutagesNotifies() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(schedule(tomorrow, emptyList())))

            apply(emergency(tomorrow))

            assertEmergencyAlert("Графік на завтра не діє")
        }

    @Test
    fun emergencyReplacesTheChangeAlertOfTomorrow() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(tomorrow, HOME_TOMORROW, listOf(TimeRange(210, 420)))))
            changeNotifier.onChange(listOf(AppliedChange.Changed(emergency(tomorrow), old = listOf(TimeRange(210, 420)))))

            assertEmergencyAlert("Графік на завтра не діє")
        }

    @Test
    fun aFirstScheduleOfTomorrowUnderEmergencyIsSilentOnBothDays() =
        runTest {
            addPlace()
            apply(emergency(tomorrow))
            assertEquals(emptyList(), posted)

            clock.now = Instant.parse("2026-12-16T22:05:00Z")
            apply(emergency(tomorrow))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun emergencyThatReplacesTheHoursOfBothDaysNotifiesForEach() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(schedule(today, HOME_TODAY), schedule(tomorrow, HOME_TOMORROW)))

            apply(emergency(today), emergency(tomorrow))

            assertEquals(setOf("Графік сьогодні не діє", "Графік на завтра не діє"), posted.map { it.text() }.toSet())
            assertEquals(2, posted.size)
        }

    @Test
    fun hoursThatReturnTomorrowRemoveTheEmergencyAlertOfThatPlaceAndDayOnly() =
        runTest {
            addPlace()
            addPlace("Робота", "2.1")
            changeNotifier.onChange(
                listOf(
                    changed(today, HOME_TODAY, listOf(TimeRange(1020, 1230))),
                    changed(tomorrow, WORK_TODAY, listOf(TimeRange(570, 750)), group = "2.1"),
                ),
            )
            apply(schedule(tomorrow, HOME_TOMORROW))
            apply(emergency(tomorrow))

            apply(schedule(tomorrow, listOf(TimeRange(210, 420))))

            assertEquals(
                setOf(
                    "Дім · 3.1: графік змінився" to "16:30–20:00 → 17:00–20:30",
                    "Робота · 2.1: графік змінився" to "скасовано 18:30–20:30",
                    "Дім · 3.1: графік на завтра" to "03:30–07:00",
                ),
                posted.map { it.title() to it.text() }.toSet(),
            )
            assertEquals(3, posted.size)
        }

    @Test
    fun emergencyAfterATomorrowThatWaitedIsSilent() =
        runTest {
            addPlace()
            val store = ScheduleStore(db, clock)
            store.apply(listOf(schedule(today, HOME_TODAY), emergency(tomorrow)))
            store.applyVersions(listOf(version(tomorrow, published)))

            apply(emergency(tomorrow))

            assertEquals(emptyList(), posted)
        }

    @Test
    fun scheduleThatReturnsTodayNotifiesWithTheHoursLeft() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(AppliedChange.Changed(schedule(today, HOME_TODAY), old = null)))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік знову діє", n.title())
            assertEquals("16:30–20:00", n.text())
            assertEquals(Channels.CHANGES, n.channelId)
        }

    @Test
    fun scheduleThatReturnsWithNothingLeftSaysNoOutages() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(AppliedChange.Changed(schedule(today, listOf(TimeRange(360, 570))), old = null)))

            assertEquals("без відключень", posted.single().text())
        }

    @Test
    fun scheduleThatReturnsTomorrowIsAnnouncedAsTomorrows() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(AppliedChange.Changed(schedule(tomorrow, HOME_TOMORROW), old = null)))

            val n = posted.single()
            assertEquals("Дім · 3.1: графік на завтра", n.title())
            assertEquals("03:30–07:00, 14:00–17:30", n.text())
            assertEquals(Channels.PUBLISHED, n.channelId)
        }

    @Test
    fun emergencyThatGoesOnAndPastDaysAreSilent() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(emergency(today)))

            apply(emergency(today))
            changeNotifier.onChange(
                listOf(
                    AppliedChange.Changed(emergency(yesterday), old = HOME_TODAY),
                    AppliedChange.FirstPublished(emergency(yesterday)),
                    AppliedChange.Changed(schedule(yesterday, HOME_TODAY), old = null),
                ),
            )

            assertEquals(emptyList(), posted)
        }

    @Test
    fun emergencyReplacesTheChangeAlertOfTheDay() =
        runTest {
            addPlace()

            changeNotifier.onChange(listOf(changed(today, HOME_TODAY, listOf(TimeRange(1020, 1230)))))
            changeNotifier.onChange(listOf(AppliedChange.Changed(emergency(today), old = listOf(TimeRange(1020, 1230)))))

            assertEmergencyAlert()
        }

    @Test
    fun switchOffSuppressesEmergencyAlerts() =
        runTest {
            addPlace(changeAlerts = false)

            changeNotifier.onChange(
                listOf(
                    AppliedChange.Changed(emergency(today), old = HOME_TODAY),
                    AppliedChange.FirstPublished(emergency(today)),
                    AppliedChange.Changed(emergency(tomorrow), old = HOME_TOMORROW),
                    AppliedChange.Changed(schedule(today, HOME_TODAY), old = null),
                ),
            )

            assertEquals(emptyList(), posted)
        }

    private val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)

    /** The schedule of [date] with [ranges] and emergency shutdowns announced at 09:32:30 today. */
    private fun withNotice(
        date: LocalDate = today,
        ranges: List<TimeRange> = HOME_TODAY,
    ) = GroupSchedule("loe", "3.1", date, noticeAt, ranges, emergencyNoticeAt = noticeAt)

    /** [ranges] as they were published the evening before [today], without a notice. */
    private fun publishedBefore(ranges: List<TimeRange> = HOME_TODAY) =
        GroupSchedule("loe", "3.1", today, LocalDateTime(2026, 12, 15, 21, 30), ranges)

    @Test
    fun aNoticeIsAnnouncedOnce() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(publishedBefore()))

            apply(withNotice())

            val n = posted.single()
            assertEquals("Дім · 3.1: аварійні відключення", n.title())
            assertEquals("Оголошено о 09:32, графік сьогодні може не діяти", n.text())
            assertEquals(Channels.CHANGES, n.channelId)

            manager.cancelAll()
            apply(withNotice())
            assertEquals(emptyList(), posted)
        }

    @Test
    fun aNoticeThatComesWithTheFirstScheduleIsAnnounced() =
        runTest {
            addPlace()

            apply(withNotice())

            assertEquals(
                setOf("Дім · 3.1: графік на сьогодні", "Дім · 3.1: аварійні відключення"),
                posted.map { it.title() }.toSet(),
            )
        }

    @Test
    fun aNoticeOlderThanThePlaceIsNotAnnounced() =
        runTest {
            addPlace(addedAt = Instant.parse("2026-12-16T08:00:00Z"))

            apply(withNotice())
            assertEquals(emptyList(), posted)

            changeNotifier.onChange(listOf(AppliedChange.Changed(withNotice(), old = HOME_TODAY, noticeStarted = true)))
            assertEquals(emptyList(), posted)
        }

    @Test
    fun aNoticeWithMovedHoursPostsBoth() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(publishedBefore()))

            apply(withNotice(ranges = listOf(TimeRange(360, 570), TimeRange(1020, 1230))))

            assertEquals(
                setOf("Дім · 3.1: графік змінився", "Дім · 3.1: аварійні відключення"),
                posted.map { it.title() }.toSet(),
            )
        }

    @Test
    fun aNoticeOfAnotherDayIsSilent() =
        runTest {
            addPlace()

            for (date in listOf(yesterday, tomorrow)) {
                changeNotifier.onChange(listOf(AppliedChange.Changed(withNotice(date), old = HOME_TODAY, noticeStarted = true)))
            }

            assertEquals(emptyList(), posted)
        }

    @Test
    fun switchOffSuppressesNotices() =
        runTest {
            addPlace(changeAlerts = false)
            ScheduleStore(db, clock).apply(listOf(publishedBefore()))

            apply(withNotice())

            assertEquals(emptyList(), posted)
        }

    @Test
    fun aNoticeIsSilentInQuietHours() =
        runTest {
            addPlace()
            ScheduleStore(db, clock).apply(listOf(publishedBefore()))
            clock.now = Instant.parse("2026-12-16T21:30:00Z")

            apply(withNotice())

            assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, NotificationCompat.getGroupAlertBehavior(posted.single()))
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
