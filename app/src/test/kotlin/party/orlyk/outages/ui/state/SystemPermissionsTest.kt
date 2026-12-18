package party.orlyk.outages.ui.state

import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SystemPermissionsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val permissions = AndroidSystemPermissions(context)

    @Test
    fun notificationsFollowTheSystem() {
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

        notifications.setNotificationsEnabled(false)
        assertEquals(false, permissions.notificationsEnabled())

        notifications.setNotificationsEnabled(true)
        assertEquals(true, permissions.notificationsEnabled())
    }
}
