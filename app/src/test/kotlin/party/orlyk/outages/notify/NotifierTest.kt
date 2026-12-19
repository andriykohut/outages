package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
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
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.status.Outage
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.HOME_TOMORROW
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.WORK_TODAY
import party.orlyk.outages.testing.place
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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
        assertEquals(setOf("changes", "published", "heads_up", "summary", "power_back"), channels.keys)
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
            listOf("Schedule changes", "Published schedule", "Outage heads-ups", "Morning summary", "Power back"),
            listOf(
                Channels.CHANGES,
                Channels.PUBLISHED,
                Channels.HEADS_UP,
                Channels.SUMMARY,
                Channels.POWER_BACK,
            ).map { manager.getNotificationChannel(it).name },
        )
    }

    @Test
    @Config(application = TestOutagesApp::class)
    fun theApplicationCreatesChannelsOnStart() {
        val manager = ApplicationProvider.getApplicationContext<OutagesApp>().getSystemService(NotificationManager::class.java)

        assertEquals(5, manager.notificationChannels.size)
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

    @Test
    fun summaryHasNoPlaceAndTheFixedId() =
        runTest {
            val work = place(8, "Робота", "2.1")

            notifier.postSummary(
                listOf(
                    PlaceDays(home, HOME_TODAY, null),
                    PlaceDays(work, WORK_TODAY, null),
                ),
            )

            val n = posted.single()
            assertEquals(Channels.SUMMARY, n.channelId)
            assertEquals("Сьогодні без світла", n.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(
                "Дім · 3.1 — 06:00–09:30, 16:30–20:00\nРобота · 2.1 — 09:30–12:30, 18:30–20:30",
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
