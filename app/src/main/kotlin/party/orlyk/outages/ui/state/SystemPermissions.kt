package party.orlyk.outages.ui.state

import android.app.AlarmManager
import android.content.Context
import androidx.core.app.AlarmManagerCompat
import androidx.core.app.NotificationManagerCompat

/** What the user has allowed the app to do, which the settings screen reports and links to the system settings for. */
interface SystemPermissions {
    /**
     * Whether the app may schedule exact alarms; without it, heads-ups arrive up to about 5 minutes late, or up to 65
     * minutes early when the app is seldom opened.
     */
    fun canScheduleExactAlarms(): Boolean

    /** Whether notifications from the app are allowed at all. */
    fun notificationsEnabled(): Boolean
}

/** [SystemPermissions] as the system reports them now. */
class AndroidSystemPermissions(
    private val context: Context,
) : SystemPermissions {
    override fun canScheduleExactAlarms(): Boolean =
        AlarmManagerCompat.canScheduleExactAlarms(context.getSystemService(AlarmManager::class.java))

    override fun notificationsEnabled(): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()
}
