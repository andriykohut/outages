package party.orlyk.outages.notify

import android.content.Context
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import party.orlyk.outages.R

/** The notification channels, which the user tunes one by one in the system settings. */
@Suppress("ktlint:standard:property-naming")
object Channels {
    const val CHANGES = "changes"
    const val PUBLISHED = "published"
    const val HEADS_UP = "heads_up"
    const val SUMMARY = "summary"
    const val POWER_BACK = "power_back"
    const val COUNTDOWN = "countdown"

    /**
     * Creates the six channels. Calling it again leaves the importance the user chose and renames the channels in the
     * current language, so the app calls it on every start.
     */
    fun create(context: Context) {
        fun channel(
            id: String,
            importance: Int,
            name: Int,
        ) = NotificationChannelCompat.Builder(id, importance).setName(context.getString(name)).build()

        // Pinned for hours and updated all along, so it makes no sound of its own: the heads-up does.
        val countdown =
            NotificationChannelCompat
                .Builder(COUNTDOWN, NotificationManagerCompat.IMPORTANCE_DEFAULT)
                .setName(context.getString(R.string.channel_countdown))
                .setSound(null, null)
                .setVibrationEnabled(false)
                .setShowBadge(false)
                .build()

        NotificationManagerCompat.from(context).createNotificationChannelsCompat(
            listOf(
                channel(CHANGES, NotificationManagerCompat.IMPORTANCE_DEFAULT, R.string.channel_changes),
                channel(PUBLISHED, NotificationManagerCompat.IMPORTANCE_DEFAULT, R.string.channel_published),
                channel(HEADS_UP, NotificationManagerCompat.IMPORTANCE_HIGH, R.string.channel_heads_up),
                channel(SUMMARY, NotificationManagerCompat.IMPORTANCE_LOW, R.string.channel_summary),
                channel(POWER_BACK, NotificationManagerCompat.IMPORTANCE_DEFAULT, R.string.channel_power_back),
                countdown,
            ),
        )
    }
}
