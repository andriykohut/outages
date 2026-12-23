package party.orlyk.outages.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.OutagesApp
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Why [CountdownReceiver] is called. */
enum class CountdownEvent {
    /** The user pressed the button that puts the countdown away. */
    HIDE,

    /** The notification left the screen, because the user swiped it away or because it expired. */
    REMOVED,
}

/**
 * The intent that tells [CountdownReceiver] of [event] on the notification of [countdown], which expires at [expiresAt].
 * Its data is different for each outage and for its start and end: pending intents that differ only in their extras are
 * the same one, and the expiry of one countdown would then be reported with the times of the next.
 */
internal fun countdownIntent(
    context: Context,
    event: CountdownEvent,
    countdown: Countdown,
    expiresAt: Instant,
): Intent =
    Intent(context, CountdownReceiver::class.java)
        .setAction(event.name)
        .setData(with(countdown) { "countdown:$placeId/${outage.start}/${outage.end}/$started" }.toUri())
        .putExtra(CountdownReceiver.EXTRA_PLACE_ID, countdown.placeId)
        .putExtra(CountdownReceiver.EXTRA_START, countdown.outage.start.toString())
        .putExtra(CountdownReceiver.EXTRA_END, countdown.outage.end.toString())
        .putExtra(CountdownReceiver.EXTRA_EXPIRES_AT, expiresAt.toEpochMilliseconds())

/**
 * Receives what happens to the pinned countdowns, as [countdownIntent] describes it. One that the user puts away, by its
 * button or by a swipe, stays away until its outage is over. One that expired does not count as put away: the countdown
 * to the start expires when the alarm that turns it to the end is late, and the plan made here turns it then.
 */
class CountdownReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val event = CountdownEvent.entries.firstOrNull { it.name == intent.action } ?: return
        val start = intent.getStringExtra(EXTRA_START) ?: return
        val end = intent.getStringExtra(EXTRA_END) ?: return
        val outage = DismissedCountdown(intent.getLongExtra(EXTRA_PLACE_ID, 0), LocalDateTime.parse(start), LocalDateTime.parse(end))
        val expiresAt = Instant.fromEpochMilliseconds(intent.getLongExtra(EXTRA_EXPIRES_AT, 0))
        val graph = (context.applicationContext as OutagesApp).graph
        goAsyncIn(graph.appScope) {
            val now = graph.clock.now()
            if (event == CountdownEvent.HIDE || now < expiresAt - ExpiryTolerance) graph.alarmState.dismissCountdown(outage, now)
            graph.alarmScheduler.reschedule()
        }
    }

    // Named as Android names intent extras.
    @Suppress("ktlint:standard:property-naming")
    internal companion object {
        const val EXTRA_PLACE_ID = "placeId"
        const val EXTRA_START = "start"
        const val EXTRA_END = "end"
        const val EXTRA_EXPIRES_AT = "expiresAt"

        /** How far the timer that expires a notification and the device's clock can be apart. */
        private val ExpiryTolerance = 5.seconds
    }
}
