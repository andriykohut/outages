package party.orlyk.outages.history

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import kotlin.test.assertEquals

class GroupUpdatesTest {
    private val morning = listOf(TimeRange(360, 570))
    private val evening = listOf(TimeRange(990, 1200))

    private fun at(hour: Int) = LocalDateTime(2026, 12, 16, hour, 0)

    private fun version(
        hour: Int,
        ranges: List<TimeRange>?,
        emergency: Boolean = false,
        noticeAt: LocalDateTime? = null,
        possible: List<TimeRange>? = null,
    ) = ScheduleVersion(
        "loe",
        LocalDate(2026, 12, 16),
        at(hour),
        groups = ranges?.let { mapOf("3.1" to it) }.orEmpty(),
        emergency = if (emergency) setOf("3.1") else emptySet(),
        emergencyNoticeAt = noticeAt,
        possible = possible?.let { mapOf("3.1" to it) },
    )

    private fun hours(
        ranges: List<TimeRange>,
        notice: Boolean = false,
    ) = GroupState.Hours(ranges, notice)

    @Test
    fun leavesOutVersionsThatDoNotTouchTheGroup() =
        assertEquals(
            listOf(GroupUpdate(at(14), hours(morning), hours(evening)), GroupUpdate(at(5), old = null, hours(morning))),
            groupUpdates(listOf(version(5, morning), version(11, morning), version(14, evening)), "3.1"),
        )

    @Test
    fun aNoticeThatStartsAndEndsIsTwoUpdates() {
        val versions =
            listOf(
                version(5, morning),
                version(9, morning, noticeAt = at(9)),
                version(10, morning, noticeAt = at(10)),
                version(11, morning),
            )

        assertEquals(
            listOf(
                GroupUpdate(at(11), hours(morning, notice = true), hours(morning)),
                GroupUpdate(at(9), hours(morning), hours(morning, notice = true)),
                GroupUpdate(at(5), old = null, hours(morning)),
            ),
            groupUpdates(versions, "3.1"),
        )
    }

    @Test
    fun possibleHoursAreNoUpdate() =
        assertEquals(
            1,
            groupUpdates(listOf(version(5, morning, possible = evening), version(6, morning, possible = emptyList())), "3.1").size,
        )

    @Test
    fun emergencyAndBack() {
        val versions = listOf(version(5, morning), version(8, null, emergency = true), version(12, null), version(13, evening))

        assertEquals(
            listOf(
                GroupUpdate(at(13), GroupState.Waiting, hours(evening)),
                GroupUpdate(at(12), GroupState.Emergency, GroupState.Waiting),
                GroupUpdate(at(8), hours(morning), GroupState.Emergency),
                GroupUpdate(at(5), old = null, hours(morning)),
            ),
            groupUpdates(versions, "3.1"),
        )
    }

    @Test
    fun aDayThatStartsWithoutTheGroup() =
        assertEquals(
            listOf(GroupUpdate(at(6), old = null, hours(morning))),
            groupUpdates(listOf(version(5, null), version(6, morning)), "3.1"),
        )
}
