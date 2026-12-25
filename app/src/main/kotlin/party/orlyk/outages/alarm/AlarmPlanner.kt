package party.orlyk.outages.alarm

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.toKyivInstant
import party.orlyk.outages.data.PlaceDays
import party.orlyk.outages.data.Settings
import party.orlyk.outages.status.MinutesPerDay
import party.orlyk.outages.status.Outage
import party.orlyk.outages.status.PowerStatus
import party.orlyk.outages.status.mergedOutages
import party.orlyk.outages.status.minuteToDateTime
import party.orlyk.outages.status.powerStatus
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The warning for [outage] of the place [placeId], due at the instant [at]. */
data class HeadsUp(
    val placeId: Long,
    val at: Instant,
    val outage: Outage,
) {
    /** What tells this warning from every other one, however its lead or the end of its outage changes. */
    val key get() = HeadsUpKey(placeId, outage.start)
}

/** A warning by its place and by the [start] of its outage on the Kyiv clock. */
data class HeadsUpKey(
    val placeId: Long,
    val start: LocalDateTime,
)

/** The alert that power is back at the place [placeId], due at the instant [at]: the [end] of an outage on the Kyiv clock. */
data class PowerBack(
    val placeId: Long,
    val at: Instant,
    val end: LocalDateTime,
)

/** The date in Kyiv at [instant]; the planner reads the days of [PlaceDays] as relative to it. */
internal fun kyivDate(instant: Instant): LocalDate = instant.toLocalDateTime(Kyiv.zone).date

/** How long after the end of quiet hours the morning summary is still worth posting. */
internal val SummaryWindow = 2.hours

/**
 * How late a power-back alert is still worth posting. Without the permission for exact alarms one can come an hour late
 * by itself, and it says since when the power has been back.
 */
internal val PowerBackWindow = 65.minutes

/** What the alarms are set for, computed from the stored schedules. Nothing here reads the clock or the system. */
object AlarmPlanner {
    private val Margin = 5.minutes

    /** The longest that [inexactTrigger] asks for an alarm before its target. */
    private val EarliestStage = Margin + 1.hours

    /**
     * The warnings whose outage has not started, earliest first and by place id among equal instants: one per outage of
     * each place, [place's lead][party.orlyk.outages.data.db.Place.headsUpMinutes] before it starts. They include the
     * ones that have come due by [now], so that an alarm delivered late is not lost. [places] hold the days of Kyiv's
     * date at [now]. An outage across midnight is one outage, warned about once, before its first part. While today is
     * unknown, an outage from 00:00 tomorrow counts as starting then, even though it may continue one of today's.
     */
    fun headsUps(
        now: Instant,
        places: List<PlaceDays>,
    ): List<HeadsUp> =
        places
            .flatMap { days ->
                outagesOf(now, days).map { HeadsUp(days.place.id, it.start.toKyivInstant() - days.place.headsUpMinutes.minutes, it) }
            }.filter { it.outage.start.toKyivInstant() > now }
            .sortedWith(compareBy({ it.at }, { it.placeId }))

    /**
     * The power-back alerts that have not been handled, earliest first and by place id among equal instants: one at the
     * end of each outage of yesterday, today and tomorrow, for each place whose
     * [powerBackAlerts][party.orlyk.outages.data.db.Place.powerBackAlerts] are on. An outage that ends at 24:00 ends
     * only when the next day is known and has no outage from 00:00; while that day is unknown it has no alert.
     *
     * An alert is unhandled when it comes due after [handledUntil], which is [now] by default. One that came due by
     * [now] is kept only while it is at most [PowerBackWindow] late and the place's power is not off again at [now], so
     * that an alarm delivered late is not lost, and turning the alerts on never announces an outage that ended long
     * ago. [places] hold the days of Kyiv's date at [now]; yesterday's are what let an alarm for 00:00 find its outage
     * once the date has changed.
     */
    fun powerBacks(
        now: Instant,
        places: List<PlaceDays>,
        handledUntil: Instant = now,
    ): List<PowerBack> =
        places
            .filter { it.place.powerBackAlerts }
            .flatMap { days ->
                val offNow = powerStatus(now, days.today, days.tomorrow) is PowerStatus.Off
                endsOf(kyivDate(now), days)
                    .map { PowerBack(days.place.id, it.toKyivInstant(), it) }
                    .filter { it.at > handledUntil && (it.at > now || (now - it.at <= PowerBackWindow && !offNow)) }
            }.sortedWith(compareBy({ it.at }, { it.placeId }))

    /**
     * The instant to ring the morning summary for: today's end of quiet hours on the clock in [zone] while it is at
     * most [SummaryWindow] ago and the summary of today is not recorded in [lastSummaryDate], otherwise the next end
     * of quiet hours after [now]. Null when the summary is off.
     */
    fun nextSummary(
        now: Instant,
        settings: Settings,
        zone: TimeZone,
        lastSummaryDate: LocalDate? = null,
    ): Instant? {
        if (!settings.morningSummary) return null
        val today = now.toLocalDateTime(zone).date
        val todays = LocalDateTime(today, settings.quietEnd).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
        return when {
            todays > now -> todays
            now - todays < SummaryWindow && lastSummaryDate != today -> todays
            else -> LocalDateTime(today.plus(1, DateTimeUnit.DAY), settings.quietEnd).toInstant(zone, TransitionHandler.USE_OFFSET_BEFORE)
        }
    }

    /**
     * The first instant after [now] at which what the widgets and the status line show can change: an outage starting
     * or ending, or the next Kyiv midnight, when today becomes yesterday. Null when there are no [places] to show.
     */
    fun nextTransition(
        now: Instant,
        places: List<PlaceDays>,
    ): Instant? {
        if (places.isEmpty()) return null
        val midnight = kyivDate(now).plus(1, DateTimeUnit.DAY).atStartOfDayIn(Kyiv.zone)
        val boundaries = places.flatMap { days -> outagesOf(now, days).flatMap { listOf(it.start, it.end) } }
        return (boundaries.map { it.toKyivInstant() } + midnight).filter { it > now }.min()
    }

    /**
     * When to ask for an alarm that has to go off at [target] without the permission for exact alarms.
     *
     * `setAndAllowWhileIdle` may fire up to `min(0.75 × (trigger − now), 1 h)` late, so a far target is approached in
     * stages. Each stage is placed so that even its latest firing is [Margin] before [target]; the alarm is then planned
     * again from there, and once [target] is within [Margin] plus a minute it is asked for directly. The last alarm is
     * therefore late by at most about 4.5 minutes.
     */
    fun inexactTrigger(
        now: Instant,
        target: Instant,
    ): Instant {
        val remaining = target - now
        if (remaining <= Margin + 1.minutes) return target
        val byRatio = now + (remaining - Margin) / 1.75
        val byCap = target - EarliestStage
        return maxOf(byRatio, byCap)
    }

    /**
     * The instants on the Kyiv clock at which an outage of [days] ends, from the day before [today] to the day after: the
     * end of each range that no range of the same day goes on from. An end at 24:00 is 00:00 of the next day and
     * counts only when that day is known and has no range from 00:00.
     */
    private fun endsOf(
        today: LocalDate,
        days: PlaceDays,
    ): List<LocalDateTime> {
        val known = listOf(days.yesterday, days.today, days.tomorrow)
        val first = today.minus(1, DateTimeUnit.DAY)
        return known
            .flatMapIndexed { index, ranges ->
                val day = ranges.orEmpty()
                day
                    .filter { range ->
                        if (range.end == MinutesPerDay) {
                            known.getOrNull(index + 1)?.none { it.start == 0 } ?: false
                        } else {
                            day.none { range.end in it.start until it.end }
                        }
                    }.map { minuteToDateTime(first.plus(index, DateTimeUnit.DAY), it.end) }
            }.distinct()
    }

    /** The merged outages of [days] as seen from [now]; a day that is unknown adds none. */
    internal fun outagesOf(
        now: Instant,
        days: PlaceDays,
    ): List<Outage> = mergedOutages(kyivDate(now), days.today.orEmpty(), days.tomorrow)
}
