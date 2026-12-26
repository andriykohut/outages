package party.orlyk.outages.core.source.khmelnytskyi

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.DAY
import party.orlyk.outages.core.source.MAX_DAYS_AHEAD
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.between
import party.orlyk.outages.core.source.dayNear
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.htmlLines
import kotlin.time.Clock

/**
 * The schedules of Хмельницькобленерго, which publishes one post for each day among its news and adds updates to it.
 *
 * One fetch reads the first page of the news and then the posts for today and for tomorrow in Kyiv, by [clock], one
 * request at a time. The site does not say when a post was published, only on which day. Every body is read through a
 * 1 MiB cap.
 */
class KhmelnytskyiSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://hoe.com.ua",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        try {
            val posts = schedulePosts(get("/post/novini-kompaniji"))
            failures +=
                posts
                    .filter { it.date == null && it.postedOn.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY) >= today }
                    .map { ScheduleParseException("the title \"${it.title}\" does not tell its day") }
            for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
                val (found, unknown) = posts.filter { it.date == date }.partition { TITLE.matches(it.title) }
                failures += unknown.map { ScheduleParseException("$date: unknown title \"${it.title}\"") }
                try {
                    if (found.isNotEmpty()) versions += read(found, date)
                } catch (e: ScheduleParseException) {
                    failures += e
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        return CurrentResult(versions, failures)
    }

    private suspend fun read(
        found: List<SchedulePost>,
        date: LocalDate,
    ): ScheduleVersion {
        val post = found.singleOrNull() ?: throw ScheduleParseException("$date: ${found.size} posts for one day")
        if (!LINK.matches(post.link)) throw ScheduleParseException("$date: unknown link \"${post.link}\"")
        val page = get(post.link)
        return KhmelnytskyiPostParser.parse(info, date, post.postedOn, clock.now().toLocalDateTime(Kyiv.zone), page)
    }

    private suspend fun get(path: String): String =
        http.getBounded("Khmelnytskoblenergo", "$baseUrl$path", userAgent, MAX_BYTES, accept = ContentType.Text.Html)

    /** A post with a title about a schedule; [date] is null if the title does not tell a day near [postedOn]. */
    private class SchedulePost(
        val title: String,
        val link: String,
        val postedOn: LocalDate,
        val date: LocalDate?,
    )

    companion object {
        val INFO: SourceInfo =
            SourceInfo("khmelnytskyi", "Хмельницькобленерго", "Хмельницька область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val MAX_BYTES = 1L shl 20

        /** The start of the link with a post's title. */
        private val HEADING = Regex("""class="heading">\s*<a href="([^"]*)"[^>]*>""")
        private val POSTED_ON = Regex("""fa-calendar"></i>\s*(\d{1,2}) (\p{L}+) (\d{4})""")
        private val MONTHS = listOf("січ", "лют", "бер", "кві", "тра", "чер", "лип", "сер", "вер", "жов", "лис", "гру")

        /** A title about a schedule in any form, so that one that [TITLE] does not know is reported and not missed. */
        private val ABOUT_SCHEDULE =
            Regex(
                "^(?:Прогноз .*(?:ГПВ|обмежень|відключень)|Погодинні відключення)|" +
                    "^(?=.*(?:ГПВ|графік|відключен|вимкнен|обмежен)).*на ${DAY.pattern}",
                RegexOption.IGNORE_CASE,
            )
        private val TITLE =
            Regex(
                """(?:Прогноз (?:ГПВ|обмежень)|Погодинні відключення) на ${DAY.pattern}(?: ?\(ОНОВЛЕН[^()]*\))?""",
                RegexOption.IGNORE_CASE,
            )
        private val LINK = Regex("""/post/[a-z0-9-]+\.html""")

        /**
         * Returns the posts on the page of [news] that are about a schedule.
         *
         * @throws SourceFetchException if the page has no news.
         * @throws ScheduleParseException if such a post has no publication date.
         */
        private fun schedulePosts(news: String): List<SchedulePost> {
            val posts =
                news.between("<article", "</article>").mapNotNull { article ->
                    val heading = HEADING.find(article) ?: return@mapNotNull null
                    article.between(heading.value, "</a>").firstOrNull()?.let { Triple(article, heading.groupValues[1], it) }
                }
            // The site always has older news, so a page without any is a fault and not a time without schedules.
            if (posts.isEmpty()) throw SourceFetchException("Khmelnytskoblenergo answered with a page that has no news")
            return posts.mapNotNull { (article, link, markup) ->
                val title = htmlLines(markup).joinToString(" ")
                if (ABOUT_SCHEDULE !in title) return@mapNotNull null
                val postedOn = postedOn(article) ?: throw ScheduleParseException("no publication date for \"$title\"")
                SchedulePost(title, link, postedOn, DAY.find(title)?.dayNear(postedOn))
            }
        }

        private fun postedOn(article: String): LocalDate? {
            val (day, month, year) = POSTED_ON.find(article)?.destructured ?: return null
            return try {
                LocalDate(year.toInt(), MONTHS.indexOf(month.lowercase()) + 1, day.toInt())
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }
}
