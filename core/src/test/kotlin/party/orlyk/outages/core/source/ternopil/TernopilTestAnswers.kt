package party.orlyk.outages.core.source.ternopil

internal const val DAY_WITH_POWER = "................................................"

/** The operator's real answer for Чортків, group 6.1 of the south, on 15 December 2026: that day and the next. */
internal val SAVED_ANSWER: String = checkNotNull(TernopilSourceTest::class.java.getResource("/ternopil/919-2026-12-15.json")).readText()

/** An answer of the API with [days]; null is how it says that no day is published. */
internal fun testAnswer(vararg days: String?): String =
    """{"@type":"hydra:Collection","hydra:member":${if (days.contentEquals(
            arrayOf(null),
        )
    ) {
        "null"
    } else {
        days.toList()
    }},"hydra:totalItems":0}"""

/**
 * One day of an answer. [rows] has a letter for each half-hour of a group: "." for power, "#" for an outage, "?" for
 * switching, and any other letter for itself.
 */
internal fun testDay(
    vararg rows: Pair<String, String>,
    date: String = "2026-12-15T00:00:00Z",
    created: String = "2026-12-15T09:39:05Z",
): String {
    val tables =
        rows.joinToString { (group, row) ->
            val times =
                row.withIndex().joinToString { (slot, letter) ->
                    val start = "${(slot / 2).toString().padStart(2, '0')}:${if (slot % 2 == 0) "00" else "30"}"
                    "\"$start\":\"${mapOf('.' to "0", '#' to "1", '?' to "10")[letter] ?: letter}\""
                }
            "\"$group\":{\"times\":{$times}}"
        }
    return """{"id":72,"dateCreate":"$created","dateGraph":"$date","dataJson":{$tables}}"""
}
