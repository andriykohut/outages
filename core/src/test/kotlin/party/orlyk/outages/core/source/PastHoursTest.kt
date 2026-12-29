package party.orlyk.outages.core.source

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.Test
import kotlin.test.assertEquals

class PastHoursTest {
    private val date = LocalDate(2026, 12, 17)
    private val at0619 = LocalDateTime(2026, 12, 17, 6, 19)

    private fun version(
        hours: List<TimeRange>,
        publishedAt: LocalDateTime,
    ) = ScheduleVersion("cherkasy", date, publishedAt, mapOf("5.2" to hours))

    private fun assertHours(
        expected: List<TimeRange>,
        earlier: List<TimeRange>,
        update: List<TimeRange>,
        publishedAt: LocalDateTime = at0619,
    ) {
        val version = version(update, publishedAt).withPastHoursOf(version(earlier, LocalDateTime(2026, 12, 16, 20, 58)))

        assertEquals(version(expected, publishedAt), version)
    }

    @Test
    fun hoursThatAreOverAreKept() =
        assertHours(
            expected = listOf(TimeRange(0, 120), TimeRange(540, 780)),
            earlier = listOf(TimeRange(0, 120), TimeRange(600, 780)),
            update = listOf(TimeRange(540, 780)),
        )

    @Test
    fun aRunningOutageThatIsGoneEndsWithTheUpdate() =
        assertHours(
            expected = listOf(TimeRange(240, 379), TimeRange(540, 780)),
            earlier = listOf(TimeRange(240, 420), TimeRange(540, 780)),
            update = listOf(TimeRange(540, 780)),
        )

    @Test
    fun hoursToComeThatAreGoneAreCancelled() =
        assertHours(expected = emptyList(), earlier = listOf(TimeRange(379, 420)), update = emptyList())

    /** The operator also corrects when an outage began. */
    @Test
    fun hoursThatTheUpdateListsReplaceThoseTheyOverlap() =
        assertHours(
            expected = listOf(TimeRange(0, 120), TimeRange(330, 480)),
            earlier = listOf(TimeRange(0, 120), TimeRange(300, 420)),
            update = listOf(TimeRange(330, 480)),
        )

    @Test
    fun anUpdateBeforeItsDayReplacesEverything() =
        assertHours(
            expected = listOf(TimeRange(540, 780)),
            earlier = listOf(TimeRange(0, 120)),
            update = listOf(TimeRange(540, 780)),
            publishedAt = LocalDateTime(2026, 12, 16, 23, 40),
        )

    /** An operator can still empty the schedule of a day that is over. */
    @Test
    fun aVersionFromAfterItsDateKeepsAllHours() =
        assertHours(
            expected = listOf(TimeRange(480, 690), TimeRange(1110, 1200)),
            earlier = listOf(TimeRange(480, 690), TimeRange(1110, 1200)),
            update = emptyList(),
            publishedAt = LocalDateTime(2026, 12, 18, 0, 10),
        )
}
