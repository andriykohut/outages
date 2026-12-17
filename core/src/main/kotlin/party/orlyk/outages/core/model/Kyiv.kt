package party.orlyk.outages.core.model

import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The time zone all schedule times are expressed in. */
object Kyiv {
    /** Europe/Kyiv, or its former id Europe/Kiev on platforms whose tz database predates the rename (tzdata 2022b). */
    val zone: TimeZone = resolveZone(listOf("Europe/Kyiv", "Europe/Kiev"))

    /** The calendar date in [zone] at the instant given by [clock], regardless of the host time zone. */
    fun today(clock: Clock): LocalDate = clock.todayIn(zone)
}

/**
 * Returns the time zone for the first of [ids] that the platform knows.
 *
 * @throws IllegalArgumentException if the platform knows none of [ids].
 */
internal fun resolveZone(ids: List<String>): TimeZone =
    ids.firstNotNullOfOrNull { id ->
        try {
            TimeZone.of(id)
        } catch (_: IllegalTimeZoneException) {
            null
        }
    } ?: throw IllegalArgumentException("No known time zone among $ids")
