package party.orlyk.outages.alarm

import android.Manifest
import android.app.AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toJavaZoneId
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowAlarmManager.ScheduledAlarm
import org.robolectric.shadows.ShadowNotificationManager
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.notify.Channels
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.alarmOf
import party.orlyk.outages.testing.awaitAppScopeWork
import party.orlyk.outages.testing.changeLanguage
import party.orlyk.outages.testing.intent
import party.orlyk.outages.testing.requestCode
import party.orlyk.outages.testing.scheduledAlarms
import party.orlyk.outages.testing.version
import java.io.OutputStream
import java.io.PrintStream
import java.util.TimeZone
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = TestOutagesApp::class, qualifiers = "uk")
class AlarmReceiverTest {
    private val app = ApplicationProvider.getApplicationContext<OutagesApp>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val today = LocalDate(2026, 12, 16)
    private val headsUpAt = Instant.parse("2026-12-16T14:00:00Z")
    private val summaryAt = Instant.parse("2026-12-16T05:00:00Z")
    private val notifications = app.getSystemService(NotificationManager::class.java)
    private lateinit var deviceZone: TimeZone

    /**
     * The work that the application queued when it started would read the network, so it is cancelled, and the work
     * queued from here on goes to a WorkManager that runs nothing by itself. A graph on the test's clock replaces the
     * application's own, and the device is in Kyiv, as quiet hours and the summary follow the device's zone.
     */
    @Before
    fun setUp() {
        deviceZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(Kyiv.zone.toJavaZoneId()))
        val startedByTheApplication = WorkManagerImpl.getInstance(app)
        startedByTheApplication.cancelAllWork().result.get()
        startedByTheApplication.closeDatabase()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.graph = createGraphFactory<AppGraph.Factory>().create(app, clock)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(deviceZone)
        app.graph.database.close()
        WorkManagerImpl.getInstance(app).closeDatabase()
        WorkManagerImpl.setDelegate(null)
    }

    private val posted: List<Notification> get() = shadowOf(notifications).allNotifications

    private val alarms: List<ScheduledAlarm> get() = app.scheduledAlarms()

    private fun alarm(kind: AlarmKind): ScheduledAlarm? = app.alarmOf(kind)

    private fun title(notification: Notification) = notification.extras.getString(Notification.EXTRA_TITLE)

    private fun seed(vararg places: Triple<String, String, Int>) =
        runBlocking {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            app.graph.scheduleStore.apply(version(today, published, "3.1" to HOME_TODAY, "2.1" to WORK_TODAY).groupSchedules())
            for ((name, group, lead) in places) {
                app.graph.placeRepository.add(name, "loe", group, changeAlerts = true, headsUpMinutes = lead)
            }
        }

    /** Stores a newer schedule of today for [groups] and plans again, as a refresh that finds one does. */
    private fun republish(vararg groups: Pair<String, List<TimeRange>>) {
        runBlocking { app.graph.scheduleStore.apply(version(today, LocalDateTime(2026, 12, 16, 15, 0), *groups).groupSchedules()) }
        reschedule()
    }

    private fun seedTomorrow() =
        runBlocking {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            app.graph.scheduleStore.apply(version(LocalDate(2026, 12, 17), published, "3.1" to HOME_TOMORROW).groupSchedules())
        }

    private fun reschedule() = runBlocking { app.graph.alarmScheduler.reschedule() }

    private fun dueAtOf(alarm: ScheduledAlarm) = Instant.fromEpochMilliseconds(alarm.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))

    /** Delivers [intent] through the manifest, as the system would, and waits for the work that the receiver handed off. */
    private fun deliver(intent: Intent) {
        withoutStderr {
            app.sendBroadcast(intent)
            shadowOf(Looper.getMainLooper()).idle()
        }
        app.graph.awaitAppScopeWork()
    }

    private fun fireAlarm(
        kind: AlarmKind,
        dueAt: Instant,
        at: Instant,
    ) {
        clock.now = at
        deliver(alarmIntent(app, kind, dueAt))
    }

    /** Robolectric prints every broadcast it delivers to System.err; the print is not a result of the test. */
    private fun withoutStderr(block: () -> Unit) {
        val stderr = System.err
        System.setErr(PrintStream(OutputStream.nullOutputStream()))
        try {
            block()
        } finally {
            System.setErr(stderr)
        }
    }

    @Test
    fun headsUpPostsForEveryPlaceDue() {
        seed(Triple("Дім", "3.1", 30), Triple("Батьки", "3.1", 30))

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt + 3.seconds)

        assertEquals(
            setOf("Дім · 3.1: світло вимкнуть о 16:30", "Батьки · 3.1: світло вимкнуть о 16:30"),
            posted.map(::title).toSet(),
        )
        assertEquals(setOf(Channels.HEADS_UP), posted.map { it.channelId }.toSet())
        assertEquals(2, posted.size)
    }

    @Test
    fun powerBackPostsForThePlacesThatHaveItOn() {
        seed(Triple("Батьки", "3.1", 30))
        runBlocking { app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30, powerBackAlerts = true) }
        val end = Instant.parse("2026-12-16T18:00:00Z")

        fireAlarm(AlarmKind.POWER_BACK, end, at = end + 3.seconds)

        assertEquals(listOf("Дім · 3.1: за графіком світло вже є"), posted.map(::title))
        assertEquals(listOf(Channels.POWER_BACK), posted.map { it.channelId })
        assertNull(alarm(AlarmKind.POWER_BACK), "no outage ends later")
    }

    @Test
    fun powerBackAtMidnightPostsAfterTheDateChanged() {
        runBlocking {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            app.graph.scheduleStore.apply(version(today, published, "3.1" to listOf(TimeRange(1290, 1440))).groupSchedules())
            app.graph.scheduleStore.apply(version(LocalDate(2026, 12, 17), published, "3.1" to emptyList()).groupSchedules())
            app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30, powerBackAlerts = true)
        }
        reschedule()
        val midnight = Instant.parse("2026-12-16T22:00:00Z")
        assertEquals(midnight, dueAtOf(alarm(AlarmKind.POWER_BACK)!!))

        fireAlarm(AlarmKind.POWER_BACK, midnight, at = midnight + 2.seconds)

        assertEquals(listOf("Дім · 3.1: за графіком світло вже є"), posted.map(::title))
    }

    /** The one alarm that a seldom used app has for a heads-up is not followed by another in time, so the first to come warns. */
    @Test
    @Config(sdk = [34])
    fun earlyFireWarnsOnceWhenTheAppIsSeldomUsed() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        val usage = shadowOf(app.getSystemService(UsageStatsManager::class.java))
        usage.setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_RARE)
        seed(Triple("Дім", "3.1", 30))

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt - 65.minutes)

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 16:30"), posted.map(::title))
        assertNull(alarm(AlarmKind.HEADS_UP), "the outage was warned about and no other starts later")

        // The notification moves the app to a bucket with stages, where the same heads-up must not be planned again.
        notifications.cancelAll()
        usage.setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_WORKING_SET)
        clock.now = headsUpAt - 30.minutes
        reschedule()
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)

        assertEquals(emptyList(), posted.map(::title))
        assertNull(alarm(AlarmKind.HEADS_UP))
    }

    @Test
    fun stagingFireOnlyReschedules() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        seed(Triple("Дім", "3.1", 30))
        val stagedAt = Instant.parse("2026-12-16T13:00:00Z")

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = stagedAt)

        assertEquals(emptyList(), posted)
        val next = alarm(AlarmKind.HEADS_UP)!!
        assertEquals(AlarmPlanner.inexactTrigger(stagedAt, headsUpAt).toEpochMilliseconds(), next.triggerAtMs)
        assertEquals(headsUpAt.toEpochMilliseconds(), next.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
    }

    @Test
    fun lateHeadsUpAfterStartDropped() {
        seed(Triple("Дім", "3.1", 30))

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = Instant.parse("2026-12-16T14:31:00Z"))

        assertEquals(emptyList(), posted)
    }

    @Test
    fun lateAlarmPostsTheHeadsUpsThatCameDueMeanwhile() {
        seed(Triple("Дім", "3.1", 30), Triple("Батьки", "3.1", 28))

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = Instant.parse("2026-12-16T14:04:00Z"))

        assertEquals(2, posted.size)
        assertEquals(null, alarm(AlarmKind.HEADS_UP), "nothing is left to warn about")
    }

    @Test
    fun catchUpHeadsUpsKeepTheSoonerOutageForTheSamePlaceAndDate() {
        runBlocking {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            // Two outages today: 16:30–17:00 and 17:30–18:00. With a 120-minute lead, both heads-ups are due by 16:00 Kyiv (14:00Z).
            val ranges = listOf(TimeRange(990, 1020), TimeRange(1050, 1080))
            app.graph.scheduleStore.apply(version(today, published, "3.1" to ranges).groupSchedules())
            app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 120)
        }
        val firstDue = Instant.parse("2026-12-16T12:30:00Z")

        fireAlarm(AlarmKind.HEADS_UP, firstDue, at = Instant.parse("2026-12-16T14:00:00Z"))

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 16:30"), posted.map(::title))
    }

    @Test
    fun summaryListsAllPlaces() {
        seed(Triple("Дім", "3.1", 30), Triple("Робота", "2.1", 30))

        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 5.seconds)

        val summary = posted.single()
        assertEquals(Channels.SUMMARY, summary.channelId)
        assertEquals("Сьогодні без світла", title(summary))
        assertEquals(
            "Дім · 3.1 — 06:00–09:30, 16:30–20:00\nРобота · 2.1 — 09:30–12:30, 18:30–20:30",
            summary.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
        )
    }

    @Test
    fun stagingFireOfTheSummaryOnlyReschedules() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        seed(Triple("Дім", "3.1", 30))

        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt - 20.minutes)

        assertEquals(emptyList(), posted)
        val next = alarm(AlarmKind.SUMMARY)!!
        assertEquals(summaryAt.toEpochMilliseconds(), next.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
    }

    @Test
    fun staleSummarySkipped() {
        seed(Triple("Дім", "3.1", 30))

        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 3.hours)

        assertEquals(emptyList(), posted)
    }

    @Test
    fun summarySkippedWithoutPlaces() {
        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 5.seconds)

        assertEquals(emptyList(), posted)
    }

    @Test
    fun summarySkippedWhileNoPlaceHasAScheduleForToday() {
        runBlocking { app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30) }

        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 5.seconds)

        assertEquals(emptyList(), posted)
    }

    @Test
    fun summaryIsPostedWhenTheOnlyPlaceIsUnderEmergency() {
        runBlocking {
            val published = LocalDateTime(2026, 12, 16, 8, 0)
            app.graph.scheduleStore.apply(version(today, published, emergency = setOf("3.1")).groupSchedules())
            app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
        }

        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 5.seconds)

        assertEquals(
            "Дім · 3.1 — екстрені відключення, графік не діє",
            posted
                .single()
                .extras
                .getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?.toString(),
        )
    }

    @Test
    fun alertsComeAgainAfterTheClockWasAhead() {
        seed(Triple("Дім", "3.1", 30))
        runBlocking {
            val place =
                app.graph.placeRepository
                    .places()
                    .single()
            app.graph.placeRepository.update(place.copy(powerBackAlerts = true))
            val headsUps = AlarmPlanner.headsUps(clock.now, app.graph.placeRepository.placeDays(today))
            assertEquals(1, headsUps.size)
            app.graph.alarmState.claimHeadsUps(headsUps, clock.now + 7.days)
            app.graph.alarmState.advancePowerBacks(clock.now + 7.days)
        }

        reschedule()

        val headsUp = alarm(AlarmKind.HEADS_UP)
        assertEquals(headsUpAt, headsUp?.let(::dueAtOf))
        assertEquals(Instant.parse("2026-12-16T18:00:00Z"), alarm(AlarmKind.POWER_BACK)?.let(::dueAtOf))
        clock.now = headsUpAt + 3.seconds
        deliver(headsUp!!.intent)
        assertEquals("Дім · 3.1: світло вимкнуть о 16:30", title(posted.single()))
    }

    @Test
    fun transitionFireDispatchesAndPlansTheNext() {
        seed(Triple("Дім", "3.1", 30))
        val boundary = Instant.parse("2026-12-16T14:30:00Z")
        val outageEnds = Instant.parse("2026-12-16T18:00:00Z")

        fireAlarm(AlarmKind.TRANSITION, boundary, at = boundary + 5.seconds)

        assertEquals(emptyList(), posted)
        val next = alarm(AlarmKind.TRANSITION)!!
        assertEquals(AlarmPlanner.inexactTrigger(clock.now(), outageEnds).toEpochMilliseconds(), next.triggerAtMs)
        assertEquals(outageEnds.toEpochMilliseconds(), next.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
    }

    @Test
    fun rescheduleInDeliveryWindowKeepsHeadsUp() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        seed(Triple("Дім", "3.1", 30))
        clock.now = Instant.parse("2026-12-16T13:56:00Z")
        reschedule()
        clock.now = Instant.parse("2026-12-16T14:01:00Z")

        reschedule()

        val armed = alarm(AlarmKind.HEADS_UP)!!
        assertEquals(headsUpAt, dueAtOf(armed))
        assertTrue(armed.triggerAtMs <= clock.now().toEpochMilliseconds())
        deliver(armed.intent)
        assertEquals(1, posted.size)
        assertEquals("Дім · 3.1: світло вимкнуть о 16:30", title(posted.single()))
    }

    @Test
    fun handledHeadsUpNotPostedTwice() {
        seed(Triple("Дім", "3.1", 30))
        seedTomorrow()
        reschedule()
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        assertEquals(1, posted.size)
        notifications.cancelAll()
        clock.now = Instant.parse("2026-12-16T14:01:00Z")

        reschedule()
        deliver(alarmIntent(app, AlarmKind.HEADS_UP, headsUpAt))

        assertEquals(emptyList(), posted)
        assertEquals(Instant.parse("2026-12-17T01:00:00Z"), dueAtOf(alarm(AlarmKind.HEADS_UP)!!))
    }

    /** Work's outage moves to a start whose heads-up was due before the one of Home that has just been posted. */
    @Test
    fun warningOfOnePlaceDoesNotSilenceAnother() {
        seed(Triple("Дім", "3.1", 30), Triple("Робота", "2.1", 30))
        reschedule()
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        notifications.cancelAll()
        clock.now = headsUpAt + 10.minutes

        republish("2.1" to listOf(TimeRange(985, 1200)))
        deliver(alarm(AlarmKind.HEADS_UP)!!.intent)

        assertEquals(listOf("Робота · 2.1: світло вимкнуть о 16:25"), posted.map(::title))
    }

    @Test
    fun warningOfACancelledOutageIsTakenDown() {
        seed(Triple("Дім", "3.1", 30), Triple("Батьки", "3.2", 30))
        republish("3.2" to HOME_TODAY)
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        assertEquals(2, posted.size)

        republish("3.1" to listOf(TimeRange(360, 570)))

        assertEquals(listOf("Батьки · 3.2: світло вимкнуть о 16:30"), posted.map(::title))
    }

    @Test
    fun warningOfAMovedOutageGivesWayToTheNewOne() {
        seed(Triple("Дім", "3.1", 30))
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        clock.now = headsUpAt + 5.minutes

        republish("3.1" to listOf(TimeRange(1020, 1200)))

        assertEquals(emptyList(), posted.map(::title))
        val next = Instant.parse("2026-12-16T14:30:00Z")
        assertEquals(next, alarm(AlarmKind.HEADS_UP)?.let(::dueAtOf))
        fireAlarm(AlarmKind.HEADS_UP, next, at = next)
        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 17:00"), posted.map(::title))
    }

    @Test
    fun warningStaysOnceItsOutageHasStarted() {
        seed(Triple("Дім", "3.1", 30))
        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        clock.now = headsUpAt + 40.minutes

        republish("3.1" to listOf(TimeRange(360, 570)))

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 16:30"), posted.map(::title))
    }

    /** Home with the outages 16:30–17:00 and 17:30–18:00, which share one notification, and a lead that warns of both early. */
    private fun seedTwoCloseOutages() =
        runBlocking {
            val ranges = listOf(TimeRange(990, 1020), TimeRange(1050, 1080))
            app.graph.scheduleStore.apply(version(today, LocalDateTime(2026, 12, 16, 8, 0), "3.1" to ranges).groupSchedules())
            app.graph.placeRepository.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 120)
        }

    private fun warnOfTheCloseOutagesInTurn() {
        for (due in listOf("2026-12-16T12:30:00Z", "2026-12-16T13:30:00Z").map(Instant::parse)) fireAlarm(AlarmKind.HEADS_UP, due, at = due)
    }

    @Test
    fun warningStaysWhenAnotherOutageOfItsPlaceAndDateIsCancelled() {
        seedTwoCloseOutages()
        warnOfTheCloseOutagesInTurn()

        republish("3.1" to listOf(TimeRange(1050, 1080)))

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 17:30"), posted.map(::title))
    }

    @Test
    fun cancelledWarningGivesWayToTheEarlierOutageOfItsPlaceAndDate() {
        seedTwoCloseOutages()
        warnOfTheCloseOutagesInTurn()

        republish("3.1" to listOf(TimeRange(990, 1020)))

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 16:30"), posted.map(::title))
    }

    @Test
    fun cancelledWarningGivesWayToTheOutageThatCameDueWithIt() {
        seedTwoCloseOutages()
        fireAlarm(AlarmKind.HEADS_UP, Instant.parse("2026-12-16T12:30:00Z"), at = Instant.parse("2026-12-16T14:00:00Z"))

        republish("3.1" to listOf(TimeRange(1050, 1080)))

        assertEquals(listOf("Дім · 3.1: світло вимкнуть о 17:30"), posted.map(::title))
    }

    @Test
    @Config(shadows = [InterruptedNotificationManager::class])
    fun warningIsTakenDownWhenItsOutageIsCancelledWhileItIsPosted() {
        seed(Triple("Дім", "3.1", 30))
        reschedule()
        val refresh = Thread { republish("3.1" to listOf(TimeRange(360, 570))) }
        InterruptedNotificationManager.beforePost = {
            refresh.start()
            // Long enough for a refresh that does not have to wait for the post.
            refresh.join(1.seconds.inWholeMilliseconds)
        }

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)
        refresh.join()

        assertEquals(emptyList(), posted.map(::title))
    }

    @Test
    fun rescheduleAfterQuietEndKeepsTodaysSummary() {
        seed(Triple("Дім", "3.1", 30))
        clock.now = Instant.parse("2026-12-16T05:10:00Z")

        reschedule()

        val armed = alarm(AlarmKind.SUMMARY)!!
        assertEquals(summaryAt, dueAtOf(armed))
        assertEquals(clock.now().toEpochMilliseconds(), armed.triggerAtMs)
        deliver(armed.intent)
        assertEquals(Channels.SUMMARY, posted.single().channelId)
        assertEquals(Instant.parse("2026-12-17T05:00:00Z"), dueAtOf(alarm(AlarmKind.SUMMARY)!!))
    }

    @Test
    fun summaryThatPostsNothingIsNotDueAgain() {
        fireAlarm(AlarmKind.SUMMARY, summaryAt, at = summaryAt + 5.seconds)

        assertEquals(emptyList(), posted)
        assertEquals(Instant.parse("2026-12-17T05:00:00Z"), dueAtOf(alarm(AlarmKind.SUMMARY)!!))
    }

    @Test
    fun firstPlanDoesNotPostPastHeadsUps() {
        seed(Triple("Дім", "3.1", 30))
        clock.now = Instant.parse("2026-12-16T14:10:00Z")

        reschedule()

        assertNull(alarm(AlarmKind.HEADS_UP), "the heads-up for 14:00Z is past")
        deliver(alarmIntent(app, AlarmKind.HEADS_UP, headsUpAt))
        assertEquals(emptyList(), posted)
    }

    @Test
    @Config(shadows = [FailingNotificationManager::class])
    fun throwingPostDoesNotLoop() {
        seed(Triple("Дім", "3.1", 30))
        seedTomorrow()
        reschedule()

        fireAlarm(AlarmKind.HEADS_UP, headsUpAt, at = headsUpAt)

        val handled =
            runBlocking {
                app.graph.alarmState
                    .read(clock.now)
                    .headsUps
            }
        assertEquals(listOf(LocalDateTime(2026, 12, 16, 16, 30)), handled?.map { it.start })
        assertEquals(Instant.parse("2026-12-17T01:00:00Z"), dueAtOf(alarm(AlarmKind.HEADS_UP)!!), "the plan ran and moved on")
    }

    private val countdowns: List<Notification> get() = posted.filter { it.channelId == Channels.COUNTDOWN }

    private fun setCountdown(
        on: Boolean,
        vararg names: String,
    ) = runBlocking {
        val places = app.graph.placeRepository
        places.places().filter { it.name in names }.forEach { places.update(it.copy(countdown = on)) }
    }

    /** Plans at the instant [at], as any alarm or refresh does. */
    private fun rescheduleAt(at: String) {
        clock.now = Instant.parse(at)
        reschedule()
    }

    private fun press(
        intent: PendingIntent,
        at: String,
    ) {
        clock.now = Instant.parse(at)
        deliver(shadowOf(intent).savedIntent)
    }

    @Test
    fun countdownFollowsItsOutage() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")

        val shown =
            listOf("2026-12-16T13:30:00Z", "2026-12-16T14:30:00Z", "2026-12-16T18:00:00Z").map {
                fireAlarm(AlarmKind.COUNTDOWN, Instant.parse(it), at = Instant.parse(it))
                countdowns.map(::title)
            }

        assertEquals(listOf(listOf("Світло вимкнуть о 16:30"), listOf("Світло повернеться о 20:00"), emptyList()), shown)
    }

    @Test
    fun needleTickMovesTheNeedle() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:30:00Z")

        val at = Instant.parse("2026-12-16T13:45:00Z")
        fireAlarm(AlarmKind.COUNTDOWN_TICK, at, at = at)

        val bar = Notification.Builder.recoverBuilder(app, countdowns.single()).style as Notification.ProgressStyle
        assertEquals(945, bar.progress)
        assertEquals(Instant.parse("2026-12-16T14:00:00Z").toEpochMilliseconds(), alarm(AlarmKind.COUNTDOWN_TICK)!!.triggerAtMs)
    }

    @Test
    fun cancelledOutageTakesItsCountdownDown() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")
        assertEquals(1, countdowns.size)

        republish("3.1" to listOf(TimeRange(360, 570)))

        assertEquals(emptyList(), countdowns)
    }

    @Test
    fun movedEndMovesTheTimer() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T16:00:00Z")

        republish("3.1" to listOf(TimeRange(360, 570), TimeRange(990, 1260)))

        assertEquals("Світло повернеться о 21:00", title(countdowns.single()))
        assertEquals(Instant.parse("2026-12-16T19:00:00Z").toEpochMilliseconds(), countdowns.single().`when`)
    }

    @Test
    fun countdownGoesWithItsPlaceOrItsSwitchAndTheOthersStay() {
        seed(Triple("Дім", "3.1", 30), Triple("Батьки", "3.1", 30), Triple("Дача", "3.1", 30))
        setCountdown(true, "Дім", "Батьки", "Дача")
        rescheduleAt("2026-12-16T13:40:00Z")
        assertEquals(3, countdowns.size)

        runBlocking {
            val places = app.graph.placeRepository
            places.delete(places.places().first { it.name == "Батьки" }.id)
        }
        setCountdown(false, "Дача")
        reschedule()

        assertEquals(
            listOf("Дім · 3.1 · з 16:30 до 20:00"),
            countdowns.map { it.extras.getString(Notification.EXTRA_TEXT) },
        )
    }

    @Test
    fun bootBringsTheCountdownBack() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        clock.now = Instant.parse("2026-12-16T13:40:00Z")

        deliver(Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(listOf("Світло вимкнуть о 16:30"), countdowns.map(::title))
    }

    @Test
    fun hiddenCountdownStaysAwayUntilItsOutageIsOver() {
        seed(Triple("Дім", "3.1", 30), Triple("Батьки", "3.1", 30))
        setCountdown(true, "Дім", "Батьки")
        rescheduleAt("2026-12-16T13:40:00Z")
        val home = countdowns.first { it.extras.getString(Notification.EXTRA_TEXT)!!.startsWith("Дім") }

        press(home.actions.single().actionIntent, at = "2026-12-16T13:41:00Z")

        for (at in listOf("2026-12-16T13:41:00Z", "2026-12-16T13:45:00Z", "2026-12-16T14:30:00Z", "2026-12-16T16:00:00Z")) {
            rescheduleAt(at)
            assertEquals(listOf("Батьки · 3.1"), countdowns.map { it.extras.getString(Notification.EXTRA_TEXT)!!.take(12) }, at)
        }
    }

    @Test
    fun countdownSwipedAwayStaysAway() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")

        press(countdowns.single().deleteIntent, at = "2026-12-16T13:41:00Z")
        rescheduleAt("2026-12-16T14:30:00Z")

        assertEquals(emptyList(), countdowns)
    }

    private fun hideAt(at: String) =
        press(
            countdowns
                .single()
                .actions
                .single()
                .actionIntent,
            at,
        )

    @Test
    fun hiddenCountdownStaysAwayWhenItsOutageGrows() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")
        hideAt("2026-12-16T13:41:00Z")
        clock.now = Instant.parse("2026-12-16T15:00:00Z")

        republish("3.1" to listOf(TimeRange(360, 570), TimeRange(990, 1260)))
        rescheduleAt("2026-12-16T18:05:00Z")

        assertEquals(emptyList(), countdowns.map(::title))
    }

    @Test
    fun hiddenCountdownStaysAwayWhenTomorrowsScheduleContinuesItsOutage() {
        seed(Triple("Дім", "3.1", 30))
        republish("3.1" to listOf(TimeRange(1200, 1440)))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T17:20:00Z")
        hideAt("2026-12-16T17:30:00Z")

        val tomorrow = version(LocalDate(2026, 12, 17), LocalDateTime(2026, 12, 16, 20, 0), "3.1" to listOf(TimeRange(0, 120)))
        runBlocking { app.graph.scheduleStore.apply(tomorrow.groupSchedules()) }

        for (at in listOf("2026-12-16T18:30:00Z", "2026-12-16T21:59:00Z", "2026-12-16T22:01:00Z")) {
            rescheduleAt(at)
            assertEquals(emptyList(), countdowns.map(::title), at)
        }
    }

    @Test
    fun hiddenCountdownDoesNotSilenceAnOutageThatWasSplitFromItsOwn() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")
        hideAt("2026-12-16T13:41:00Z")
        clock.now = Instant.parse("2026-12-16T15:00:00Z")

        republish("3.1" to listOf(TimeRange(990, 1080), TimeRange(1140, 1260)))
        assertEquals(emptyList(), countdowns.map(::title))
        rescheduleAt("2026-12-16T16:30:00Z")

        assertEquals(listOf("Світло вимкнуть о 19:00"), countdowns.map(::title))
    }

    /** Android expires the one at about the time that the app posts the other, and either can come first. */
    @Test
    fun expiryOfOneOutagesCountdownDoesNotHideTheNextOne() {
        seed(Triple("Дім", "3.1", 30))
        republish("3.1" to listOf(TimeRange(960, 1080), TimeRange(1110, 1200)))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T14:05:00Z")
        val first = countdowns.single().deleteIntent
        rescheduleAt("2026-12-16T16:00:00Z")

        press(first, at = "2026-12-16T16:00:00.057Z")

        assertEquals(listOf("Світло вимкнуть о 18:30"), countdowns.map(::title))
    }

    /** The countdown to the start expires when the alarm that turns it to the end is late. */
    @Test
    fun countdownThatExpiredTurnsToTheEnd() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")

        press(countdowns.single().deleteIntent, at = "2026-12-16T14:35:00Z")

        assertEquals(listOf("Світло повернеться о 20:00"), countdowns.map(::title))
    }

    @Test
    fun changeOfTheLanguageTranslatesThePinnedCountdownAndTheCategories() {
        Channels.create(app)
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")
        assertEquals(listOf("Світло вимкнуть о 16:30"), countdowns.map(::title))

        app.changeLanguage("en")
        deliver(Intent(Intent.ACTION_LOCALE_CHANGED))

        assertEquals(listOf("Power off at 16:30"), countdowns.map(::title))
        assertEquals("Outage countdown", notifications.getNotificationChannel(Channels.COUNTDOWN).name)
    }

    @Test
    fun switchingTheCountdownOffAndOnBringsAHiddenOneBack() {
        seed(Triple("Дім", "3.1", 30))
        setCountdown(true, "Дім")
        rescheduleAt("2026-12-16T13:40:00Z")
        press(
            countdowns
                .single()
                .actions
                .single()
                .actionIntent,
            at = "2026-12-16T13:41:00Z",
        )
        assertEquals(emptyList(), countdowns)

        setCountdown(false, "Дім")
        reschedule()
        setCountdown(true, "Дім")
        reschedule()

        assertEquals(listOf("Світло вимкнуть о 16:30"), countdowns.map(::title))
    }

    @Test
    fun permissionGrantReschedules() {
        seed(Triple("Дім", "3.1", 30))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        runBlocking { app.graph.alarmScheduler.reschedule() }
        assertNotNull(alarm(AlarmKind.HEADS_UP))
        assertTrue(alarm(AlarmKind.HEADS_UP)!!.triggerAtMs < headsUpAt.toEpochMilliseconds())

        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        deliver(Intent(ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED))

        val headsUp = alarm(AlarmKind.HEADS_UP)!!
        assertEquals(headsUpAt.toEpochMilliseconds(), headsUp.triggerAtMs)
        assertEquals(ShadowAlarmManager.WINDOW_EXACT, headsUp.windowLengthMs)
    }

    @Test
    fun bootReschedules() {
        seed(Triple("Дім", "3.1", 30))
        assertEquals(emptyList(), alarms)

        deliver(Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(setOf(1, 2, 3), alarms.map { it.requestCode }.toSet())
    }

    @Test
    fun everyBroadcastThatOutdatesAPlanReachesTheRescheduleReceiver() {
        val actions =
            listOf(
                Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED,
                Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_LOCALE_CHANGED,
                ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            )

        for (action in actions) {
            val receivers = app.packageManager.queryBroadcastReceivers(Intent(action).setPackage(app.packageName), 0)

            assertTrue(RescheduleReceiver::class.java.name in receivers.map { it.activityInfo.name }, action)
        }
    }

    @Test
    fun noReceiverIsOpenToOtherApps() {
        for (receiver in listOf(AlarmReceiver::class.java, RescheduleReceiver::class.java, CountdownReceiver::class.java)) {
            assertFalse(app.packageManager.getReceiverInfo(ComponentName(app, receiver), 0).exported, receiver.simpleName)
        }
    }

    @Test
    fun declaresTheExactAlarmPermissionThatTheUserGrantsAndNotTheOneThatPlayReserves() {
        val requested =
            app.packageManager
                .getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toSet()

        assertTrue(Manifest.permission.SCHEDULE_EXACT_ALARM in requested)
        assertTrue(Manifest.permission.RECEIVE_BOOT_COMPLETED in requested)
        assertFalse(Manifest.permission.USE_EXACT_ALARM in requested)
    }
}

/** A notification manager whose `notify` fails, as it does when the system's notification service has died. */
@Implements(NotificationManager::class)
class FailingNotificationManager : ShadowNotificationManager() {
    @Implementation
    protected override fun notify(
        tag: String?,
        id: Int,
        notification: Notification,
    ): Unit = throw IllegalStateException("The notification service is gone")
}

/** A notification manager that runs [beforePost] once, before the next notification is on screen. */
@Implements(NotificationManager::class)
class InterruptedNotificationManager : ShadowNotificationManager() {
    @Implementation
    protected override fun notify(
        tag: String?,
        id: Int,
        notification: Notification,
    ) {
        beforePost?.also { beforePost = null }?.invoke()
        super.notify(tag, id, notification)
    }

    companion object {
        var beforePost: (() -> Unit)? = null
    }
}
