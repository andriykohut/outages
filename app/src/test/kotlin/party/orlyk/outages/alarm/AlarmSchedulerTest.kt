package party.orlyk.outages.alarm

import android.app.AlarmManager
import android.app.Application
import android.app.usage.UsageStatsManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowAlarmManager.ScheduledAlarm
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.ScheduleStore
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.OutagesDatabase
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.notify.Notifier
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.alarmOf
import party.orlyk.outages.testing.inMemoryDatabase
import party.orlyk.outages.testing.intent
import party.orlyk.outages.testing.requestCode
import party.orlyk.outages.testing.scheduledAlarms
import party.orlyk.outages.testing.version
import party.orlyk.outages.ui.state.AndroidSystemPermissions
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class AlarmSchedulerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val today = LocalDate(2026, 12, 16)
    private val headsUpAt = Instant.parse("2026-12-16T14:00:00Z")

    private lateinit var db: OutagesDatabase
    private lateinit var places: PlaceRepository
    private lateinit var scheduler: AlarmScheduler

    @Before
    fun setUp() {
        db = inMemoryDatabase()
        places = PlaceRepository(db, clock)
        scheduler = scheduler(SettingsStore(dataStore()))
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun scheduler(settings: SettingsStore): AlarmScheduler {
        val zone = DeviceZone { Kyiv.zone }
        return AlarmScheduler(
            application,
            places,
            settings,
            AndroidSystemPermissions(application),
            clock,
            zone,
            AlarmState(dataStore()),
            Notifier(application, settings, clock, zone, application.resources),
        )
    }

    private fun dataStore() = PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("${UUID.randomUUID()}.preferences_pb") })

    private val alarms: List<ScheduledAlarm> get() = application.scheduledAlarms()

    private fun alarm(kind: AlarmKind): ScheduledAlarm? = application.alarmOf(kind)

    private suspend fun homeWithTodaysSchedule() {
        ScheduleStore(db, clock).apply(version(today, LocalDateTime(2026, 12, 16, 8, 0), "3.1" to HOME_TODAY).groupSchedules())
        places.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30)
    }

    @Test
    fun exactWhenAllowed() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()

            scheduler.reschedule()
            scheduler.reschedule()

            val headsUp = alarm(AlarmKind.HEADS_UP)!!
            assertEquals(headsUpAt.toEpochMilliseconds(), headsUp.triggerAtMs)
            assertEquals(ShadowAlarmManager.WINDOW_EXACT, headsUp.windowLengthMs)
            assertEquals(AlarmManager.RTC_WAKEUP, headsUp.getType())
            assertTrue(headsUp.isAllowWhileIdle)
        }

    @Test
    @Config(sdk = [34])
    fun inexactWhenDenied() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            homeWithTodaysSchedule()

            scheduler.reschedule()

            val headsUp = alarm(AlarmKind.HEADS_UP)!!
            val staged = AlarmPlanner.inexactTrigger(clock.now(), headsUpAt)
            assertEquals(staged.toEpochMilliseconds(), headsUp.triggerAtMs)
            assertTrue(staged < headsUpAt)
            assertEquals(AlarmManager.RTC_WAKEUP, headsUp.getType())
            assertTrue(headsUp.isAllowWhileIdle)
            assertTrue(alarms.none { it.windowLengthMs == ShadowAlarmManager.WINDOW_EXACT }, "no exact alarm without the permission")
        }

    /**
     * From the Frequent bucket down Android allows an app one or two alarms an hour, which the stages would use up, so a
     * heads-up has one alarm, and the hour it may be late has to end before the heads-up is due.
     */
    @Test
    @Config(sdk = [34])
    fun oneAlarmForEachKindWhenTheAppIsSeldomUsed() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            shadowOf(application.getSystemService(UsageStatsManager::class.java))
                .setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_FREQUENT)
            homeWithTodaysSchedule()
            places.update(places.places().single().copy(powerBackAlerts = true))
            clock.now = Instant.parse("2026-12-16T07:00:00Z")

            scheduler.reschedule()

            val headsUp = alarm(AlarmKind.HEADS_UP)!!
            assertEquals(Instant.parse("2026-12-16T12:55:00Z").toEpochMilliseconds(), headsUp.triggerAtMs)
            assertEquals(headsUpAt.toEpochMilliseconds(), headsUp.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
            assertEquals(AlarmManager.RTC_WAKEUP, headsUp.getType())
            assertTrue(headsUp.isAllowWhileIdle)
            for (kind in listOf(AlarmKind.POWER_BACK, AlarmKind.SUMMARY, AlarmKind.TRANSITION)) {
                val alarm = alarm(kind)!!
                assertEquals(alarm.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0), alarm.triggerAtMs, "$kind cannot come early")
            }
        }

    /** The transition serves the widgets, and an app with a widget is always in the Active bucket. */
    @Test
    @Config(sdk = [34])
    fun transitionIsStagedOnlyInTheActiveBucket() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            val usage = shadowOf(application.getSystemService(UsageStatsManager::class.java))
            homeWithTodaysSchedule()

            usage.setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_WORKING_SET)
            scheduler.reschedule()

            val boundary = Instant.parse("2026-12-16T14:30:00Z")
            assertEquals(boundary.toEpochMilliseconds(), alarm(AlarmKind.TRANSITION)!!.triggerAtMs)
            assertEquals(
                AlarmPlanner.inexactTrigger(clock.now(), headsUpAt).toEpochMilliseconds(),
                alarm(AlarmKind.HEADS_UP)!!.triggerAtMs,
            )

            usage.setCurrentAppStandbyBucket(UsageStatsManager.STANDBY_BUCKET_ACTIVE)
            scheduler.reschedule()

            assertEquals(
                AlarmPlanner.inexactTrigger(clock.now(), boundary).toEpochMilliseconds(),
                alarm(AlarmKind.TRANSITION)!!.triggerAtMs,
            )
        }

    @Test
    fun summaryFollowsTheSameRules() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)

            scheduler.reschedule()

            val summary = alarm(AlarmKind.SUMMARY)!!
            assertEquals(Instant.parse("2026-12-17T05:00:00Z").toEpochMilliseconds(), summary.triggerAtMs)
            assertEquals(ShadowAlarmManager.WINDOW_EXACT, summary.windowLengthMs)
            assertEquals(AlarmManager.RTC_WAKEUP, summary.getType())
            assertTrue(summary.isAllowWhileIdle)
        }

    @Test
    fun transitionIsNeverExactAndNeverWakesTheDevice() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()

            scheduler.reschedule()

            val transition = alarm(AlarmKind.TRANSITION)!!
            val boundary = Instant.parse("2026-12-16T14:30:00Z")
            assertEquals(AlarmPlanner.inexactTrigger(clock.now(), boundary).toEpochMilliseconds(), transition.triggerAtMs)
            assertEquals(AlarmManager.RTC, transition.getType())
            assertEquals(ShadowAlarmManager.WINDOW_HEURISTIC, transition.windowLengthMs)
            assertFalse(transition.isAllowWhileIdle)
            assertEquals(boundary.toEpochMilliseconds(), transition.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
        }

    @Test
    fun noPlacesCancelsHeadsUpAndTransition() =
        runTest {
            homeWithTodaysSchedule()
            scheduler.reschedule()
            assertEquals(setOf(1, 2, 3), alarms.map { it.requestCode }.toSet())

            places.delete(places.places().single().id)
            scheduler.reschedule()

            assertEquals(listOf(AlarmKind.SUMMARY.requestCode), alarms.map { it.requestCode })
        }

    @Test
    fun noSummaryWhenSwitchedOff() =
        runTest {
            val settings = SettingsStore(dataStore())
            settings.update { it.copy(morningSummary = false) }
            val withoutSummary = scheduler(settings)

            scheduler.reschedule()
            assertNotNull(alarm(AlarmKind.SUMMARY))
            withoutSummary.reschedule()

            assertNull(alarm(AlarmKind.SUMMARY))
        }

    @Test
    fun aHeadsUpThatCameDueIsArmedForNowAndKeepsItsDueInstant() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()
            clock.now = Instant.parse("2026-12-16T13:56:00Z")
            scheduler.reschedule()
            clock.now = Instant.parse("2026-12-16T14:01:00Z")

            scheduler.reschedule()

            val headsUp = alarm(AlarmKind.HEADS_UP)!!
            assertEquals(clock.now().toEpochMilliseconds(), headsUp.triggerAtMs)
            assertEquals(ShadowAlarmManager.WINDOW_EXACT, headsUp.windowLengthMs)
            assertEquals(headsUpAt.toEpochMilliseconds(), headsUp.intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
        }

    @Test
    fun powerBackIsArmedAtTheEndOnlyWhenSwitchedOn() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.POWER_BACK))

            places.update(places.places().single().copy(powerBackAlerts = true))
            scheduler.reschedule()

            val powerBack = alarm(AlarmKind.POWER_BACK)!!
            assertEquals(Instant.parse("2026-12-16T18:00:00Z").toEpochMilliseconds(), powerBack.triggerAtMs)
            assertEquals(ShadowAlarmManager.WINDOW_EXACT, powerBack.windowLengthMs)
            assertEquals(AlarmManager.RTC_WAKEUP, powerBack.getType())
            assertTrue(powerBack.isAllowWhileIdle)

            places.update(places.places().single().copy(powerBackAlerts = false))
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.POWER_BACK))
        }

    private suspend fun switchCountdownOn() = places.update(places.places().single().copy(countdown = true))

    @Test
    fun countdownIsArmedForEachOfItsPhasesOnlyWhenSwitchedOn() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.COUNTDOWN))

            switchCountdownOn()
            scheduler.reschedule()

            val countdown = alarm(AlarmKind.COUNTDOWN)!!
            assertEquals(Instant.parse("2026-12-16T13:30:00Z").toEpochMilliseconds(), countdown.triggerAtMs)
            assertEquals(ShadowAlarmManager.WINDOW_EXACT, countdown.windowLengthMs)
            assertEquals(AlarmManager.RTC_WAKEUP, countdown.getType())
            assertTrue(countdown.isAllowWhileIdle)

            clock.now = Instant.parse("2026-12-16T13:30:00Z")
            scheduler.reschedule()
            assertEquals(Instant.parse("2026-12-16T14:30:00Z").toEpochMilliseconds(), alarm(AlarmKind.COUNTDOWN)!!.triggerAtMs)

            clock.now = Instant.parse("2026-12-16T18:00:00Z")
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.COUNTDOWN))
        }

    /** It only moves the needle, which nobody sees while the device sleeps. */
    @Test
    fun needleMovesWhileACountdownIsShownAndNeverWakesTheDevice() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            homeWithTodaysSchedule()
            switchCountdownOn()
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.COUNTDOWN_TICK))

            clock.now = Instant.parse("2026-12-16T13:31:00Z")
            scheduler.reschedule()

            val tick = alarm(AlarmKind.COUNTDOWN_TICK)!!
            assertEquals(Instant.parse("2026-12-16T13:45:00Z").toEpochMilliseconds(), tick.triggerAtMs)
            assertEquals(AlarmManager.RTC, tick.getType())
            assertFalse(tick.isAllowWhileIdle)

            clock.now = Instant.parse("2026-12-16T18:00:00Z")
            scheduler.reschedule()
            assertNull(alarm(AlarmKind.COUNTDOWN_TICK))
        }

    @Test
    @Config(sdk = [34])
    fun needleHasNoAlarmBelowAndroid16() =
        runTest {
            homeWithTodaysSchedule()
            switchCountdownOn()
            clock.now = Instant.parse("2026-12-16T13:31:00Z")

            scheduler.reschedule()

            assertNotNull(alarm(AlarmKind.COUNTDOWN))
            assertNull(alarm(AlarmKind.COUNTDOWN_TICK))
        }

    private fun setBucket(bucket: Int) =
        shadowOf(application.getSystemService(UsageStatsManager::class.java)).setCurrentAppStandbyBucket(bucket)

    /** Without exact alarms the stages of the alerts need the alarms that Android leaves an app outside the Active bucket. */
    @Test
    fun needleLeavesTheAlarmsToTheAlerts() =
        runTest {
            homeWithTodaysSchedule()
            switchCountdownOn()
            clock.now = Instant.parse("2026-12-16T13:31:00Z")

            val moves =
                listOf(
                    false to UsageStatsManager.STANDBY_BUCKET_ACTIVE,
                    false to UsageStatsManager.STANDBY_BUCKET_WORKING_SET,
                    false to UsageStatsManager.STANDBY_BUCKET_RARE,
                    true to UsageStatsManager.STANDBY_BUCKET_WORKING_SET,
                ).map { (exactAllowed, bucket) ->
                    ShadowAlarmManager.setCanScheduleExactAlarms(exactAllowed)
                    setBucket(bucket)
                    scheduler.reschedule()
                    alarm(AlarmKind.COUNTDOWN_TICK) != null
                }

            assertEquals(listOf(true, false, false, true), moves)
        }

    /** Android gives an app in the Rare bucket one alarm an hour, and the heads-up is the one that must not be late. */
    @Test
    fun countdownLeavesTheOnlyAlarmToTheHeadsUp() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            setBucket(UsageStatsManager.STANDBY_BUCKET_RARE)
            homeWithTodaysSchedule()
            switchCountdownOn()
            clock.now = Instant.parse("2026-12-16T13:15:00Z")

            scheduler.reschedule()

            assertNotNull(alarm(AlarmKind.HEADS_UP))
            assertNull(alarm(AlarmKind.COUNTDOWN))

            scheduler.warn(until = headsUpAt)

            assertNull(alarm(AlarmKind.HEADS_UP))
            assertEquals(Instant.parse("2026-12-16T13:30:00Z").toEpochMilliseconds(), alarm(AlarmKind.COUNTDOWN)!!.triggerAtMs)
        }

    @Test
    fun countdownIsArmedWhenTheNextHeadsUpIsFarOff() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            setBucket(UsageStatsManager.STANDBY_BUCKET_RARE)
            ScheduleStore(db, clock).apply(
                version(
                    today,
                    LocalDateTime(2026, 12, 16, 8, 0),
                    "3.1" to listOf(TimeRange(870, 960), TimeRange(1260, 1380)),
                ).groupSchedules(),
            )
            places.add("Дім", "loe", "3.1", changeAlerts = true, headsUpMinutes = 30, countdown = true)

            scheduler.reschedule()

            // The outage of 14:30 has been warned about; the next heads-up is due at 20:30.
            assertEquals(Instant.parse("2026-12-16T12:30:00Z").toEpochMilliseconds(), alarm(AlarmKind.COUNTDOWN)!!.triggerAtMs)
        }

    @Test
    fun dueAtExtraIsTarget() =
        runTest {
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            homeWithTodaysSchedule()

            scheduler.reschedule()

            val intent = alarm(AlarmKind.HEADS_UP)!!.intent
            assertEquals(headsUpAt.toEpochMilliseconds(), intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
            assertEquals(AlarmKind.HEADS_UP.name, intent.getStringExtra(AlarmKind.EXTRA_KIND))
            assertEquals(AlarmReceiver::class.java.name, intent.component?.className)
        }
}
