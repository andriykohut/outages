package party.orlyk.outages.core.diff

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleDiffTest {
    private val date = LocalDate(2026, 12, 16)

    private val fixture: ScheduleVersion =
        LoeScheduleParser.parse(
            checkNotNull(javaClass.getResourceAsStream("/loe/today-2026-12-16.html")) { "missing test resource" }
                .use { it.readBytes().toString(Charsets.UTF_8) },
        )!!

    @Test
    fun onlyChangedGroups() {
        val current = fixture.copy(groups = fixture.groups + ("3.1" to listOf(TimeRange(1020, 1230))))

        assertEquals(
            listOf(GroupChange("3.1", date, listOf(TimeRange(360, 570), TimeRange(990, 1200)), listOf(TimeRange(1020, 1230)))),
            diff(fixture, current),
        )
    }

    @Test
    fun changesAreSortedByGroup() {
        val current =
            fixture.copy(
                groups = fixture.groups + ("6.2" to emptyList()) + ("1.2" to emptyList()) + ("3.1" to emptyList()),
            )

        assertEquals(listOf("1.2", "3.1", "6.2"), diff(fixture, current).map { it.group })
    }

    @Test
    fun firstPublicationListsAll() {
        val changes = diff(null, fixture)

        assertEquals(12, changes.size)
        assertTrue(changes.all { it.old == null })
        assertEquals(fixture.groups.keys.sorted(), changes.map { it.group })
        assertEquals(fixture.groups["3.1"], changes.single { it.group == "3.1" }.new)
    }

    @Test
    fun groupMissingFromPreviousCountsAsFirstPublication() {
        val previous = fixture.copy(groups = fixture.groups - "3.1")

        assertEquals(
            listOf(GroupChange("3.1", date, null, fixture.groups.getValue("3.1"))),
            diff(previous, fixture),
        )
    }

    @Test
    fun identicalIsEmpty() {
        assertEquals(emptyList(), diff(fixture, fixture.copy(publishedAt = LocalDateTime(2026, 12, 16, 8, 0))))
    }

    @Test
    fun rejectsDifferentDates() {
        assertFailsWith<IllegalArgumentException> { diff(fixture, fixture.copy(date = LocalDate(2026, 12, 17))) }
    }

    @Test
    fun rejectsDifferentSources() {
        assertFailsWith<IllegalArgumentException> { diff(fixture, fixture.copy(sourceId = "other")) }
    }

    @Test
    fun emergencyIsAChangeEachWay() {
        val hours = fixture.groups.getValue("3.1")
        val emergency = fixture.copy(groups = fixture.groups - "3.1", emergency = setOf("3.1"))

        assertEquals(listOf(GroupChange("3.1", date, old = hours, new = emptyList(), emergency = true)), diff(fixture, emergency))
        assertEquals(listOf(GroupChange("3.1", date, old = null, new = hours)), diff(emergency, fixture))
        assertEquals(emptyList(), diff(emergency, emergency))
    }

    @Test
    fun firstVersionListsGroupsUnderEmergencyInOrder() {
        val hours = listOf(TimeRange(360, 570))
        val current = fixture.copy(groups = mapOf("3.1" to hours, "1.1" to hours), emergency = setOf("4.1", "2.1"))

        assertEquals(
            listOf(
                GroupChange("1.1", date, null, hours),
                GroupChange("2.1", date, null, emptyList(), emergency = true),
                GroupChange("3.1", date, null, hours),
                GroupChange("4.1", date, null, emptyList(), emergency = true),
            ),
            diff(null, current),
        )
    }

    @Test
    fun aNoticeIsAChangeOfEveryGroupEachWay() {
        val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
        val notice = fixture.copy(emergencyNoticeAt = noticeAt)

        assertEquals(
            fixture.groups.keys
                .sorted()
                .map { GroupChange(it, date, fixture.groups[it], fixture.groups.getValue(it), emergencyNoticeAt = noticeAt) },
            diff(fixture, notice),
        )
        assertEquals(
            fixture.groups.keys
                .sorted()
                .map { GroupChange(it, date, fixture.groups[it], fixture.groups.getValue(it)) },
            diff(notice, fixture),
        )
        assertEquals(emptyList(), diff(notice, notice))
    }

    @Test
    fun aChangeOfHoursCarriesTheNotice() {
        val notice = fixture.copy(emergencyNoticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30))
        val moved = listOf(TimeRange(1020, 1230))
        val current = notice.copy(groups = notice.groups + ("3.1" to moved))

        assertEquals(
            listOf(GroupChange("3.1", date, fixture.groups["3.1"], moved, emergencyNoticeAt = notice.emergencyNoticeAt)),
            diff(notice, current),
        )
    }

    @Test
    fun describesEmergency() {
        val first = GroupChange("3.1", date, null, emptyList(), emergency = true)

        assertEquals("екстрені відключення", first.describe())
        assertEquals("16:30–20:00 → екстрені відключення", first.copy(old = listOf(TimeRange(990, 1200))).describe())
    }

    @Test
    fun describesChange() =
        assertEquals(
            "16:30–20:00 → 17:00–20:30",
            GroupChange("3.1", date, listOf(TimeRange(990, 1200)), listOf(TimeRange(1020, 1230))).describe(),
        )

    @Test
    fun describesCleared() =
        assertEquals(
            "06:00–09:30 → без відключень",
            GroupChange("1.1", date, listOf(TimeRange(360, 570)), emptyList()).describe(),
        )

    @Test
    fun describesFirstPublicationWithoutArrow() {
        val change = GroupChange("3.1", date, null, listOf(TimeRange(360, 570), TimeRange(990, 1200)))

        assertNull(change.old)
        assertEquals("06:00–09:30, 16:30–20:00", change.describe())
    }
}
