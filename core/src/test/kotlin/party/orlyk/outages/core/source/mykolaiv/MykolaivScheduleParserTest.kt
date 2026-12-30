package party.orlyk.outages.core.source.mykolaiv

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.formatRanges
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MykolaivScheduleParserTest {
    private val queues = resource("queues.json")
    private val slots = resource("time-series.json")

    private fun resource(name: String): String = checkNotNull(javaClass.getResource("/mykolaiv/$name")).readText()

    private fun array(json: String): JsonArray = Json.parseToJsonElement(json).jsonArray

    private fun cell(
        queue: Int,
        slot: Int,
        type: String,
    ) = """{"id":1,"outage_schedule_id":1,"time_series_id":$slot,"outage_queue_id":$queue,""" +
        """"created_at":"2026-12-24T20:16:39.000000Z","updated_at":"2026-12-24T20:16:39.000000Z","type":"$type"}"""

    private fun day(
        vararg cells: String,
        from: String = "2026-12-24T22:00:00.000000Z",
    ) = """{"id":1,"from":"$from","to":"2026-12-25T21:59:00.000000Z","series":[${cells.joinToString(",")}]}"""

    /** The cells of group 1.1 for [row], which has a character for each half-hour: "#" is OFF, "S" SURE_OFF, "p" PROBABLY_OFF, "o" POSSIBLE_OUTAGE. */
    private fun cells(row: String): Array<String> {
        assertEquals(48, row.length, row)
        val types = mapOf('#' to "OFF", 'S' to "SURE_OFF", 'p' to "PROBABLY_OFF", 'o' to "POSSIBLE_OUTAGE")
        return row.mapIndexedNotNull { i, c -> types[c]?.let { cell(QUEUE_1_1, i + 1, it) } }.toTypedArray()
    }

    private fun parse(
        vararg days: String,
        queues: String = this.queues,
        slots: String = this.slots,
    ): CurrentResult = MykolaivScheduleParser.parse(MykolaivSource.INFO, array(queues), array(slots), array("[${days.joinToString(",")}]"))

    private fun version(vararg cells: String): ScheduleVersion {
        val result = parse(day(*cells))
        assertEquals(emptyList(), result.parseFailures.map { it.message })
        return result.versions.single()
    }

    private fun hours(vararg cells: String): String = version(*cells).groups.getValue("1.1").formatRanges()

    private fun possible(row: String): String =
        version(*cells(row))
            .possible
            .orEmpty()
            .getValue("1.1")
            .formatRanges()

    /** Asserts that [day] is a failure of its own beside the version of another day. */
    private fun assertDayRejected(
        day: String,
        expectedInMessage: String,
    ) {
        val other = day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), from = "2026-12-25T22:00:00.000000Z")
        val result = parse(day, other)
        assertEquals(listOf(LocalDate(2026, 12, 26)), result.versions.map { it.date })
        val message =
            result.parseFailures
                .single()
                .message
                .orEmpty()
        assertTrue(expectedInMessage in message, "message was: $message")
    }

    @Test
    fun theHoursAreThoseTheOperatorAnnounced() {
        val result =
            MykolaivScheduleParser.parse(
                MykolaivSource.INFO,
                array(queues),
                array(slots),
                array(resource("active-2026-12-25.json")),
            )

        val version = result.versions.single()
        assertEquals(emptyList(), result.parseFailures)
        assertEquals("mykolaiv", version.sourceId)
        assertEquals(LocalDate(2026, 12, 25), version.date)
        assertEquals(LocalDateTime(2026, 12, 24, 22, 16, 39), version.publishedAt)
        assertEquals(SIX_QUEUES, version.groups.keys.toList())
        assertEquals(
            mapOf(
                "1.1" to "16:00–18:00",
                "1.2" to "20:00–22:00",
                "2.1" to "16:00–18:00",
                "4.2" to "18:00–20:00",
                "5.1" to "14:00–16:00",
                "6.1" to "14:00–16:00",
                "6.2" to "18:00–20:00",
            ),
            version.groups.filterValues { it.isNotEmpty() }.mapValues { it.value.formatRanges() },
        )
        assertEquals(SIX_QUEUES, version.possible?.keys?.toList())
        assertEquals(
            listOf(
                "02:00–06:00, 08:00–12:00, 14:00–16:00, 20:00–24:00",
                "02:00–06:00, 08:00–12:00, 14:00–18:00, 20:00–24:00",
                "00:00–04:00, 06:00–10:00, 12:00–16:00, 20:00–22:00",
            ),
            listOf("1.1", "2.2", "6.2").map {
                version.possible
                    .orEmpty()
                    .getValue(it)
                    .formatRanges()
            },
        )
    }

    /** Rows of the operator's grids and the hours it announced for them in its channel. */
    @Test
    fun switchingCountsOnlyAsAPartOfAnOutage() {
        val announced =
            mapOf(
                "...............p####p.......p#####p............." to "07:30–10:30, 14:00–17:30",
                // Longer than one half-hour beside an outage: the rest is only possible.
                ".ppp########p....p##########p....p##########p..." to "01:30–06:30, 08:30–14:30, 16:30–22:30",
                "###ppppp....p##########p....p######ppppp....p###" to "00:00–02:00, 06:00–12:00, 14:00–18:00, 22:00–24:00",
                ".p##########p....p##########p....p#########pp..." to "00:30–06:30, 08:30–14:30, 16:30–22:00",
                // Away from any outage.
                "ppp....p##########p....p##########p....p########" to "03:30–09:30, 11:30–17:30, 19:30–24:00",
                "########p....p##########p....p##########p....ppp" to "00:00–04:30, 06:30–12:30, 14:30–20:30",
                // An outage of an hour.
                "...............p#####p.......p#####p.......pp..." to "07:30–11:00, 14:30–18:00, 21:30–22:30",
                // The rest of the outage is on the day before or after.
                "p........p#####p.......p#####p.......p#####p...." to "00:00–00:30, 04:30–08:00, 11:30–15:00, 18:30–22:00",
                "####p.......p#########p....p###########p.......p" to "00:00–02:30, 06:00–11:30, 13:30–20:00, 23:30–24:00",
            )
        for ((row, hours) in announced) assertEquals(hours, hours(*cells(row)), row)
    }

    @Test
    fun anOutageThatWasCalledOffIsNotOne() {
        assertEquals("22:00–24:00", hours(*cells("................ppppppp.....................p###")))
    }

    @Test
    fun aPossibleOutageIsNotOne() {
        val row = "....oooooooo....oooooooo....oooooooo....oooooooo"

        assertEquals("без відключень", hours(*cells(row)))
        assertEquals("02:00–06:00, 08:00–12:00, 14:00–18:00, 20:00–24:00", possible(row))
    }

    @Test
    fun switchingThatIsNoPartOfAnOutageIsAPossibleOne() {
        assertEquals("08:00–11:30", possible("................ppppppp.....................p###"))
        assertEquals("02:00–04:00, 16:30–18:30", possible("###ppppp....p##########p....p###ppppp...p######p"))
        assertEquals("01:30–02:30", possible("...oop####p....................................."))
    }

    @Test
    fun oneHalfHourOfSwitchingAloneIsAPossibleOutage() {
        val possibleHours =
            mapOf(
                // Like group 2.2 on 29 December 2026, when its outage from 22:00 was called off. Which half-hour stayed is not known.
                "oooo....oooooooo....oooooooo....oooooooo....pooo" to "00:00–02:00, 04:00–08:00, 10:00–14:00, 16:00–20:00, 22:00–24:00",
                "..............p................................." to "07:00–07:30",
            )
        for ((row, possible) in possibleHours) {
            assertEquals("без відключень", hours(*cells(row)), row)
            assertEquals(possible, possible(row), row)
        }
    }

    @Test
    fun aDayWithoutPossibleOutagesSaysSo() {
        assertEquals(SIX_QUEUES.associateWith { emptyList() }, version(*cells("..p##p..........................................")).possible)
    }

    @Test
    fun anAddedOutageIsOne() {
        assertEquals("01:30–08:30, 15:30–19:00", hours(*cells("...pSSSSSSS#####poooo..oooooooopSSSSSp..........")))
    }

    /** The operator saves the added outages after the switching, so an end without switching is not a day that was read too early. */
    @Test
    fun anAddedOutageCanEndWithoutSwitching() {
        val outages =
            mapOf(
                // Group 6.2 on 30 December 2026.
                "oooo....oooooooo....pSSSS##p....pSSSSSSS....p##p" to "10:00–14:00, 16:00–20:00, 22:00–24:00",
                "....SSS#p......p##S....SS......................." to "02:00–04:30, 07:30–09:30, 11:30–12:30",
                "...............................................S" to "23:30–24:00",
            )
        for ((row, hours) in outages) assertEquals(hours, hours(*cells(row)), row)
    }

    @Test
    fun ofSeveralStatesTheOneThatTheOperatorsSiteShowsCounts() {
        // Between two half-hours in which an outage is possible.
        fun of(vararg types: String): String {
            val around = listOf(cell(QUEUE_1_1, 20, "POSSIBLE_OUTAGE"), cell(QUEUE_1_1, 22, "POSSIBLE_OUTAGE"))
            return hours(*(around + types.map { cell(QUEUE_1_1, 21, it) }).toTypedArray())
        }

        assertEquals("10:00–10:30", of("OFF", "POSSIBLE_OUTAGE"))
        assertEquals("10:00–10:30", of("POSSIBLE_OUTAGE", "OFF"))
        assertEquals("10:00–10:30", of("SURE_OFF", "ENABLE"))
        assertEquals("10:00–10:30", of("ENABLE", "OFF"))
        assertEquals("без відключень", of("OFF", "ENABLE"))
        assertEquals("без відключень", of("ENABLE", "POSSIBLE_OUTAGE"))
    }

    @Test
    fun aDayIsTheOneInKyiv() {
        val winter = day(cell(QUEUE_1_1, 48, "PROBABLY_OFF"), from = "2027-03-27T22:00:00.000000Z")
        val summer = day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), from = "2027-03-28T21:00:00.000000Z")

        val versions = parse(summer, winter).versions

        assertEquals(listOf(LocalDate(2027, 3, 28), LocalDate(2027, 3, 29)), versions.map { it.date })
        assertEquals(listOf("23:30–24:00", "00:00–00:30"), versions.map { it.groups.getValue("1.1").formatRanges() })
    }

    @Test
    fun aDayIsPublishedWhenItsLastCellWas() {
        val later = cell(QUEUE_1_1, 2, "OFF").replace("20:16:39", "20:16:41")

        val version = parse(day(cell(QUEUE_1_1, 1, "OFF"), later, cell(QUEUE_1_1, 3, "PROBABLY_OFF"))).versions.single()

        assertEquals(LocalDateTime(2026, 12, 24, 22, 16, 41), version.publishedAt)
    }

    @Test
    fun aDayThatIsNotUnderstoodDoesNotHoldBackTheOther() {
        assertDayRejected(day(cell(QUEUE_1_1, 1, "MAYBE")), "unknown state \"MAYBE\"")
        assertDayRejected(day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), cell(1, 1, "OFF")), "unknown queue 1")
        assertDayRejected(day(cell(QUEUE_1_1, 49, "OFF")), "unknown half-hour 49")
        assertDayRejected(day(), "no half-hours")
        assertDayRejected(day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), from = "2026-12-24T21:00:00.000000Z"), "not midnight in Kyiv")
        assertDayRejected(day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), from = "25.12.2026"), "not a time")
        assertDayRejected("""{"from":"2026-12-24T22:00:00.000000Z"}""", "series")
        assertDayRejected("null", "unexpected")
    }

    /** The operator saves the outages before the switching around them, so these are days that are not saved in full. */
    @Test
    fun anOutageWithoutTheSwitchingAroundItIsRejected() {
        for (row in listOf(
            "...............####................oooooooo.....",
            "..............p####................oooooooo.....",
            "...............####p...............oooooooo.....",
            "#...............................................",
            // An added outage next to it is saved, but not the switching on the other side.
            "...........SSSS####................oooooooo.....",
        )) {
            assertDayRejected(day(*cells(row)), "2026-12-25, group 1.1: an outage without switching next to it")
        }
    }

    @Test
    fun aDateListedTwiceIsJoined() {
        val morning = day(*cells("..p##p.........................................."))
        val evening = day(*cells("....................................p##p........"))
        val next = day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"), from = "2026-12-25T22:00:00.000000Z")

        val versions = parse(morning, evening, next).versions

        assertEquals(listOf(LocalDate(2026, 12, 25), LocalDate(2026, 12, 26)), versions.map { it.date })
        assertEquals(listOf("01:00–03:00, 18:00–20:00", "00:00–00:30"), versions.map { it.groups.getValue("1.1").formatRanges() })
    }

    @Test
    fun aDateListedTwiceIsRejectedWhenOneOfTheTwoIsNotUnderstood() {
        val result = parse(day(*cells("..p##p..........................................")), day(cell(QUEUE_1_1, 40, "MAYBE")))

        assertEquals(emptyList(), result.versions)
        assertEquals(1, result.parseFailures.size)
    }

    @Test
    fun otherQueuesOrHalfHoursAreRejected() {
        val day = day(cell(QUEUE_1_1, 1, "PROBABLY_OFF"))

        for (changed in listOf(
            "[]",
            "[{}]",
            queues.replace("\"6.2\"", "\"7.1\""),
            queues.replace("\"6.2\"", "\"6.1\""),
            queues.replace("\"id\":15,", "\"id\":14,"),
        )) {
            assertFailsWith<ScheduleParseException>(changed) { parse(day, queues = changed) }
        }
        for (changed in listOf(
            "[]",
            "[{}]",
            slots.replace("\"start\":\"10:30:00\"", "\"start\":\"10:45:00\""),
            slots.replace("\"end\":\"10:30:00\"", "\"end\":\"10:45:00\""),
            slots.replace("\"id\":2,", "\"id\":1,"),
        )) {
            assertFailsWith<ScheduleParseException>(changed) { parse(day, slots = changed) }
        }
    }

    private companion object {
        /** The operator's id for group 1.1. */
        const val QUEUE_1_1 = 14
    }
}
