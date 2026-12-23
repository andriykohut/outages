package party.orlyk.outages.alarm

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import party.orlyk.outages.data.AppliedChange
import party.orlyk.outages.data.ChangeListener
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.data.SettingsStore
import party.orlyk.outages.di.DeviceZone
import party.orlyk.outages.notify.Notifier
import party.orlyk.outages.ui.state.SystemPermissions
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * The alarms of the app, one pending alarm for each kind. [requestCode] tells the kinds' pending intents apart, because
 * pending intents that differ only in their extras are the same pending intent.
 */
enum class AlarmKind(
    val requestCode: Int,
) {
    /** Warns that an outage is about to start. */
    HEADS_UP(1),

    /** Lists today's outages when quiet hours end. */
    SUMMARY(2),

    /** Marks an instant at which what widgets and the status line show changes; it never wakes the device. */
    TRANSITION(3),

    /** Tells that an outage has ended by the schedule. */
    POWER_BACK(4),

    /** Marks an instant at which a pinned countdown appears, turns to the end of its outage or goes. */
    COUNTDOWN(5),

    /** Moves the needle of the pinned countdowns; it never wakes the device. */
    COUNTDOWN_TICK(6),
    ;

    companion object {
        /** The intent extra with the instant the alarm is for, in epoch milliseconds. It is named as Android names intent extras. */
        @Suppress("ktlint:standard:property-naming")
        const val EXTRA_DUE_AT = "dueAt"

        /** The intent extra with the [name] of the alarm's kind. It is named as Android names intent extras. */
        @Suppress("ktlint:standard:property-naming")
        const val EXTRA_KIND = "kind"
    }
}

/** The intent that an alarm of [kind] for the instant [dueAt] delivers to [AlarmReceiver]. */
internal fun alarmIntent(
    context: Context,
    kind: AlarmKind,
    dueAt: Instant,
): Intent =
    Intent(context, AlarmReceiver::class.java)
        .putExtra(AlarmKind.EXTRA_KIND, kind.name)
        .putExtra(AlarmKind.EXTRA_DUE_AT, dueAt.toEpochMilliseconds())

/**
 * Keeps the system's alarms in step with the stored schedules, settings and [AlarmState]: the next heads-up, the next
 * power-back alert, the next morning summary, the next transition and the next change of a pinned countdown. The
 * countdowns themselves are kept in step here too, so whatever plans the alarms again also corrects what is pinned.
 *
 * Heads-ups, power-back alerts, summaries and changes of countdowns are set exact and allowed in Doze when the user has
 * granted the permission for exact alarms. Without it they are set by [AlarmPlanner.inexactTrigger] in stages, which
 * are re-planned by [AlarmReceiver] until the alarm goes off at most about 4.5 minutes late. Where the system allows
 * the app too few alarms for the stages, a heads-up is posted at its first stage, up to 65 minutes early, because one
 * that is an hour late can come after the outage has started; the other kinds are set for the instant itself and can be
 * up to an hour late, and a change of a countdown that could delay the next heads-up is not set at all, as the heads-up
 * plans it again. The transition and the tick of the countdown's needle are never exact and never wake the device: a
 * widget or a needle that moves a few minutes late is no reason to run the battery down.
 */
@Inject
@ContributesIntoSet(AppScope::class)
@SingleIn(AppScope::class)
class AlarmScheduler(
    private val application: Application,
    private val places: PlaceRepository,
    private val settings: SettingsStore,
    private val permissions: SystemPermissions,
    private val clock: Clock,
    private val zone: DeviceZone,
    private val state: AlarmState,
    private val notifier: Notifier,
) : ChangeListener {
    private val alarms = application.getSystemService(AlarmManager::class.java)

    /**
     * Two plans made at once would race to set the alarms, and the one made from older data could win. A plan made while
     * a heads-up is being posted could not take it down, because it would not be on screen yet.
     */
    private val planning = Mutex()

    override suspend fun onChange(changes: List<AppliedChange>) = reschedule()

    /**
     * Sets the alarm of each kind for the first instant ahead of it, and cancels the alarm of a kind that has none.
     * Setting an alarm replaces the one of the same kind.
     *
     * A heads-up, power-back alert or summary that came due but was not delivered yet is not ahead of [now] and is still
     * set, for [now]: [AlarmState] tells which ones the receivers have handled. The first plan on a device records the
     * heads-ups and power-back alerts that are past by [now] as handled, so that they are not posted late.
     *
     * A heads-up that was posted for an outage that is not to come any more, because the schedule or the place changed,
     * is taken down. If it shared its notification with another one that still holds, that one is posted again.
     *
     * The pinned countdowns become the ones that [CountdownPlanner.active] finds and that the user has not put away. A
     * place whose countdown is switched off loses the record of what was put away, so switching it on starts afresh.
     *
     * It reads the places once, the settings once and the state once and makes no network call, so it is short
     * enough to run where the caller cannot be cancelled.
     */
    suspend fun reschedule() = planning.withLock { plan() }

    /**
     * Warns of every outage that has not started and whose heads-up is not handled and has come due by [until], then
     * plans as [reschedule] does, even when it fails to post. The alarm can go off late, and the heads-up of another
     * place that came due in the meantime has no alarm of its own. Of the outages of a place that start on the same date
     * it posts the first, as they share one notification.
     */
    suspend fun warn(until: Instant) =
        planning.withLock {
            val now = clock.now()
            val days = places.placeDays(kyivDate(now))
            // Recorded before anything is posted, and outside the `try`: a post that fails must not be tried again, and a
            // record that cannot be written must not plan the same alarm for now again.
            val due = state.claimHeadsUps(AlarmPlanner.headsUps(now, days).filter { it.at <= until }, now)
            try {
                due.distinctBy { it.placeId to it.outage.start.date }.forEach { post(it, days) }
            } finally {
                plan()
            }
        }

    /** What [reschedule] does, for a caller that holds [planning]. */
    private suspend fun plan() {
        val now = clock.now()
        val days = places.placeDays(kyivDate(now))
        val exactAllowed = permissions.canScheduleExactAlarms()
        val handled = state.read(now)
        val headsUps = AlarmPlanner.headsUps(now, days)
        val handledHeadsUps = handled.headsUps ?: state.claimHeadsUps(headsUps.filter { it.at <= now }, now).map { it.key }.toSet()
        val nextHeadsUp = headsUps.firstOrNull { it.key !in handledHeadsUps }?.at
        arm(AlarmKind.HEADS_UP, nextHeadsUp, now, exactAllowed)
        val powerBacksHandledUntil = handled.powerBacksHandledUntil ?: now.also { state.advancePowerBacks(it) }
        arm(AlarmKind.POWER_BACK, AlarmPlanner.powerBacks(now, days, powerBacksHandledUntil).firstOrNull()?.at, now, exactAllowed)
        val summary = AlarmPlanner.nextSummary(now, settings.current(), zone.current(), handled.lastSummaryDate)
        arm(AlarmKind.SUMMARY, summary, now, exactAllowed)
        arm(AlarmKind.TRANSITION, AlarmPlanner.nextTransition(now, days), now, exactAllowed)
        val dismissed = state.updateDismissedCountdowns(now) { CountdownPlanner.follow(now, days, it) }
        val countdowns = CountdownPlanner.active(now, days, dismissed)
        val fewAlarms = !exactAllowed && !hasAlarmsForStages(AlarmKind.COUNTDOWN)
        val change = CountdownPlanner.nextChange(now, days)
        val delaysHeadsUp = fewAlarms && change != null && nextHeadsUp != null && nextHeadsUp < change + AlarmDelay
        arm(AlarmKind.COUNTDOWN, if (delaysHeadsUp) null else change, now, exactAllowed)
        val needleMoves = countdowns.isNotEmpty() && showsDayBar() && hasAlarmsForStages(AlarmKind.COUNTDOWN_TICK)
        arm(AlarmKind.COUNTDOWN_TICK, if (needleMoves) CountdownPlanner.nextTick(now) else null, now, exactAllowed)
        // Last, because they can post, and a post that fails must not keep the alarms from being set.
        notifier.showCountdowns(now, countdowns, days)
        withdraw(handledHeadsUps, headsUps, days)
    }

    /**
     * Takes down the notifications of the [handled] heads-ups that are not among [headsUps]. The outages of a place that
     * start on the same date share one notification, so if another of them is handled and still to come, its warning is
     * posted in place of the one that is gone. The heads-ups that are gone are forgotten only after that: if the process
     * dies in between, the next plan does it all again.
     */
    private suspend fun withdraw(
        handled: Set<HeadsUpKey>,
        headsUps: List<HeadsUp>,
        days: List<PlaceDays>,
    ) {
        val (standing, gone) = handled.partition { key -> headsUps.any { it.key == key } }
        if (gone.isEmpty()) return
        for ((placeId, date) in gone.map { it.placeId to it.start.date }.distinct()) {
            val other = headsUps.firstOrNull { it.key in standing && it.placeId == placeId && it.outage.start.date == date }
            if (other == null) notifier.cancelHeadsUp(placeId, date) else post(other, days)
        }
        state.forgetHeadsUps(gone.toSet())
    }

    private suspend fun post(
        headsUp: HeadsUp,
        days: List<PlaceDays>,
    ) = notifier.postHeadsUp(days.first { it.place.id == headsUp.placeId }.place, headsUp.outage)

    /**
     * Sets the alarm of [kind] to go off at [dueAt], or at [now] when [dueAt] has passed. The intent keeps [dueAt]
     * either way, so the receiver knows which alarm it was.
     */
    private fun arm(
        kind: AlarmKind,
        dueAt: Instant?,
        now: Instant,
        exactAllowed: Boolean,
    ) {
        if (dueAt == null) {
            cancel(kind)
            return
        }
        val operation = PendingIntent.getBroadcast(application, kind.requestCode, alarmIntent(application, kind, dueAt), UpdateFlags)
        val target = maxOf(dueAt, now)
        // A stage would plan the same tick again: a needle that is late needs no second alarm.
        val early = kind == AlarmKind.HEADS_UP || (kind != AlarmKind.COUNTDOWN_TICK && hasAlarmsForStages(kind))
        val staged = (if (early) AlarmPlanner.inexactTrigger(now, target) else target).toEpochMilliseconds()
        when {
            kind == AlarmKind.TRANSITION || kind == AlarmKind.COUNTDOWN_TICK -> alarms.set(AlarmManager.RTC, staged, operation)
            exactAllowed -> setExact(target, operation)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, staged, operation)
        }
    }

    /** Whether Android draws the day bar of a countdown, whose needle is all that a tick moves. */
    private fun showsDayBar() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA

    /** Whether a heads-up alarm that goes off before its instant is the only one there will be, so it has to warn at once. */
    fun warnsAtFirstStage(): Boolean = !permissions.canScheduleExactAlarms() && !hasAlarmsForStages(AlarmKind.HEADS_UP)

    /**
     * Whether the app may have the handful of alarms an hour that approaching one target in stages takes. Android limits
     * the inexact alarms of an app by its standby bucket: 10 an hour in Working set, 2 in Frequent, 1 in Rare. The
     * transition matters to widgets only, and an app with a widget is always in the Active bucket, so in the others it
     * leaves the alarms to the kinds that post alerts. So does the tick of the needle, unless those kinds have exact
     * alarms, which the limit does not cover.
     */
    private fun hasAlarmsForStages(kind: AlarmKind): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return true
        val bucket = application.getSystemService(UsageStatsManager::class.java).appStandbyBucket
        return when (kind) {
            AlarmKind.TRANSITION -> bucket <= UsageStatsManager.STANDBY_BUCKET_ACTIVE
            AlarmKind.COUNTDOWN_TICK if !permissions.canScheduleExactAlarms() -> bucket <= UsageStatsManager.STANDBY_BUCKET_ACTIVE
            else -> bucket <= UsageStatsManager.STANDBY_BUCKET_WORKING_SET
        }
    }

    /**
     * Sets the exact alarm for [target]. Only [reschedule] calls it, and only after [SystemPermissions.canScheduleExactAlarms]
     * answered yes; the user can still revoke the permission before the call, and the periodic refresh then sets the
     * alarm again through [reschedule].
     */
    private fun setExact(
        target: Instant,
        operation: PendingIntent,
    ) {
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, target.toEpochMilliseconds(), operation)
        } catch (e: SecurityException) {
            Log.w(TAG, "The permission for exact alarms was revoked while setting an alarm", e)
        }
    }

    private fun cancel(kind: AlarmKind) {
        val existing =
            PendingIntent.getBroadcast(
                application,
                kind.requestCode,
                Intent(application, AlarmReceiver::class.java),
                LookupFlags,
            )
        if (existing != null) {
            alarms.cancel(existing)
            existing.cancel()
        }
    }

    private companion object {
        const val TAG = "AlarmScheduler"

        /**
         * How long an inexact alarm can keep the next one from going off where Android allows one an hour: it can itself
         * be an hour late, and the next one then waits for another hour.
         */
        val AlarmDelay = 2.hours
        const val UpdateFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        const val LookupFlags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    }
}
