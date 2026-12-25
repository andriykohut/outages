package party.orlyk.outages.core.source.chernivtsi

internal const val POWER = "<u>з</u>"
private const val OUTAGE = "<o>в</o>"
private const val MAYBE_POWER = "<s>мз</s>"

/** The rows of 22 December 2026 as [testPage] takes them. Group 7 had no outages. */
internal val SCHEDULE_OF_22_DECEMBER: Map<String, String> =
    mapOf(
        "1" to listOf(14),
        "2" to listOf(10),
        "3" to listOf(12),
        "4" to listOf(8),
        "5" to listOf(16),
        "6" to listOf(10),
        "8" to listOf(16),
        "9" to listOf(18),
        "10" to listOf(8, 18),
        "11" to listOf(12),
        "12" to listOf(14),
    ).mapValues { (_, starts) ->
        starts.fold("з".repeat(48)) { row, hour -> row.replaceRange(hour * 2, hour * 2 + 5, "ввввм") }
    }

/** Like [String.replace], but fails if [old] is not in the page. */
internal fun String.replacing(
    old: String,
    new: String,
): String {
    check(old in this) { "\"$old\" is not in the page" }
    return replace(old, new)
}

/**
 * The operator's page as it was on 25 December 2026, with another time at which it was [opened], another [date] of its table,
 * the table [hidden] or not, and other [rows]. When the table is of the day on which the page is opened, the page has the
 * mark of the present hour, as the operator's does.
 *
 * A row is a letter for each half-hour: "з" for power, "в" for an outage and "м" for the operator's «мз». A group that is
 * not in [rows] keeps its row, which has power all day.
 */
internal fun testPage(
    opened: String = "25.12.2026 о 14:01",
    date: String = "23.12.2026",
    hidden: Boolean = true,
    rows: Map<String, String> = emptyMap(),
): String {
    val saved =
        checkNotNull(ChernivtsiPageParserTest::class.java.getResourceAsStream("/chernivtsi/2026-12-25.html"))
            .use { it.readBytes().toString(Charsets.UTF_8) }
    val time = opened.substringAfter(" о ")
    val presentHour =
        "<div id=\"active_h\" data-id=\"${time.substringBefore(':').toInt()}\"><span><i>more_horiz</i><font>" +
            "<font>Відкрито о <b>$time</b></font><o><i>close</i>приховати мітку часу</o></font></span></div>"
    val page =
        saved
            .replacing(
                "Сторінку відкрито 25.12.2026 о 14:01",
                "Сторінку відкрито $opened" + if (opened.startsWith(date)) presentHour else "",
            ).replacing("<p>23.12.2026", "<p>$date")
            .replacing("<div id=\"gsv_24h\"></div>", if (hidden) "<div id=\"gsv_24h\"></div>" else "")
    return rows.entries.fold(page) { changed, (group, letters) ->
        val start = "<div id=\"inf$group\" data-id=\"$group\">"
        val cells = letters.map { mapOf('з' to POWER, 'в' to OUTAGE, 'м' to MAYBE_POWER).getValue(it) }
        changed.replacing(start + POWER.repeat(48), start + cells.joinToString(""))
    }
}
