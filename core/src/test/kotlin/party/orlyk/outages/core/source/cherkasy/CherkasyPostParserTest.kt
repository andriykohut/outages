package party.orlyk.outages.core.source.cherkasy

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CherkasyPostParserTest {
    private val date = LocalDate(2026, 12, 17)
    private val publishedAt = LocalDateTime(2026, 12, 17, 21, 55)

    private fun content(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/cherkasy/$name")) { "missing test resource $name" }
            .use { Json.parseToJsonElement(it.readBytes().toString(Charsets.UTF_8)) }
            .jsonObject
            .getValue("data")
            .jsonObject
            .getValue("content")
            .jsonPrimitive.content

    private fun post(vararg lines: String) = lines.joinToString("") { "<p>$it</p>" }

    private fun parse(
        content: String,
        isUpdate: Boolean,
        date: LocalDate = this.date,
        publishedAt: LocalDateTime = this.publishedAt,
    ): ScheduleVersion = CherkasyPostParser.parse(CherkasySource.INFO, date, publishedAt, isUpdate, content)

    private fun assertRejected(
        content: String,
        expectedInMessage: String,
        isUpdate: Boolean = true,
        publishedAt: LocalDateTime = this.publishedAt,
    ) {
        val failure =
            assertFailsWith<ScheduleParseException>("$content was accepted") { parse(content, isUpdate, publishedAt = publishedAt) }
        assertTrue(expectedInMessage in failure.message.orEmpty(), "message was: ${failure.message}")
    }

    @Test
    fun firstPostOfADay() {
        val version = parse(content("post-18-first.json"), isUpdate = false, date = LocalDate(2026, 12, 18))

        assertEquals("cherkasy", version.sourceId)
        assertEquals(LocalDate(2026, 12, 18), version.date)
        assertEquals(publishedAt, version.publishedAt)
        assertEquals(SIX_QUEUES, version.groups.keys.toList())
        assertEquals(listOf(TimeRange(0, 60), TimeRange(540, 780), TimeRange(900, 1140), TimeRange(1320, 1440)), version.groups["5.2"])
        assertEquals(emptySet(), version.emergency)
    }

    @Test
    fun aGroupThatAnUpdateLeavesOutHasNoOutagesLeft() {
        val groups = parse(content("post-17-update.json"), isUpdate = true).groups

        assertEquals(SIX_QUEUES, groups.keys.toList())
        for (over in listOf("1.1", "1.2", "3.1")) assertEquals(emptyList(), groups[over], over)
        assertEquals(listOf(TimeRange(1320, 1440)), groups["2.1"])
        assertEquals(listOf(TimeRange(1140, 1380)), groups["3.2"])
    }

    @Test
    fun aFirstPostThatLeavesOutAGroupIsRejected() = assertRejected(content("post-17-update.json"), "1.1", isUpdate = false)

    /** No outage of a day can be over before the day begins. */
    @Test
    fun anUpdateBeforeItsDayThatLeavesOutAGroupIsRejected() =
        assertRejected(content("post-17-update.json"), "1.1", publishedAt = LocalDateTime(2026, 12, 16, 23, 40))

    @Test
    fun aGroupThatAPostForALaterPartOfTheDayLeavesOutHasNoOutages() {
        val christmas = LocalDate(2026, 12, 25)
        val published = LocalDateTime(2026, 12, 24, 20, 26)

        for (isUpdate in listOf(false, true)) {
            val groups = parse(content("post-25-first.json"), isUpdate, christmas, published).groups

            assertEquals(SIX_QUEUES, groups.keys.toList())
            for (without in listOf("1.2", "2.2", "3.2", "5.2")) assertEquals(emptyList(), groups[without], without)
            assertEquals(listOf(TimeRange(840, 960), TimeRange(1080, 1200), TimeRange(1320, 1440)), groups["5.1"])
            assertEquals(listOf(TimeRange(960, 1080)), groups["6.2"])
        }
    }

    @Test
    fun aFirstPostThatLeavesOutAGroupIsRejectedUnlessItIsForALaterPartOfTheDay() {
        val hours = "2.1 14:00 - 16:00"
        for (lines in listOf(
            listOf("17 грудня з 00:00 до 24:00 будуть застосовані графіки", hours),
            listOf("17 грудня з 15:00 до 24:00 будуть застосовані графіки", hours),
            listOf("17 грудня з 10:00 до 15:00 будуть застосовані графіки", hours),
            listOf("17 грудня будуть застосовані графіки, 18 грудня з 14:00 до 24:00 також", hours),
            listOf("17 грудня з 06:00 до 12:00 та 17 грудня з 14:00 до 24:00 будуть застосовані графіки", hours),
            listOf("17 грудня з 14:00 до 24:00 будуть застосовані графіки", hours, "Для інших черг графік без змін"),
        )) {
            assertRejected(post(*lines.toTypedArray()), "missing groups", isUpdate = false)
        }
    }

    @Test
    fun anUpdateThatLeavesOutGroupsAndMentionsThemOtherwiseIsRejected() {
        for (line in listOf(
            "Для інших черг графік без змін",
            "Черга 1 - без змін",
            "Решта підчерг: без змін",
            "Для решти груп змін немає",
        )) {
            assertRejected(post("2.1 12:00 - 14:00", line), line)
        }
    }

    @Test
    fun aPostWhoseTextIsForAnotherDayIsRejected() = assertRejected(content("post-18-first.json"), "18 грудня", isUpdate = false)

    @Test
    fun anUpdateWithoutAnyGroupIsRejected() = assertRejected(post("Графіки погодинних відключень 17 грудня не застосовуються."), "no group")

    @Test
    fun aRepeatedGroupIsRejected() = assertRejected(post("1.1 08:00 - 10:00", "1.1 12:00 - 14:00"), "1.1")

    @Test
    fun aLineThatOnlyLooksLikeAGroupLineIsRejected() {
        for (line in listOf(
            "1.1. 08:00 - 10:00",
            "Черга 1.1 08:00 - 10:00",
            "1.1 08:00 - 10:00 та 12:00",
            "1.1",
            "1.1. немає",
            "Черга:1.1 немає",
            "08:00 - 10:00",
            "7.1 08:00 - 10:00",
        )) {
            assertRejected(post("2.1 12:00 - 14:00", line), line)
        }
    }

    @Test
    fun hoursThatMakeNoSenseAreRejected() = assertRejected(post("2.1 12:00 - 10:00"), "2.1")

    @Test
    fun anEnDashAndOneDigitHoursAreRead() {
        val groups = parse(post("2.1 8:00–10:00, 12:00 – 14:00"), isUpdate = true).groups

        assertEquals(listOf(TimeRange(480, 600), TimeRange(720, 840)), groups["2.1"])
    }
}
