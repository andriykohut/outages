package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.PackageManager
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowNotificationManager
import party.orlyk.outages.MainActivity
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.R
import party.orlyk.outages.alarm.Countdown
import party.orlyk.outages.alarm.CountdownEvent
import party.orlyk.outages.alarm.CountdownReceiver
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.status.Outage
import party.orlyk.outages.sync.SourceList
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "uk")
class NotifierTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val application = ApplicationProvider.getApplicationContext<Application>()
    private val clock = MutableClock(Instant.parse("2026-12-16T12:05:00Z"))
    private val manager = application.getSystemService(NotificationManager::class.java)
    private val today = LocalDate(2026, 12, 16)
    private val home = place(7, "Дім", "3.1")

    private lateinit var notifier: Notifier

    @Before
    fun setUp() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val settings = SettingsStore(PreferenceDataStoreFactory.create(produceFile = { tmp.newFile("t.preferences_pb") }))
        notifier = Notifier(application, settings, clock, DeviceZone { Kyiv.zone }, application.resources)
    }

    private val posted: List<Notification> get() = shadowOf(manager).allNotifications

    private val reschedule = listOf(TimeRange(360, 570), TimeRange(1020, 1230))

    @Test
    fun channelsCreated() {
        Channels.create(application)

        val channels = manager.notificationChannels.associateBy { it.id }
        assertEquals(setOf("changes", "published", "heads_up", "summary", "power_back", "countdown"), channels.keys)
        assertEquals(
            "Зміни графіка" to NotificationManager.IMPORTANCE_DEFAULT,
            channels.getValue(Channels.CHANGES).let {
                it.name to
                    it.importance
            },
        )
        assertEquals(
            "Опублікований графік" to NotificationManager.IMPORTANCE_DEFAULT,
            channels.getValue(Channels.PUBLISHED).let { it.name to it.importance },
        )
        assertEquals(
            "Попередження про відключення" to NotificationManager.IMPORTANCE_HIGH,
            channels.getValue(Channels.HEADS_UP).let { it.name to it.importance },
        )
        val countdown = channels.getValue(Channels.COUNTDOWN)
        assertEquals("Відлік до відключення" to NotificationManager.IMPORTANCE_DEFAULT, countdown.name to countdown.importance)
        assertNull(countdown.sound)
        assertFalse(countdown.shouldVibrate())
        assertEquals(
            "Світло повернулося" to NotificationManager.IMPORTANCE_DEFAULT,
            channels.getValue(Channels.POWER_BACK).let { it.name to it.importance },
        )
        assertEquals(
            "Ранкове зведення" to NotificationManager.IMPORTANCE_LOW,
            channels.getValue(Channels.SUMMARY).let {
                it.name to
                    it.importance
            },
        )
    }

    @Test
    @Config(qualifiers = "en")
    fun channelNamesInEnglish() {
        Channels.create(application)

        assertEquals(
            listOf("Schedule changes", "Published schedule", "Outage heads-ups", "Morning summary", "Power back", "Outage countdown"),
            listOf(
                Channels.CHANGES,
                Channels.PUBLISHED,
                Channels.HEADS_UP,
                Channels.SUMMARY,
                Channels.POWER_BACK,
                Channels.COUNTDOWN,
            ).map { manager.getNotificationChannel(it).name },
        )
    }

    @Test
    @Config(application = TestOutagesApp::class)
    fun theApplicationCreatesChannelsOnStart() {
        val manager = ApplicationProvider.getApplicationContext<OutagesApp>().getSystemService(NotificationManager::class.java)

        assertEquals(6, manager.notificationChannels.size)
    }

    @Test
    fun contentIntentOpensPlace() =
        runTest {
            notifier.postChange(home, today, HOME_TODAY, reschedule)

            val intent = shadowOf(posted.single().contentIntent).savedIntent
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            assertEquals(home.id, intent.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
        }

    @Test
    fun contentIntentIsImmutableAndKeepsTheLatestExtras() =
        runTest {
            notifier.postChange(home, today, HOME_TODAY, reschedule)

            assertEquals(PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, shadowOf(posted.single().contentIntent).flags)
        }

    @Test
    fun contentIntentsOfTwoPlacesAreDistinct() =
        runTest {
            val other = place(8, "Мама", "3.1")

            notifier.postChange(home, today, HOME_TODAY, reschedule)
            notifier.postChange(other, today, HOME_TODAY, reschedule)

            val intents = posted.map { shadowOf(it.contentIntent) }
            assertEquals(setOf(7L, 8L), intents.map { it.savedIntent.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1) }.toSet())
            assertEquals(2, intents.map { it.requestCode }.toSet().size)
        }

    @Test
    fun everyNotificationClosesOnTapAndUsesTheStatusIcon() =
        runTest {
            notifier.postChange(home, today, HOME_TODAY, reschedule)

            val n = posted.single()
            assertEquals(Notification.FLAG_AUTO_CANCEL, n.flags and Notification.FLAG_AUTO_CANCEL)
            assertEquals(R.drawable.ic_stat_bolt, n.smallIcon.resId)
        }

    @Test
    fun disabledNotificationsPostNothing() =
        runTest {
            shadowOf(manager).setNotificationsEnabled(false)

            notifier.postChange(home, today, HOME_TODAY, reschedule)

            assertEquals(0, shadowOf(manager).size())
        }

    @Test
    fun deniedPostNotificationsPermissionPostsNothing() =
        runTest {
            shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

            notifier.postChange(home, today, HOME_TODAY, reschedule)

            assertEquals(0, shadowOf(manager).size())
        }

    @Test
    fun aPublishedAlertThatIsNotPostedKeepsTheChangeAlert() =
        runTest {
            notifier.postChange(home, today, HOME_TODAY, reschedule)
            shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

            notifier.postPublished(home, today, HOME_TODAY)

            assertEquals(Channels.CHANGES, posted.single().channelId)
        }

    @Test
    @Config(shadows = [RevokedNotificationManager::class])
    fun aPermissionRevokedAfterTheChecksPostsNothingAndDoesNotThrow() =
        runTest {
            notifier.postChange(home, today, HOME_TODAY, reschedule)

            assertEquals(0, shadowOf(manager).size())
        }

    @Test
    fun publishedTitlesTheDayRelativeToKyivToday() =
        runTest {
            notifier.postPublished(home, today, HOME_TODAY)
            notifier.postPublished(home, LocalDate(2026, 12, 17), HOME_TOMORROW)

            assertEquals(
                setOf("Дім · 3.1: графік на сьогодні", "Дім · 3.1: графік на завтра"),
                posted.map { it.extras.getString(Notification.EXTRA_TITLE) }.toSet(),
            )
            assertEquals(setOf(Channels.PUBLISHED), posted.map { it.channelId }.toSet())
        }

    @Test
    fun headsUpUsesItsChannel() =
        runTest {
            val outage = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

            notifier.postHeadsUp(home, outage)

            val n = posted.single()
            assertEquals("Дім · 3.1: світло вимкнуть о 16:30", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Без світла з 16:30 до 20:00", n.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(Channels.HEADS_UP, n.channelId)
            assertEquals(home.id, shadowOf(n.contentIntent).savedIntent.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
        }

    @Test
    fun powerBackUsesItsChannelAndReplacesEarlierOneOnTheSameDay() =
        runTest {
            notifier.postPowerBack(home, LocalDateTime(2026, 12, 16, 9, 30))
            notifier.postPowerBack(home, LocalDateTime(2026, 12, 16, 20, 0))

            val n = posted.single()
            assertEquals("Дім · 3.1: за графіком світло вже є", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals("Відключення закінчилося о 20:00", n.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(Channels.POWER_BACK, n.channelId)
            assertEquals(home.id, shadowOf(n.contentIntent).savedIntent.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
        }

    private val evening = Outage(LocalDateTime(2026, 12, 16, 16, 30), LocalDateTime(2026, 12, 16, 20, 0))

    private fun showCountdowns(
        at: String,
        started: Boolean,
        vararg places: Place = arrayOf(home),
    ) = notifier.showCountdowns(
        Instant.parse(at),
        places.map { Countdown(it.id, evening, started) },
        listOf(home, place(8, "Мама", "3.1")).map { PlaceDays(it, HOME_TODAY, null) },
    )

    private fun bar(notification: Notification) =
        Notification.Builder.recoverBuilder(application, notification).style as Notification.ProgressStyle

    @Test
    fun countdownBeforeTheOutage() {
        showCountdowns("2026-12-16T13:45:00Z", started = false)

        val n = posted.single()
        assertEquals("Світло вимкнуть о 16:30", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Дім · 3.1 · з 16:30 до 20:00", n.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(Channels.COUNTDOWN, n.channelId)
        assertEquals(Instant.parse("2026-12-16T14:30:00Z").toEpochMilliseconds(), n.`when`)
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertEquals(Notification.FLAG_ONGOING_EVENT, n.flags and Notification.FLAG_ONGOING_EVENT)
        assertEquals(0, n.flags and Notification.FLAG_AUTO_CANCEL)
        assertEquals(50.minutes.inWholeMilliseconds, n.timeoutAfter)
        assertEquals(Notification.VISIBILITY_PUBLIC, n.visibility)
        assertEquals(home.id, shadowOf(n.contentIntent).savedIntent.getLongExtra(MainActivity.EXTRA_PLACE_ID, -1))
    }

    @Test
    fun countdownDuringTheOutage() {
        showCountdowns("2026-12-16T16:00:00Z", started = true)

        val n = posted.single()
        assertEquals("Світло повернеться о 20:00", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("Дім · 3.1 · за графіком", n.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(Instant.parse("2026-12-16T18:00:00Z").toEpochMilliseconds(), n.`when`)
        assertEquals(2.hours.inWholeMilliseconds, n.timeoutAfter)
    }

    @Test
    fun countdownShowsTheDayWithTheNeedleAtNow() {
        showCountdowns("2026-12-16T13:45:00Z", started = false)

        val bar = bar(posted.single())
        assertEquals(listOf(360, 210, 420, 210, 240), bar.progressSegments.map { it.length })
        assertEquals(945, bar.progress)
        assertEquals(R.drawable.ic_countdown_needle, bar.progressTrackerIcon?.resId)
    }

    @Test
    fun countdownCanBecomeALiveUpdate() {
        showCountdowns("2026-12-16T13:45:00Z", started = false)

        val requested =
            application.packageManager
                .getPackageInfo(application.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                .orEmpty()
                .toSet()
        assertTrue(Manifest.permission.POST_PROMOTED_NOTIFICATIONS in requested)
        assertTrue(posted.single().hasPromotableCharacteristics())
    }

    @Test
    fun countdownCanBePutAway() {
        showCountdowns("2026-12-16T13:45:00Z", started = false)

        val n = posted.single()
        val hide = shadowOf(n.actions.single().actionIntent)
        val removed = shadowOf(n.deleteIntent)
        assertEquals("Прибрати", n.actions.single().title)
        assertEquals(
            listOf(CountdownEvent.HIDE.name, CountdownEvent.REMOVED.name),
            listOf(hide.savedIntent.action, removed.savedIntent.action),
        )
        assertEquals(
            setOf<String?>(CountdownReceiver::class.java.name),
            setOf(hide.savedIntent.component?.className, removed.savedIntent.component?.className),
        )
        assertEquals(PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT, hide.flags)
    }

    @Test
    fun showCountdownsTakesDownTheRest() =
        runTest {
            val other = place(8, "Мама", "3.1")
            notifier.postHeadsUp(home, evening)
            showCountdowns("2026-12-16T14:15:00Z", started = false, home, other)
            assertEquals(3, posted.size)

            showCountdowns("2026-12-16T14:16:00Z", started = false, other)

            assertEquals(
                setOf("Дім · 3.1: світло вимкнуть о 16:30", "Світло вимкнуть о 16:30"),
                posted.map { it.extras.getString(Notification.EXTRA_TITLE) }.toSet(),
            )
            assertEquals(
                listOf("Мама · 3.1 · з 16:30 до 20:00"),
                posted.filter { it.channelId == Channels.COUNTDOWN }.map { it.extras.getString(Notification.EXTRA_TEXT) },
            )
        }

    @Test
    @Config(sdk = [30])
    fun countdownHasNoBarBelowAndroid16() {
        showCountdowns("2026-12-16T13:45:00Z", started = false)

        val n = posted.single()
        assertEquals("Світло вимкнуть о 16:30", n.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertNull(n.extras.getString(Notification.EXTRA_TEMPLATE))
    }

    @Test
    fun countdownIsNotPostedWithoutThePermission() {
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        showCountdowns("2026-12-16T13:45:00Z", started = false)

        assertEquals(0, shadowOf(manager).size())
    }

    @Test
    fun summaryHasNoPlaceAndTheFixedId() =
        runTest {
            val work = place(8, "Робота", "2.1")

            notifier.postSummary(
                listOf(
                    PlaceDays(home, HOME_TODAY, null, todayPossible = WORK_TODAY),
                    PlaceDays(work, WORK_TODAY, null),
                    PlaceDays(place(9, "Дача", "2.3", sourceId = "kherson"), emptyList(), null, todayPossible = HOME_TODAY),
                ),
                sources = SourceList.BuiltIn + KhersonSource.INFO,
            )

            val n = posted.single()
            assertEquals(Channels.SUMMARY, n.channelId)
            assertEquals("Сьогодні без світла", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(
                "Дім · 3.1 — 06:00–09:30, 16:30–20:00\nРобота · 2.1 — 09:30–12:30, 18:30–20:30\n" +
                    "Дача · 2.3 — можливо 06:00–09:30, 16:30–20:00",
                n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            )
            assertEquals(listOf(1), manager.activeNotifications.map { it.id })
            assertFalse(shadowOf(n.contentIntent).savedIntent.hasExtra(MainActivity.EXTRA_PLACE_ID))
        }

    @Test
    fun idsDifferByKindPlaceAndDate() {
        val ids =
            listOf(
                notificationId("change", 7, today),
                notificationId("published", 7, today),
                notificationId("change", 8, today),
                notificationId("change", 7, LocalDate(2026, 12, 17)),
            )

        assertEquals(4, ids.toSet().size)
        assertEquals("change:7:2026-12-16".hashCode(), ids[0])
        assertNotEquals(1, ids[0])
    }
}

/** A notification manager whose `notify` throws, as one does after the user revokes the permission mid-call. */
@Implements(NotificationManager::class)
class RevokedNotificationManager : ShadowNotificationManager() {
    @Implementation
    protected override fun notify(
        tag: String?,
        id: Int,
        notification: Notification,
    ): Unit = throw SecurityException("POST_NOTIFICATIONS revoked")
}
