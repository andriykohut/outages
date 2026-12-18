package party.orlyk.outages.push

import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.api.PushType
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.di.AppGraph
import party.orlyk.outages.testing.HOME_TODAY
import party.orlyk.outages.testing.MutableClock
import party.orlyk.outages.testing.TestOutagesApp
import party.orlyk.outages.testing.pushPayload
import java.io.OutputStream
import java.io.PrintStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(application = TestOutagesApp::class)
class DebugPushReceiverTest {
    private val app = ApplicationProvider.getApplicationContext<OutagesApp>()
    private val today = LocalDate(2026, 12, 16)

    /**
     * The work that the application queued when it started would read the network, so it is cancelled, and the work
     * queued from here on goes to a WorkManager that runs nothing by itself.
     */
    @Before
    fun setUp() {
        val startedByTheApplication = WorkManagerImpl.getInstance(app)
        startedByTheApplication.cancelAllWork().result.get()
        startedByTheApplication.closeDatabase()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        app.graph = createGraphFactory<AppGraph.Factory>().create(app, MutableClock(Instant.parse("2026-12-16T12:05:00Z")))
    }

    @After
    fun tearDown() {
        app.graph.database.close()
        WorkManagerImpl.getInstance(app).closeDatabase()
        WorkManagerImpl.setDelegate(null)
    }

    @Test
    fun onlyTheAdbShellMaySendIt() {
        val receiver = app.packageManager.getReceiverInfo(ComponentName(app, DebugPushReceiver::class.java), 0)

        assertTrue(receiver.exported)
        assertEquals("android.permission.DUMP", receiver.permission)
    }

    @Test
    fun appliesThePushItCarries() {
        val payload = pushPayload(PushType.PUBLISHED, today, LocalDateTime(2026, 12, 16, 14, 20), HOME_TODAY).toData().getValue("payload")

        withoutStderr {
            app.sendBroadcast(
                Intent(DebugPushReceiver.ACTION).setPackage(app.packageName).putExtra(DebugPushReceiver.EXTRA_PAYLOAD, payload),
            )
            shadowOf(Looper.getMainLooper()).idle()
        }

        assertEquals(HOME_TODAY, storedRanges())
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

    /** The receiver works on a background thread after it returns, so the row appears some time after the broadcast. */
    private fun storedRanges(): List<TimeRange>? =
        runBlocking {
            withTimeout(10.seconds) {
                var ranges =
                    app.graph.database
                        .groupDayDao()
                        .find("loe", today, "3.1")
                        ?.ranges
                while (ranges == null) {
                    delay(20)
                    ranges =
                        app.graph.database
                            .groupDayDao()
                            .find("loe", today, "3.1")
                            ?.ranges
                }
                ranges
            }
        }
}
