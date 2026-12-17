package party.orlyk.outages.core.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/** The time zone all schedule times are expressed in. */
object Kyiv {
    val zone: TimeZone = TimeZone.of("Europe/Kyiv")

    /** The calendar date in [zone] at the instant given by [clock], regardless of the host time zone. */
    fun today(clock: Clock): LocalDate = clock.todayIn(zone)
}
