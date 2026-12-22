package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.MainActivity
import party.orlyk.outages.R
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.status.Outage
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.NotificationText
import party.orlyk.outages.text.changeNotification
import party.orlyk.outages.text.headsUpNotification
import party.orlyk.outages.text.placeLabel
import party.orlyk.outages.text.powerBackNotification
import party.orlyk.outages.text.publishedNotification
import party.orlyk.outages.text.summaryNotification
import kotlin.time.Clock

private const val Tag = "Notifier"
private const val KindChange = "change"
private const val KindPublished = "published"
private const val KindHeadsUp = "heads_up"
private const val KindPowerBack = "power_back"
private const val SummaryId = 1

/**
 * The id of the notification of [kind] for [placeId] on [date]. Posting again with the same id replaces the earlier
 * notification, so a newer change for a place and day takes the place of the one before it.
 */
fun notificationId(
    kind: String,
    placeId: Long,
    date: LocalDate,
): Int = "$kind:$placeId:$date".hashCode()

/**
 * Posts the app's notifications. Each one is posted silently during the quiet hours of the user's settings, on the
 * device's clock, and tapping it opens the place it is about, or only the app for the summary.
 *
 * Nothing is posted, and nothing is thrown, when notifications are off for the app or the notification permission is
 * missing or revoked.
 */
@Inject
@SingleIn(AppScope::class)
class Notifier(
    private val application: Application,
    private val settings: SettingsStore,
    private val clock: Clock,
    private val zone: DeviceZone,
    private val resources: Resources,
) {
    /** Tells the user that [place]'s ranges on [date] changed from [old] to [new]. */
    suspend fun postChange(
        place: Place,
        date: LocalDate,
        old: List<TimeRange>,
        new: List<TimeRange>,
    ) = post(Channels.CHANGES, notificationId(KindChange, place.id, date), place.id, resources.changeNotification(label(place), old, new))

    /** Tells the user that the schedule of [date] was published for [place] with [ranges]; the title says today, or tomorrow for a later date. */
    suspend fun postPublished(
        place: Place,
        date: LocalDate,
        ranges: List<TimeRange>,
    ) {
        val day = if (date > Kyiv.today(clock)) DayLabel.TOMORROW else DayLabel.TODAY
        post(
            Channels.PUBLISHED,
            notificationId(KindPublished, place.id, date),
            place.id,
            resources.publishedNotification(label(place), day, ranges),
        )
    }

    /** Warns the user that [outage] is about to start at [place]. */
    suspend fun postHeadsUp(
        place: Place,
        outage: Outage,
    ) = post(
        Channels.HEADS_UP,
        notificationId(KindHeadsUp, place.id, outage.start.date),
        place.id,
        resources.headsUpNotification(label(place), outage, Kyiv.today(clock)),
    )

    /** Takes down the warning of an outage that was to start at the place [placeId] on [date], if one is shown. */
    fun cancelHeadsUp(
        placeId: Long,
        date: LocalDate,
    ) = NotificationManagerCompat.from(application).cancel(notificationId(KindHeadsUp, placeId, date))

    /**
     * Tells the user that, by the schedule, power has been back at [place] since [end]. A later one for the same place
     * and date replaces it.
     */
    suspend fun postPowerBack(
        place: Place,
        end: LocalDateTime,
    ) = post(
        Channels.POWER_BACK,
        notificationId(KindPowerBack, place.id, end.date),
        place.id,
        resources.powerBackNotification(label(place), end, Kyiv.today(clock)),
    )

    /** Lists today's outages of every place in [places] in one notification. */
    suspend fun postSummary(places: List<PlaceDays>) =
        post(Channels.SUMMARY, SummaryId, null, resources.summaryNotification(places.map { label(it.place) to it.today }))

    private fun label(place: Place) = resources.placeLabel(place.name, place.groupId)

    private suspend fun post(
        channel: String,
        id: Int,
        placeId: Long?,
        text: NotificationText,
    ) {
        val manager = NotificationManagerCompat.from(application)
        if (!manager.areNotificationsEnabled() || !hasPostPermission()) return
        val notification =
            NotificationCompat
                .Builder(application, channel)
                .setSmallIcon(R.drawable.ic_stat_bolt)
                .setContentTitle(text.title)
                .setContentText(text.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text.text))
                .setContentIntent(contentIntent(id, placeId))
                .setAutoCancel(true)
                .setSilent(isQuiet(clock.now(), settings.current(), zone.current()))
                .build()
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(Tag, "The permission to post notifications was revoked", e)
        }
    }

    private fun hasPostPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(application, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * The request code is the notification's id: pending intents that differ only in their extras are the same
     * pending intent unless their request codes differ, and one would overwrite the other's place.
     */
    private fun contentIntent(
        requestCode: Int,
        placeId: Long?,
    ): PendingIntent {
        val intent = Intent(application, MainActivity::class.java)
        if (placeId != null) intent.putExtra(MainActivity.EXTRA_PLACE_ID, placeId)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getActivity(application, requestCode, intent, flags)
    }
}
