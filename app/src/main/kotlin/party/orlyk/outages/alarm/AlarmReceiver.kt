package party.orlyk.outages.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toInstant
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.di.AppGraph
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val Tag = "AlarmReceiver"

/** How long [goAsyncIn] holds a broadcast; the system treats a receiver that runs for 10 seconds as hung. */
private val BroadcastBudget = 8.seconds

/**
 * Receives the alarms that [AlarmScheduler] sets, as [AlarmKind.EXTRA_KIND] and [AlarmKind.EXTRA_DUE_AT] describe them.
 *
 * An alarm that goes off before the instant it is for is a stage of the approach that [AlarmPlanner.inexactTrigger]
 * plans: nothing is announced, and the alarms are planned again. Otherwise a heads-up alarm warns of the outages
 * that have come due and have not started, a summary alarm lists today's outages unless it is more than two hours
 * late, and a transition alarm tells the change listeners to redraw what shows the present. Each of them plans the
 * next alarms afterwards.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val kind = AlarmKind.entries.firstOrNull { it.name == intent.getStringExtra(AlarmKind.EXTRA_KIND) }
        if (kind == null || !intent.hasExtra(AlarmKind.EXTRA_DUE_AT)) return
        val dueAt = Instant.fromEpochMilliseconds(intent.getLongExtra(AlarmKind.EXTRA_DUE_AT, 0))
        val graph = (context.applicationContext as OutagesApp).graph
        goAsyncIn(graph.appScope) { graph.handle(kind, dueAt) }
    }

    private suspend fun AppGraph.handle(
        kind: AlarmKind,
        dueAt: Instant,
    ) {
        val now = clock.now()
        when {
            now < dueAt -> {
                alarmScheduler.reschedule()
            }

            kind == AlarmKind.TRANSITION -> {
                changeDispatcher.dispatch()
            }

            else -> {
                if (kind == AlarmKind.HEADS_UP) postHeadsUps(dueAt, now) else postSummary(dueAt, now)
                alarmScheduler.reschedule()
            }
        }
    }

    /**
     * Warns of every outage whose heads-up came due from [dueAt] up to [now] and that has not started. The alarm can
     * go off late, and the heads-up of another place that came due in the meantime has no alarm of its own any more.
     */
    private suspend fun AppGraph.postHeadsUps(
        dueAt: Instant,
        now: Instant,
    ) {
        val justBeforeDue = dueAt - 1.milliseconds
        val days = placeRepository.placeDays(kyivDate(justBeforeDue))
        val placesById = days.associate { it.place.id to it.place }
        AlarmPlanner
            .headsUps(justBeforeDue, days)
            .filter { it.at <= now && it.outage.start.toInstant(Kyiv.zone) > now }
            .forEach { notifier.postHeadsUp(placesById.getValue(it.placeId), it.outage) }
    }

    private suspend fun AppGraph.postSummary(
        dueAt: Instant,
        now: Instant,
    ) {
        if (!settingsStore.current().morningSummary || now - dueAt >= StaleSummary) return
        val days = placeRepository.placeDays(kyivDate(now))
        if (days.isNotEmpty()) notifier.postSummary(days)
    }

    private companion object {
        val StaleSummary = 2.hours
    }
}

/**
 * Keeps the broadcast that this receiver is handling alive while [work] runs in [scope], and finishes it however [work]
 * ends, even if [scope] was already cancelled and [work] never started. [work] gets [BroadcastBudget] before it is
 * abandoned, so a stuck read cannot hold the broadcast until the system kills the process.
 */
internal fun BroadcastReceiver.goAsyncIn(
    scope: CoroutineScope,
    work: suspend () -> Unit,
) {
    val pending = goAsync()
    scope
        .launch {
            try {
                withTimeout(BroadcastBudget) { work() }
            } catch (e: Exception) {
                Log.w(Tag, "Could not handle the broadcast", e)
            }
        }.invokeOnCompletion { pending.finish() }
}
