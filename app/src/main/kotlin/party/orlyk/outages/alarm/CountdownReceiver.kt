package party.orlyk.outages.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlin.time.Instant

/** Why [CountdownReceiver] is called. */
enum class CountdownEvent {
    /** The user pressed the button that puts the countdown away. */
    HIDE,

    /** The notification left the screen, because the user swiped it away or because it expired. */
    REMOVED,
}

/** The intent that tells [CountdownReceiver] of [event] on the notification of [countdown], which expires at [expiresAt]. */
internal fun countdownIntent(
    context: Context,
    event: CountdownEvent,
    countdown: Countdown,
    expiresAt: Instant,
): Intent =
    Intent(context, CountdownReceiver::class.java)
        .setAction(event.name)
        .putExtra(CountdownReceiver.EXTRA_PLACE_ID, countdown.placeId)
        .putExtra(CountdownReceiver.EXTRA_START, countdown.outage.start.toString())
        .putExtra(CountdownReceiver.EXTRA_END, countdown.outage.end.toString())
        .putExtra(CountdownReceiver.EXTRA_EXPIRES_AT, expiresAt.toEpochMilliseconds())

/** Receives what happens to the pinned countdowns, as [countdownIntent] describes it. */
class CountdownReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) = Unit

    // Named as Android names intent extras.
    @Suppress("ktlint:standard:property-naming")
    internal companion object {
        const val EXTRA_PLACE_ID = "placeId"
        const val EXTRA_START = "start"
        const val EXTRA_END = "end"
        const val EXTRA_EXPIRES_AT = "expiresAt"
    }
}
