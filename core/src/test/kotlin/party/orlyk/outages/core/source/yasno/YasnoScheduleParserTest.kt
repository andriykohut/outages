package party.orlyk.outages.core.source.yasno

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class YasnoScheduleParserTest {
    private val kyiv = info("dtek-kem")
    private val dnipro = info("dtek-dnem")
    private val cek = info("cek")

    private val document = document("cek")

    private val today = LocalDate(2026, 12, 23)
    private val tomorrow = LocalDate(2026, 12, 24)
    private val hours11 = listOf(TimeRange(90, 510), TimeRange(750, 1140), TimeRange(1350, 1440))

    private fun info(id: String): SourceInfo = YasnoSource.OPERATORS.single { it.info.id == id }.info

    private fun document(id: String): JsonObject =
        checkNotNull(javaClass.getResourceAsStream("/yasno/$id-2026-12-23.json")) { "missing test resource $id" }
            .use { Json.parseToJsonElement(it.readBytes().toString(Charsets.UTF_8)).jsonObject }

    private fun JsonObject.with(
        key: String,
        value: JsonElement,
    ) = JsonObject(this + (key to value))

    private fun JsonObject.without(key: String) = JsonObject(this - key)

    private fun JsonObject.group(
        id: String,
        change: (JsonObject) -> JsonObject,
    ) = with(id, change(getValue(id).jsonObject))

    private fun JsonObject.everyGroup(change: (JsonObject) -> JsonObject) = JsonObject(mapValues { change(it.value.jsonObject) })

    private fun JsonObject.day(
        day: String,
        change: (JsonObject) -> JsonObject,
    ) = with(day, change(getValue(day).jsonObject))

    private fun JsonObject.text(
        key: String,
        value: String,
    ) = with(key, JsonPrimitive(value))

    private fun slots(vararg slots: Triple<Int, Int, String>) =
        JsonArray(
            slots.map { (start, end, type) ->
                JsonObject(mapOf("start" to JsonPrimitive(start), "end" to JsonPrimitive(end), "type" to JsonPrimitive(type)))
            },
        )

    /** The ЦЕК document with today's status and slots of group 1.1 replaced. */
    private fun today11(
        status: String = "ScheduleApplies",
        slots: JsonArray,
    ) = document.group("1.1") { group -> group.day("today") { it.text("status", status).with("slots", slots) } }

    private fun parse(document: JsonObject): List<ScheduleVersion> = YasnoScheduleParser.parse(cek, document)

    private fun assertRejected(
        document: JsonObject,
        expectedInMessage: String,
    ) {
        val failure = assertFailsWith<ScheduleParseException> { parse(document) }
        assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun kyivUnderEmergency() {
        val versions = YasnoScheduleParser.parse(kyiv, document("dtek-kem"))

        assertEquals(listOf(today, tomorrow), versions.map { it.date })
        for (version in versions) {
            assertEquals("dtek-kem", version.sourceId)
            assertEquals(LocalDateTime(2026, 12, 22, 23, 41, 49), version.publishedAt)
            assertEquals(emptyMap(), version.groups)
            assertEquals((1..60).map { "$it.1" }.toSet(), version.emergency)
        }
    }

    @Test
    fun dniproBeforeTomorrowIsPublished() {
        val (version, waiting) = YasnoScheduleParser.parse(dnipro, document("dtek-dnem"))

        assertEquals("dtek-dnem", version.sourceId)
        assertEquals(today, version.date)
        assertEquals(LocalDateTime(2026, 12, 23, 18, 45, 1), version.publishedAt)
        assertEquals(18, version.groups.size)
        assertEquals(emptyList(), version.groups["1.1"])
        assertEquals(emptySet(), version.emergency)
        assertEquals(ScheduleVersion("dtek-dnem", tomorrow, LocalDateTime(2026, 12, 23, 18, 45, 1), emptyMap()), waiting)
    }

    @Test
    fun waitingDayWithSlotsHasNoGroups() {
        val (version, waiting) = parse(document)

        assertEquals("cek", version.sourceId)
        assertEquals(today, version.date)
        assertEquals(LocalDateTime(2026, 12, 23, 9, 36, 11), version.publishedAt)
        assertEquals(12, version.groups.size)
        assertEquals(hours11, version.groups["1.1"])
        assertEquals(emptySet(), version.emergency)
        assertEquals(ScheduleVersion("cek", tomorrow, LocalDateTime(2026, 12, 23, 9, 36, 11), emptyMap()), waiting)
    }

    @Test
    fun noOutagesIsAnEmptyList() {
        val version = parse(today11("NoOutages", slots())).first()

        assertEquals(emptyList(), version.groups["1.1"])
        assertEquals(12, version.groups.size)
    }

    @Test
    fun emergencyGroupHasNoHours() {
        val original = parse(document).first()

        val version = parse(today11("EmergencyShutdowns", slots(Triple(0, 1440, "Definite")))).first()

        assertEquals(setOf("1.1"), version.emergency)
        assertEquals(original.groups - "1.1", version.groups)
    }

    @Test
    fun waitingGroupIsLeftOut() {
        val original = parse(document).first()

        val version = parse(today11("WaitingForSchedule", slots(Triple(0, 1440, "NotPlanned")))).first()

        assertEquals(emptySet(), version.emergency)
        assertEquals(original.groups - "1.1", version.groups)
    }

    @Test
    fun publishedAtIsTheLatestUpdate() {
        val changed =
            document
                .group("1.1") { it.text("updatedOn", "2026-12-23T06:00:00+00:00") }
                .group("3.2") { it.text("updatedOn", "2026-12-23T08:15:00+00:00") }

        assertEquals(LocalDateTime(2026, 12, 23, 10, 15), parse(changed).first().publishedAt)
    }

    @Test
    fun unknownKeyIsIgnored() {
        val changed = document.group("1.1") { group -> group.text("note", "x").day("today") { it.text("comment", "y") } }

        assertEquals(parse(document), parse(changed))
    }

    @Test
    fun rejectsUnknownStatus() = assertRejected(today11("Cancelled", slots()), "Cancelled")

    @Test
    fun rejectsUnknownSlotType() = assertRejected(today11(slots = slots(Triple(0, 1440, "Possible"))), "Possible")

    @Test
    fun rejectsAddedGroup() = assertRejected(document.with("7.1", document.getValue("1.1")), "7.1")

    @Test
    fun rejectsMissingGroup() = assertRejected(document.without("6.2"), "6.2")

    @Test
    fun rejectsMissingDay() = assertRejected(document.group("1.1") { it.without("tomorrow") }, "tomorrow")

    @Test
    fun rejectsMissingUpdatedOn() = assertRejected(document.group("1.1") { it.without("updatedOn") }, "updatedOn")

    @Test
    fun rejectsUpdatedOnThatIsNotATime() = assertRejected(document.group("1.1") { it.text("updatedOn", "yesterday") }, "yesterday")

    @Test
    fun rejectsGroupWithAnotherDate() =
        assertRejected(
            document.group("2.1") { group -> group.day("today") { it.text("date", "2026-12-22T00:00:00+02:00") } },
            "differ",
        )

    @Test
    fun rejectsTomorrowThatIsNotTheDayAfterToday() =
        assertRejected(
            document.everyGroup { group -> group.day("tomorrow") { it.text("date", "2026-12-25T00:00:00+02:00") } },
            "day after",
        )

    @Test
    fun rejectsDateThatIsNotMidnightInKyiv() =
        assertRejected(
            document.everyGroup { group -> group.day("today") { it.text("date", "2026-12-23T00:00:00+00:00") } },
            "midnight",
        )

    @Test
    fun rejectsScheduleWithoutSlots() = assertRejected(today11(slots = slots()), "do not cover")

    @Test
    fun rejectsSlotsNotStartingAtMidnight() = assertRejected(today11(slots = slots(Triple(30, 1440, "Definite"))), "do not cover")

    @Test
    fun rejectsSlotsNotEndingAtMidnight() = assertRejected(today11(slots = slots(Triple(0, 1410, "Definite"))), "do not cover")

    @Test
    fun rejectsGapBetweenSlots() =
        assertRejected(today11(slots = slots(Triple(0, 600, "Definite"), Triple(630, 1440, "NotPlanned"))), "do not cover")

    @Test
    fun rejectsSlotPastTheEndOfTheDay() = assertRejected(today11(slots = slots(Triple(0, 1470, "Definite"))), "do not cover")

    @Test
    fun rejectsReversedSlot() =
        assertRejected(
            today11(slots = slots(Triple(0, 600, "Definite"), Triple(600, 500, "Definite"), Triple(500, 1440, "Definite"))),
            "do not cover",
        )

    @Test
    fun rejectsNoOutagesWithADefiniteSlot() = assertRejected(today11("NoOutages", slots(Triple(0, 1440, "Definite"))), "Definite")

    /** The slots of ЦЕК's group 3.2 for 2 January 2027; the operator's channel gave 00:00-03:00 and 20:30-22:00. */
    @Test
    fun outageHoldsWhereASlotWithoutOneOverlapsIt() {
        val sent =
            slots(
                Triple(0, 1230, "NotPlanned"),
                Triple(0, 180, "Definite"),
                Triple(180, 1230, "NotPlanned"),
                Triple(1230, 1320, "Definite"),
                Triple(1320, 1440, "NotPlanned"),
            )

        assertEquals(listOf(TimeRange(0, 180), TimeRange(1230, 1320)), parse(today11(slots = sent)).first().groups["1.1"])
    }

    @Test
    fun outagesInAnyOrderAreSortedAndMerged() {
        val sent =
            slots(
                Triple(900, 1000, "Definite"),
                Triple(0, 1440, "NotPlanned"),
                Triple(60, 120, "Definite"),
                Triple(120, 180, "Definite"),
                Triple(950, 1100, "Definite"),
            )

        assertEquals(listOf(TimeRange(60, 180), TimeRange(900, 1100)), parse(today11(slots = sent)).first().groups["1.1"])
    }
}
