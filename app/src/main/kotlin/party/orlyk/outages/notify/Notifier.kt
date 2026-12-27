package party.orlyk.outages.notify

import android.Manifest
import android.app.Application
import android.app.Notification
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
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.MainActivity
import party.orlyk.outages.R
import party.orlyk.outages.alarm.Countdown
import party.orlyk.outages.alarm.CountdownEvent
import party.orlyk.outages.alarm.countdownIntent
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.data.db.Place
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.status.Outage
import party.orlyk.outages.text.DayLabel
import party.orlyk.outages.text.NotificationText
import party.orlyk.outages.text.changeNotification
import party.orlyk.outages.text.changeText
import party.orlyk.outages.text.countdownNotification
import party.orlyk.outages.text.emergencyNotification
import party.orlyk.outages.text.headsUpNotification
import party.orlyk.outages.text.noticeNotification
import party.orlyk.outages.text.placeLabel
import party.orlyk.outages.text.powerBackNotification
import party.orlyk.outages.text.publishedNotification
import party.orlyk.outages.text.scheduleBackNotification
import party.orlyk.outages.text.summaryNotification
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val Tag = "Notifier"
private const val KindChange = "change"
private const val KindNotice = "notice"
private const val KindPublished = "published"
private const val KindHeadsUp = "heads_up"
private const val KindPowerBack = "power_back"
private const val SummaryId = 1

/** The tag of the pinned countdowns, whose ids are the ids of their places. */
private const val CountdownTag = "countdown"

/**
 * How long after the start of an outage the countdown to it goes by itself. The alarm that turns it to the end can be
 * late, and until then its timer runs below zero.
 */
private val CountdownOverrun = 5.minutes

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
 * The countdowns are apart from that: they are pinned, and always silent.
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
    /** Tells the user that [place]'s ranges on [date] changed from [old] to [new]; for [announcesLate] see [changeText]. */
    suspend fun postChange(
        place: Place,
        date: LocalDate,
        old: List<TimeRange>,
        new: List<TimeRange>,
        announcesLate: Boolean = false,
    ) = post(
        Channels.CHANGES,
        notificationId(KindChange, place.id, date),
        place.id,
        resources.changeNotification(label(place), old, new, announcesLate),
    )

    /**
     * Tells the user that emergency shutdowns replace the schedule of [date] at [place]; the text says today, or tomorrow
     * for a later date. It takes the place of a change alert.
     */
    suspend fun postEmergency(
        place: Place,
        date: LocalDate,
    ) = post(
        Channels.CHANGES,
        notificationId(KindChange, place.id, date),
        place.id,
        resources.emergencyNotification(label(place), dayLabel(date)),
    )

    /**
     * Tells the user that emergency shutdowns were announced at [announcedAt] and that the schedule of [date], today, may
     * not hold at [place]. It stands next to a change alert.
     */
    suspend fun postNotice(
        place: Place,
        date: LocalDate,
        announcedAt: LocalDateTime,
    ) = post(
        Channels.CHANGES,
        notificationId(KindNotice, place.id, date),
        place.id,
        resources.noticeNotification(label(place), announcedAt),
    )

    /** Tells the user that the schedule of [date] applies again at [place], with [ranges]; it takes the place of a change alert. */
    suspend fun postScheduleBack(
        place: Place,
        date: LocalDate,
        ranges: List<TimeRange>,
    ) = post(
        Channels.CHANGES,
        notificationId(KindChange, place.id, date),
        place.id,
        resources.scheduleBackNotification(label(place), ranges),
    )

    /**
     * Tells the user that the schedule of [date] was published for [place] with [ranges]; the title says today, or tomorrow
     * for a later date. Once posted, it takes down the change or emergency alert of that place and date, if one is shown.
     */
    suspend fun postPublished(
        place: Place,
        date: LocalDate,
        ranges: List<TimeRange>,
    ) {
        post(
            Channels.PUBLISHED,
            notificationId(KindPublished, place.id, date),
            place.id,
            resources.publishedNotification(label(place), dayLabel(date), ranges),
            outdated = notificationId(KindChange, place.id, date),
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

    /**
     * Lists today's outages of every place in [places] in one notification, with the possible ones where the place's source,
     * one of [sources], [announces outages late][SourceInfo.announcesLate].
     */
    suspend fun postSummary(
        places: List<PlaceDays>,
        sources: List<SourceInfo>,
    ) {
        val late = sources.filter { it.announcesLate }.map { it.id }
        val entries = places.map { label(it.place) to if (it.place.sourceId in late) it else it.copy(todayPossible = null) }
        post(Channels.SUMMARY, SummaryId, null, resources.summaryNotification(entries))
    }

    /**
     * Makes the pinned countdowns exactly [countdowns] as of [now]: posts or updates each and takes down every other one.
     * [days] hold their places and the days of Kyiv's date at [now].
     */
    fun showCountdowns(
        now: Instant,
        countdowns: List<Countdown>,
        days: List<PlaceDays>,
    ) {
        val manager = NotificationManagerCompat.from(application)
        val ids = countdowns.map { it.placeId.toInt() }
        manager.activeNotifications
            .filter { it.tag == CountdownTag && it.id !in ids }
            .forEach { manager.cancel(it.tag, it.id) }
        for (countdown in countdowns) {
            val place = days.first { it.place.id == countdown.placeId }
            notify(CountdownTag, countdown.placeId.toInt(), countdownNotification(now, countdown, place))
        }
    }

    private fun countdownNotification(
        now: Instant,
        countdown: Countdown,
        days: PlaceDays,
    ): Notification {
        val kyivNow = now.toLocalDateTime(Kyiv.zone)
        val text = resources.countdownNotification(label(days.place), countdown, kyivNow.date)
        val end = countdown.outage.end.toKyivInstant()
        val start = countdown.outage.start.toKyivInstant()
        val expiresAt = if (countdown.started) end else start + CountdownOverrun
        val builder =
            NotificationCompat
                .Builder(application, Channels.COUNTDOWN)
                .setSmallIcon(R.drawable.ic_stat_bolt)
                .setContentTitle(text.title)
                .setContentText(text.text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setRequestPromotedOngoing(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setWhen((if (countdown.started) end else start).toEpochMilliseconds())
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setTimeoutAfter((expiresAt - now).inWholeMilliseconds)
                .setContentIntent(contentIntent("$CountdownTag:${countdown.placeId}".hashCode(), countdown.placeId))
                .setDeleteIntent(countdownPendingIntent(CountdownEvent.REMOVED, countdown, expiresAt))
                .addAction(
                    0,
                    resources.getString(R.string.countdown_hide),
                    countdownPendingIntent(CountdownEvent.HIDE, countdown, expiresAt),
                )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA && days.today != null) {
            builder.setStyle(countdownBar(application, days.today, kyivNow.hour * 60 + kyivNow.minute))
        }
        return builder.build()
    }

    private fun countdownPendingIntent(
        event: CountdownEvent,
        countdown: Countdown,
        expiresAt: Instant,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            application,
            countdown.placeId.toInt(),
            countdownIntent(application, event, countdown, expiresAt),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun label(place: Place) = resources.placeLabel(place.name, place.groupId)

    private fun dayLabel(date: LocalDate) = if (date > Kyiv.today(clock)) DayLabel.TOMORROW else DayLabel.TODAY

    /** Posts [text] and, only if that was possible, takes down the notification with the id [outdated]. */
    private suspend fun post(
        channel: String,
        id: Int,
        placeId: Long?,
        text: NotificationText,
        outdated: Int? = null,
    ) {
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
        if (notify(tag = null, id, notification) && outdated != null) NotificationManagerCompat.from(application).cancel(outdated)
    }

    /** Returns false when notifications are off for the app or the permission is missing or revoked. */
    private fun notify(
        tag: String?,
        id: Int,
        notification: Notification,
    ): Boolean {
        val manager = NotificationManagerCompat.from(application)
        if (!manager.areNotificationsEnabled() || !hasPostPermission()) return false
        try {
            manager.notify(tag, id, notification)
            return true
        } catch (e: SecurityException) {
            Log.w(Tag, "The permission to post notifications was revoked", e)
            return false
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
