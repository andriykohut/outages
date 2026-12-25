package party.orlyk.outages.core.source.chernihiv

import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.model.formatRanges
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OutageTimelineTest {
    private val yesterday = LocalDate(2026, 12, 14)
    private val today = LocalDate(2026, 12, 15)
    private val tomorrow = LocalDate(2026, 12, 16)

    private fun range(
        from: String,
        until: String,
    ) = TimeRange(minute(from), minute(until))

    private fun minute(time: String): Int = time.substringBefore(':').toInt() * 60 + time.substringAfter(':').toInt()

    private fun timeline(vararg days: Pair<LocalDate, List<TimeRange>>): OutageTimeline =
        OutageTimeline(listOf("1.1", "1.2"), yesterday).apply {
            for ((date, ranges) in days) replaceDay(date, mapOf("1.1" to ranges, "1.2" to emptyList()))
        }

    private fun OutageTimeline.change(
        date: LocalDate,
        from: String? = null,
        until: String? = null,
        groups: List<String> = listOf("1.1"),
    ): OutageTimeline = apply { apply(ScheduleChange(date, groups, from?.let(::minute), until?.let(::minute), part = false)) }

    private fun OutageTimeline.text(
        date: LocalDate,
        group: String = "1.1",
    ): String? = hours(date)?.getValue(group)?.formatRanges()

    @Test
    fun anOutageIsAdded() {
        val timeline = timeline(today to listOf(range("08:00", "10:00"))).change(today, "12:10", "14:00").change(today, "09:00", "11:00")
        assertEquals("08:00–11:00, 12:10–14:00", timeline.text(today))
        assertEquals("без відключень", timeline.text(today, "1.2"))
    }

    @Test
    fun anAddedOutageCanEndOnTheDayAfter() {
        val timeline = timeline(today to emptyList(), tomorrow to emptyList()).change(today, "23:30", "02:30")
        assertEquals("23:30–24:00", timeline.text(today))
        assertEquals("00:00–02:30", timeline.text(tomorrow))
    }

    @Test
    fun theNextOutageBeginsEarlier() {
        val hours = listOf(range("08:00", "10:00"), range("14:00", "16:00"))
        assertEquals("08:00–10:00, 11:30–16:00", timeline(today to hours).change(today, from = "11:30").text(today))
        // It is going on by then, so nothing changes.
        assertEquals("08:00–10:00, 14:00–16:00", timeline(today to hours).change(today, from = "09:00").text(today))
    }

    @Test
    fun theNextOutageCanBeThatOfTheDayAfter() {
        val timeline = timeline(today to emptyList(), tomorrow to listOf(range("01:00", "03:00"))).change(today, from = "22:00")
        assertEquals("22:00–24:00", timeline.text(today))
        assertEquals("00:00–03:00", timeline.text(tomorrow))
    }

    @Test
    fun anOutageInTheEveningGoesOnUntilMidnightIfTheNextOneIsNotKnown() {
        assertEquals(
            "08:00–10:00, 23:30–24:00",
            timeline(today to listOf(range("08:00", "10:00"))).change(today, from = "23:30").text(today),
        )
    }

    @Test
    fun theOutageBeforeEndsLater() {
        val hours = listOf(range("08:00", "10:00"), range("14:00", "16:00"))
        assertEquals("08:00–12:00, 14:00–16:00", timeline(today to hours).change(today, until = "12:00").text(today))
        assertEquals(
            "08:00–10:00, 14:00–24:00",
            timeline(today to hours).change(today, until = "20:00").change(today, until = "24:00").text(today),
        )
        // It goes on until then anyway.
        assertEquals("08:00–10:00, 14:00–16:00", timeline(today to hours).change(today, until = "15:00").text(today))
    }

    @Test
    fun theOutageBeforeCanBeThatOfTheEveningBefore() {
        val timeline = timeline(today to listOf(range("19:30", "23:00")), tomorrow to emptyList()).change(tomorrow, until = "01:30")
        assertEquals("19:30–24:00", timeline.text(today))
        assertEquals("00:00–01:30", timeline.text(tomorrow))
        // Nothing is known about the evening before.
        assertEquals("00:00–01:30", timeline(today to emptyList()).change(today, until = "01:30").text(today))
    }

    @Test
    fun aChangeWithoutAnOutageNearIsRejected() {
        val hours = listOf(range("01:00", "02:00"), range("19:00", "20:00"))
        for (change in listOf("10:00" to null, null to "12:00")) {
            val timeline = timeline(yesterday to emptyList(), today to hours)
            val message =
                assertFailsWith<ScheduleParseException> {
                    timeline.change(
                        today,
                        change.first,
                        change.second,
                        listOf("1.1", "1.2"),
                    )
                }.message
            assertEquals("2026-12-15: no outage of 1.1, 1.2 that the change can move", message)
            assertEquals("01:00–02:00, 19:00–20:00", timeline.text(today))
        }
    }

    @Test
    fun aChangeOfADayWithoutAScheduleIsRejected() {
        val timeline = timeline(tomorrow to emptyList())
        for (change in listOf("22:00" to null, null to "10:00", "23:00" to "01:00")) {
            val message = assertFailsWith<ScheduleParseException> { timeline.change(today, change.first, change.second) }.message
            assertEquals("2026-12-15: a change of a schedule that is not known", message)
            assertNull(timeline.hours(today))
        }
        // The outage with both times goes on past midnight.
        assertEquals("00:00–01:00", timeline.text(tomorrow))
    }

    @Test
    fun aNewScheduleReplacesTheDay() {
        val timeline = timeline(today to listOf(range("20:00", "24:00")), tomorrow to listOf(range("00:00", "02:00")))
        timeline.replaceDay(tomorrow, mapOf("1.1" to listOf(range("05:00", "07:00")), "1.2" to emptyList()))
        assertEquals("20:00–24:00", timeline.text(today))
        assertEquals("05:00–07:00", timeline.text(tomorrow))
    }

    @Test
    fun rangesWithoutOthers() {
        val ranges = listOf(range("08:00", "12:00"), range("14:00", "16:00"))
        assertEquals("08:00–09:00, 10:00–12:00", ranges.without(listOf(range("09:00", "10:00"), range("14:00", "24:00"))).formatRanges())
    }
}
