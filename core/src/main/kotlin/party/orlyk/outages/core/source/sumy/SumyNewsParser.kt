package party.orlyk.outages.core.source.sumy

import kotlinx.datetime.DateTimeArithmeticException
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.atTime
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.EmergencyAnnouncement
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.htmlLines
import kotlin.time.Instant

/**
 * A post among the news of Сумиобленерго.
 *
 * @property listedOn the date that the site sorts posts by: the day of a schedule, mostly, and else that of publication.
 * @property isSchedule whether the post has a schedule or calls one off. An article about schedules does not count.
 * @property day the one day that a schedule names, or null if it names none, more than one, or one that is not close to
 * the publication.
 * @property pictures the links of the pictures in the text.
 * @property announcements what an announcement of emergency shutdowns says, and nothing for any other post.
 */
internal class SumyPost(
    val title: String,
    val listedOn: LocalDate,
    val publishedAt: LocalDateTime,
    val isSchedule: Boolean,
    val day: LocalDate?,
    val pictures: List<String>,
    val announcements: List<EmergencyAnnouncement>,
)

/** Parser for the pages of news of Сумиобленерго, whose posts are in the data that Next.js puts into a page's scripts. */
internal object SumyNewsParser {
    private const val SCHEDULES = "ГПВ"

    /** For a post about schedules that is not in the category [SCHEDULES]. */
    private val ABOUT_SCHEDULE = Regex("ГПВ|погодинних відключень", RegexOption.IGNORE_CASE)
    private val DAY = Regex("""(?<!\d)(\d{2})-(\d{2})-(\d{4})(?!\d)""")
    private val PICTURE = Regex("""<img[^<>]* src="([^"]*)"""")
    private val NOT_IN_FORCE = Regex("не (?:застосов|ді)|скасов", RegexOption.IGNORE_CASE)

    private val EMERGENCY = Regex("введен[іо] (?:спеціальні )?графіки аварійних відключень", RegexOption.IGNORE_CASE)

    /** A line that the operator adds to an announcement later on the day, such as "О 15:14 ГАВ скасовані". */
    private val ADDED_LINE = Regex("""^Об? ?([01]?\d|2[0-3]):([0-5]\d)(?!\d)""")

    /** The ordinary and the special emergency shutdowns, which the operator starts and ends separately. */
    private val EMERGENCY_KINDS =
        mapOf(
            "ГАВ" to Regex("""(?<!\p{L}|Спец )ГАВ|(?<!спеціальні )графіки аварійних""", RegexOption.IGNORE_CASE),
            "СпецГАВ" to Regex("""Спец ?ГАВ|СГАВ|спеціальні графіки аварійних""", RegexOption.IGNORE_CASE),
        )
    private val EMERGENCY_STARTS = Regex("введен", RegexOption.IGNORE_CASE)
    private val EMERGENCY_ENDS = Regex("ГАВ скасовані|відміна (?:Спец)?ГАВ", RegexOption.IGNORE_CASE)

    /** For the end of the shutdowns for only some queues, as in "відміна ГАВ для 1-5 черг". */
    private const val QUEUES = "черг"

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Entry(
        val title: String,
        val date: String,
        val createdAt: String,
        val categories: List<Category>,
        val content: Content,
    )

    @Serializable
    private class Category(
        val name: String,
    )

    @Serializable
    private class Content(
        val content: String,
    )

    /**
     * Returns the posts on [page], in its order: by [SumyPost.listedOn], the latest first.
     *
     * @throws SourceFetchException if there are none.
     * @throws ScheduleParseException if the data or a post is not in the known form.
     */
    fun parse(page: String): List<SumyPost> {
        try {
            val rows = rows(page)
            val news = rows.values.firstOrNull { "\"newsItems\":" in it }?.let { find(Json.parseToJsonElement(it), "newsItems") }
            val entries = (news as? JsonObject)?.get("data")?.let { json.decodeFromJsonElement(ListSerializer(Entry.serializer()), it) }
            // The site always has older news, so a page without any is a fault and not a time without schedules.
            if (entries.isNullOrEmpty()) throw SourceFetchException("Sumyoblenergo answered with a page that has no news")
            return entries.map { post(it, rows) }
        } catch (e: IllegalArgumentException) {
            throw ScheduleParseException("unexpected page of news: ${e.message}")
        } catch (e: DateTimeArithmeticException) {
            throw ScheduleParseException("unexpected page of news: ${e.message}")
        }
    }

    private fun post(
        entry: Entry,
        rows: Map<String, String>,
    ): SumyPost {
        // A long text is in a row of its own, and "$" with the id of that row is in its place.
        val markup = entry.content.content.let { if (it.startsWith("$")) requireNotNull(rows[it.drop(1)]) { "no text $it" } else it }
        val lines = htmlLines(markup)
        val publishedAt = Instant.parse(entry.createdAt).toLocalDateTime(Kyiv.zone)
        val texts = lines + entry.title
        val days = texts.flatMap { text -> DAY.findAll(text).map { it.value } }.distinct()
        val pictures = PICTURE.findAll(markup).map { it.groupValues[1] }.toList()
        val isAboutSchedules = entry.categories.any { it.name == SCHEDULES } || ABOUT_SCHEDULE in entry.title
        return SumyPost(
            title = entry.title,
            listedOn = LocalDate.parse(entry.date),
            publishedAt = publishedAt,
            isSchedule = isAboutSchedules && (days.isNotEmpty() || pictures.isNotEmpty() || texts.any(::callsOff)),
            day = days.singleOrNull()?.let { dayNear(it, publishedAt.date) },
            pictures = pictures,
            announcements = if (EMERGENCY in entry.title) announcements(entry.title, publishedAt, lines) else emptyList(),
        )
    }

    /** Whether a sentence in [text] says that the schedules are not in force. */
    private fun callsOff(text: String): Boolean = text.split('.', '!', '?').any { ABOUT_SCHEDULE in it && NOT_IN_FORCE in it }

    /** Returns the date that is written as [text], or null if it is not within [MAX_DAYS_AHEAD] days after [published]. */
    private fun dayNear(
        text: String,
        published: LocalDate,
    ): LocalDate? {
        val (day, month, year) = text.split('-')
        return (0..MAX_DAYS_AHEAD).map { published.plus(it, DateTimeUnit.DAY) }.firstOrNull { it.toString() == "$year-$month-$day" }
    }

    /**
     * The start of the shutdowns that the [title] names, by the publication, and what the lines added below say. A line can
     * be about a time before the publication, and then counts from the publication too. Most lines change nothing: they
     * tell which queues take their turn.
     */
    private fun announcements(
        title: String,
        publishedAt: LocalDateTime,
        lines: List<String>,
    ): List<EmergencyAnnouncement> =
        kinds(title).map { EmergencyAnnouncement(publishedAt, starts = true, kind = it) } +
            lines.flatMap { line ->
                val (hour, minute) = ADDED_LINE.find(line)?.destructured ?: return@flatMap emptyList()
                val at = publishedAt.date.atTime(LocalTime(hour.toInt(), minute.toInt()))
                val starts = EMERGENCY_STARTS in line
                if (!starts && (EMERGENCY_ENDS !in line || QUEUES in line)) return@flatMap emptyList()
                kinds(line).map { EmergencyAnnouncement(maxOf(publishedAt, at), starts, kind = it) }
            }

    private fun kinds(text: String): Set<String> = EMERGENCY_KINDS.filterValues { it in text }.keys

    /**
     * Returns the rows of the data in the scripts of [page] by their ids. A row is its id, a colon, and either JSON up to
     * the end of the line, or a T, the length of a text in bytes as a hexadecimal number, a comma and that text.
     */
    private fun rows(page: String): Map<String, String> {
        val data =
            page
                .split(")</script>")
                .map { it.substringAfter("self.__next_f.push(", missingDelimiterValue = "") }
                .filter { it.isNotEmpty() }
                .map { Json.decodeFromString(JsonArray.serializer(), it) }
                .filter { it.size == 2 }
                .joinToString("") { it[1].jsonPrimitive.content }
                .encodeToByteArray()
        val rows = mutableMapOf<String, String>()
        var at = 0

        fun until(end: Char): String {
            val start = at
            while (at < data.size && data[at] != end.code.toByte()) at++
            return data.decodeToString(start, at).also { at++ }
        }
        while (at < data.size) {
            val id = until(':')
            if (at < data.size && data[at] == 'T'.code.toByte()) {
                at++
                val length = until(',').toInt(radix = 16)
                require(length in 0..data.size - at) { "the text $id is cut off" }
                rows[id] = data.decodeToString(at, at + length)
                at += length
            } else {
                rows[id] = until('\n')
            }
        }
        return rows
    }

    private fun find(
        element: JsonElement,
        key: String,
    ): JsonElement? =
        when (element) {
            is JsonObject -> element[key] ?: element.values.firstNotNullOfOrNull { find(it, key) }
            is JsonArray -> element.firstNotNullOfOrNull { find(it, key) }
            else -> null
        }
}
