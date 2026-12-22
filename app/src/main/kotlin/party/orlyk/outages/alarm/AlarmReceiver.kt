package party.orlyk.outages.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.di.AppGraph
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
 * plans: nothing is announced, and the alarms are planned again, except for a heads-up that has to warn at its first
 * stage ([AlarmScheduler.warnsAtFirstStage]). Otherwise a heads-up alarm warns of the outages that have come due and
 * have not started, a power-back alarm tells of the outages that have ended, a summary alarm lists today's outages
 * unless it is more than two hours late, and a transition alarm tells the change listeners to redraw what shows the
 * present. Each of them plans the next alarms afterwards, even when it fails to post, and records what it handled in
 * [AlarmState] first so that the plan does not set the same alarm again.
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
        val warnsEarly = kind == AlarmKind.HEADS_UP && alarmScheduler.warnsAtFirstStage()
        if (now < dueAt && !warnsEarly) {
            alarmScheduler.reschedule()
            return
        }
        when (kind) {
            AlarmKind.TRANSITION -> changeDispatcher.dispatch()
            AlarmKind.HEADS_UP -> handleHeadsUps(dueAt, now)
            AlarmKind.POWER_BACK -> handlePowerBacks(dueAt, now)
            AlarmKind.SUMMARY -> handleSummary(dueAt, now)
        }
    }

    /**
     * Warns of every outage whose heads-up came due after the last one that was handled, up to [now] or, for an alarm
     * that is early, up to [dueAt], and that has not started. The alarm can go off late, and the heads-up of another
     * place that came due in the meantime has no alarm of its own. The handled instant moves to the same end before
     * anything is posted, outside the `try`: a post that fails must not be tried again, and a record that cannot be
     * written must not plan the same alarm for [now] again. [dueAt] stands in for the record of a device that has none.
     */
    private suspend fun AppGraph.handleHeadsUps(
        dueAt: Instant,
        now: Instant,
    ) {
        val until = maxOf(now, dueAt)
        val handledUntil = alarmState.advanceHeadsUps(until) ?: (dueAt - 1.milliseconds)
        try {
            val days = placeRepository.placeDays(kyivDate(now))
            val placesById = days.associate { it.place.id to it.place }
            AlarmPlanner
                .headsUps(now, days, handledUntil)
                .filter { it.at <= until }
                .distinctBy { it.placeId to it.outage.start.date }
                .forEach { notifier.postHeadsUp(placesById.getValue(it.placeId), it.outage) }
        } finally {
            alarmScheduler.reschedule()
        }
    }

    /**
     * Tells of every outage whose power-back alert came due after the last one that was handled, up to [now], and that
     * [AlarmPlanner.powerBacks] still keeps. It records what it handled and plans the next alarms as [handleHeadsUps]
     * does, for the same reasons.
     */
    private suspend fun AppGraph.handlePowerBacks(
        dueAt: Instant,
        now: Instant,
    ) {
        val handledUntil = alarmState.advancePowerBacks(now) ?: (dueAt - 1.milliseconds)
        try {
            val days = placeRepository.placeDays(kyivDate(now))
            val placesById = days.associate { it.place.id to it.place }
            AlarmPlanner
                .powerBacks(now, days, handledUntil)
                .filter { it.at <= now }
                .forEach { notifier.postPowerBack(placesById.getValue(it.placeId), it.end) }
        } finally {
            alarmScheduler.reschedule()
        }
    }

    /**
     * Lists today's outages unless the summary is off, it is [SummaryWindow] late or no place has a schedule for today,
     * as on the days without outages, for which none is published. The summary of the date of [dueAt] is recorded before
     * anything is posted, and whether or not one is: it is not due again.
     */
    private suspend fun AppGraph.handleSummary(
        dueAt: Instant,
        now: Instant,
    ) {
        alarmState.recordSummary(dueAt.toLocalDateTime(zone.current()).date)
        try {
            if (settingsStore.current().morningSummary && now - dueAt < SummaryWindow) {
                val days = placeRepository.placeDays(kyivDate(now))
                if (days.any { it.today != null }) notifier.postSummary(days)
            }
        } finally {
            alarmScheduler.reschedule()
        }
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
