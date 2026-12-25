package party.orlyk.outages.core.model

import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Instant

/** The time zone all schedule times are expressed in. */
object Kyiv {
    /** Europe/Kyiv, or its former id Europe/Kiev on platforms whose tz database predates the rename (tzdata 2022b). */
    val zone: TimeZone = resolveZone(listOf("Europe/Kyiv", "Europe/Kiev"))

    /** The calendar date in [zone] at the instant given by [clock], regardless of the host time zone. */
    fun today(clock: Clock): LocalDate = clock.todayIn(zone)
}

/**
 * Returns the instant at which the clocks in Kyiv show this time. When they are moved forward, a time that they skip is
 * an hour later, and when they are moved back, a time that they show twice is its first occurrence.
 */
fun LocalDateTime.toKyivInstant(): Instant = toInstant(Kyiv.zone, TransitionHandler.USE_OFFSET_BEFORE)

/**
 * Returns the time zone for the first of [ids] that the platform knows.
 *
 * @throws IllegalArgumentException if the platform knows none of [ids].
 */
internal fun resolveZone(ids: List<String>): TimeZone =
    ids.firstNotNullOfOrNull { id ->
        try {
            TimeZoneContext.System.get(id)
        } catch (_: IllegalTimeZoneException) {
            null
        }
    } ?: throw IllegalArgumentException("No known time zone among $ids")
