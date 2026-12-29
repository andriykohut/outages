package party.orlyk.outages.ui.screens

import android.Manifest
import android.app.LocaleManager
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import party.orlyk.outages.MainActivity
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.data.groupSchedules
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.version
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

/**
 * The app as the user walks through it: the real activity, graph and database, at the mockups' 14:05 in Kyiv, on a
 * screen tall enough to show each screen whole, because a key below the fold cannot be clicked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestOutagesApp::class, qualifiers = "uk-w360dp-h900dp-xhdpi")
class NavigationTest {
    private val app = ApplicationProvider.getApplicationContext<OutagesApp>()
    private val refusedRequests = AtomicInteger()

    /**
     * Runs before the activity starts. Background work would read the schedule from the network, so the work the
     * application queued when it started is cancelled, and everything queued from here on goes to a WorkManager that
     * runs nothing by itself. Every database is closed when its use ends: an open one makes Robolectric log when it
     * is collected. The graph's HTTP client asks [ProxySelector] where to connect, and is sent to a port on which
     * nothing listens, so that no test reads the real server.
     */
    @get:Rule(order = 0)
    val environment =
        object : ExternalResource() {
            private val systemProxies = ProxySelector.getDefault()

            override fun before() {
                ProxySelector.setDefault(
                    object : ProxySelector() {
                        override fun select(uri: URI): List<Proxy> {
                            refusedRequests.incrementAndGet()
                            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", 1)))
                        }

                        override fun connectFailed(
                            uri: URI,
                            address: SocketAddress,
                            cause: IOException,
                        ) = Unit
                    },
                )
                val startedByTheApplication = WorkManagerImpl.getInstance(app)
                startedByTheApplication.cancelAllWork().result.get()
                startedByTheApplication.closeDatabase()
                WorkManagerTestInitHelper.initializeTestWorkManager(app)
                app.graph = createGraphFactory<AppGraph.Factory>().create(app, MutableClock(Instant.parse("2026-12-16T12:05:00Z")))
            }

            override fun after() {
                ProxySelector.setDefault(systemProxies)
                app.graph.database.close()
                WorkManagerImpl.getInstance(app).closeDatabase()
                WorkManagerImpl.setDelegate(null)
            }
        }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun addFirstPlaceFlow() {
        addPlace(group = "3.1")

        compose.onNode(hasText("Дім") and hasClickAction()).assertExists()
    }

    @Test
    fun firstPlaceAsksForNotifications() {
        addPlace(group = "3.1")

        val request = shadowOf(compose.activity).lastRequestedPermission
        assertContentEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), request?.requestedPermissions)
    }

    @Test
    fun firstPlaceOffersExactAlarms() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)

        addPlace(group = "3.1")
        waitFor("Точні попередження")
        click("Дозволити")

        val started = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, started.action)
        assertEquals("package:${app.packageName}", started.dataString)
        compose.onAllNodesWithText("Точні попередження").assertCountEquals(0)
    }

    @Test
    fun exactAlarmsAreNotOfferedWhenTheyAreAllowed() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)

        addPlace(group = "3.1")

        compose.waitForIdle()
        compose.onAllNodesWithText("Точні попередження").assertCountEquals(0)
    }

    @Suppress("DEPRECATION") // The only way to answer a permission request that the activity itself made.
    @Test
    fun exactAlarmsAreNotOfferedWhenNotificationsAreRefused() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        addPlace(group = "3.1")

        val request = shadowOf(compose.activity).lastRequestedPermission
        compose.activityRule.scenario.onActivity {
            it.onRequestPermissionsResult(
                request.requestCode,
                request.requestedPermissions,
                intArrayOf(PackageManager.PERMISSION_DENIED),
            )
        }

        compose.waitForIdle()
        compose.onAllNodesWithText("Точні попередження").assertCountEquals(0)
    }

    @Test
    fun anotherPlaceDoesNotAskForNotifications() {
        addHome()

        addPlace(group = "2.1")

        assertNull(shadowOf(compose.activity).lastRequestedPermission)
    }

    @Test
    fun tappingCardOpensPlace() {
        addHome()

        openHome()

        compose.onNode(hasText("Дім") and isHeading()).assertExists()
        compose.onNodeWithContentDescription("Редагувати").assertExists()
    }

    @Test
    fun deepLinkOpensPlace() {
        val id = addHome()
        // The rule started the activity as the launcher does; a second one beside it would double every node.
        compose.activityRule.scenario.close()

        ActivityScenario.launch<MainActivity>(placeIntent(id)).use { scenario ->
            waitFor("Редагувати", description = true)
            compose.onNode(hasText("Дім") and isHeading()).assertExists()

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }

            waitFor("Налаштування", description = true)
            compose.onNodeWithContentDescription("Редагувати").assertDoesNotExist()
        }
    }

    @Test
    fun relaunchFromHistoryIgnoresDeepLink() {
        val id = addHome()
        compose.activityRule.scenario.close()

        val fromHistory = placeIntent(id).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(fromHistory).use {
            waitFor("Налаштування", description = true)
            compose.onNodeWithContentDescription("Редагувати").assertDoesNotExist()
        }
    }

    @Test
    fun newIntentOpensPlaceOverMain() {
        val id = addHome()
        click("Додати місце")
        waitFor("Оберіть область")

        compose.activityRule.scenario.onActivity {
            InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, placeIntent(id))
        }

        waitFor("Редагувати", description = true)
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        waitFor("Налаштування", description = true)
    }

    /**
     * What Android does when a notification is tapped after the process has died: it restores the activity with the
     * screen that was open, and hands it the new intent before the activity has drawn anything.
     */
    @Test
    fun newIntentBeforeTheFirstFrameOpensPlace() {
        val id = addHome()
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()
        waitFor("Категорії сповіщень")
        val saved = Bundle()
        compose.activityRule.scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(it, saved) }
        compose.activityRule.scenario.close()

        val restored =
            Robolectric
                .buildActivity(MainActivity::class.java)
                .create(saved)
                .start()
                .restoreInstanceState(saved)
        restored.newIntent(placeIntent(id)).resume().visible()

        waitFor("Редагувати", description = true)
        restored.get().onBackPressedDispatcher.onBackPressed()
        waitFor("Налаштування", description = true)
        restored.pause().stop().destroy()
    }

    @Test
    fun editAndDelete() {
        addHome()
        openHome()
        compose.onNodeWithContentDescription("Редагувати").performClick()

        click("Видалити місце")
        click("Видалити")

        waitFor("Додайте перше місце")
        compose.onAllNodesWithText("Дім").assertCountEquals(0)
    }

    @Test
    fun editorPopsWhenEditedPlaceIsDeleted() {
        val id = addHome()
        openHome()
        compose.onNodeWithContentDescription("Редагувати").performClick()
        waitFor("Сповіщати про зміни графіка")

        runBlocking { app.graph.placeRepository.delete(id) }

        waitFor("Додайте перше місце")
        compose.onAllNodesWithText("Сповіщати про зміни графіка").assertCountEquals(0)
    }

    @Test
    fun historyOpensFromThePlace() {
        addHome()
        openHome()

        click("Історія та статистика")

        waitFor("Зміни графіка")
        compose.onNodeWithText("Зміни графіка").assertIsSelected()
        compose.onNodeWithText("Дім · 3.1").assertIsDisplayed()
        click("Статистика")
        compose.onNodeWithText("Статистика").assertIsSelected()
        compose.activityRule.scenario.recreate()
        waitFor("Статистика")
        compose.onNodeWithText("Статистика").assertIsSelected()

        compose.onNodeWithContentDescription("Назад").performClick()

        waitFor("Редагувати", description = true)
    }

    @Test
    fun historyWithoutAServerOffersToTryAgain() {
        addHome()
        openHome()

        click("Історія та статистика")

        waitFor("Не вдалося отримати історію")
        val requests = refusedRequests.get()
        click("Спробувати ще раз")
        compose.waitUntil(5_000) {
            // The request is made by work on the main looper, which only runs while the rule waits for idleness.
            compose.waitForIdle()
            refusedRequests.get() > requests
        }
        waitFor("Не вдалося отримати історію")
    }

    @Test
    fun historyClosesWhenItsPlaceIsDeleted() {
        val id = addHome()
        openHome()
        click("Історія та статистика")
        waitFor("Зміни графіка")

        runBlocking { app.graph.placeRepository.delete(id) }

        waitFor("Додайте перше місце")
        compose.onAllNodesWithText("Зміни графіка").assertCountEquals(0)
    }

    @Test
    fun editorTakesOnlyAsMuchOfANameAsItCanSave() {
        addHome()
        openHome()
        compose.onNodeWithContentDescription("Редагувати").performClick()
        waitFor("Готово")

        compose.onNode(hasSetTextAction()).performTextReplacement("я".repeat(50))

        compose.onNode(hasSetTextAction()).assertTextContains("я".repeat(40))
        compose.onNodeWithText("Готово").assertIsEnabled()
    }

    @Test
    fun switchesAreAccessible() {
        addHome()
        openHome()
        compose.onNodeWithContentDescription("Редагувати").performClick()
        waitFor("Сповіщати про зміни графіка")

        // The row and its title are one switch: a separate switch at the end of a plain row would leave the title without a state.
        val row = compose.onNodeWithText("Сповіщати про зміни графіка")
        row.assert(isToggleable()).assertIsOn()

        compose.onNodeWithText("Сповіщати про зміни графіка", useUnmergedTree = true).performClick()

        row.assertIsOff()
    }

    @Test
    fun settingsOpenAndroidsNotificationSettings() {
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()
        click("Категорії сповіщень")

        val started = shadowOf(app).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, started.action)
        assertEquals(app.packageName, started.getStringExtra(Settings.EXTRA_APP_PACKAGE))

        compose.onNodeWithContentDescription("Назад").performClick()

        waitFor("Додайте перше місце")
    }

    @Test
    fun settingsChangeTheLanguageOfTheApp() {
        val languages = app.getSystemService(LocaleManager::class.java)
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()

        click("English")

        compose.onNodeWithText("English").assertIsSelected()
        assertEquals(LocaleList.forLanguageTags("en"), languages.applicationLocales)
    }

    @Test
    fun settingsOpenThePrivacyPolicy() {
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()
        click("Приватність")

        val started = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("https://github.com/andriykohut/outages/blob/main/PRIVACY.md", started.dataString)
    }

    @Test
    fun settingsAskForNotificationsWhenTheyAreOff() {
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()

        click("Сповіщення вимкнено")

        val request = shadowOf(compose.activity).lastRequestedPermission
        assertContentEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), request?.requestedPermissions)
    }

    @Test
    fun settingsQuietHoursChipsHaveAccessibleLabels() {
        waitFor("Налаштування", description = true)
        compose.onNodeWithContentDescription("Налаштування").performClick()
        waitFor("з 23:00", description = true)

        compose.onNode(hasContentDescription("з 23:00") and hasClickAction()).assertExists()
        compose.onNode(hasContentDescription("до 07:00") and hasClickAction()).assertExists()

        compose.onNodeWithContentDescription("з 23:00").performClick()
        waitFor("Початок тихих годин")
    }

    @Test
    fun flowScreensWithoutADraftAreDropped() {
        click("Додати місце")
        waitFor("Оберіть область")

        // What a new process finds: the saved back stack, and view models that start empty.
        compose.activityRule.scenario.onActivity { it.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()

        waitFor("Додайте перше місце")
        compose.onAllNodesWithText("Оберіть область").assertCountEquals(0)
    }

    @Test
    fun pickingAKyivGroupScrollsToNext() {
        click("Додати місце")
        click("ДТЕК Київські електромережі")

        pickAndSeeNext("5.1")
        scrollBackUp()
        pickAndSeeNext("6.1")
        // The same key again: nothing on the screen changes, and the tap still brings the button back.
        scrollBackUp()
        pickAndSeeNext("6.1")
    }

    @Test
    fun openingTheGroupsOfASavedPlaceStaysAtTheTop() {
        runBlocking {
            app.graph.placeRepository.add("Дім", "dtek-kem", "60.1", changeAlerts = true, headsUpMinutes = 30)
        }
        openHome()
        compose.onNodeWithContentDescription("Редагувати").performClick()
        click("Група")

        waitFor("Група 60.1 сьогодні")
        compose.waitForIdle()

        compose.onNodeWithText("Оберіть групу").assertIsDisplayed()
        compose.onNodeWithText("Далі").assertIsNotDisplayed()
    }

    private fun pickAndSeeNext(group: String) {
        click(group)
        waitFor("Група $group сьогодні")
        compose.waitForIdle()

        compose.onNodeWithText("Група $group сьогодні").assertIsDisplayed()
        compose.onNodeWithText("Далі").assertIsDisplayed()
    }

    private fun scrollBackUp() {
        compose.onNodeWithText("Оберіть групу").performScrollTo()
        compose.onNodeWithText("Далі").assertIsNotDisplayed()
    }

    /** Walks the flow of a new place in [group] under the name the app proposes, and waits for the place's card. */
    private fun addPlace(group: String) {
        click("Додати місце")
        click("Львівська область")
        click(group)
        click("Далі")
        click("Готово")
        waitFor("група $group")
    }

    /** Stores today's schedule of group 3.1 and the place «Дім» in it, and returns the place's id. */
    private fun addHome(): Long =
        runBlocking {
            val today = version(LocalDate(2026, 12, 16), LocalDateTime(2026, 12, 15, 21, 32), "3.1" to HOME_TODAY)
            app.graph.scheduleStore.apply(today.groupSchedules())
            app.graph.placeRepository.add("Дім", LoeSource.INFO.id, "3.1", changeAlerts = true, headsUpMinutes = 30)
        }

    private fun openHome() {
        waitFor("Дім")
        compose.onNode(hasText("Дім") and hasClickAction()).performClick()
        waitFor("Редагувати", description = true)
    }

    private fun placeIntent(id: Long) = Intent(app, MainActivity::class.java).putExtra(MainActivity.EXTRA_PLACE_ID, id)

    private fun click(text: String) {
        waitFor(text)
        compose.onNodeWithText(text).performClick()
    }

    /** Waits for the one node with [text], or with that content description: the data behind a screen loads off the main thread. */
    private fun waitFor(
        text: String,
        description: Boolean = false,
    ) = compose.waitUntilExactlyOneExists(if (description) hasContentDescription(text) else hasText(text), timeoutMillis = 5_000)
}
