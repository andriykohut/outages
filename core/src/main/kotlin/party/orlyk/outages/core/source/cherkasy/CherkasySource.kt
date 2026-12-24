package party.orlyk.outages.core.source.cherkasy

import io.ktor.client.HttpClient
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.plus
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.htmlLines
import kotlin.time.Clock

/**
 * The schedules of Черкасиобленерго, which publishes them as posts on its website: a first one for a day and an update
 * for each change. The newest post for a day is its schedule.
 *
 * One fetch reads the list of posts and then the newest post for today and for tomorrow in Kyiv, by [clock], one
 * request at a time. Every body is read through a 1 MiB cap.
 */
class CherkasySource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://www.cherkasyoblenergo.com/api/v1/posts",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        try {
            val posts = get(PostList.serializer(), "main?lang=uk&limit=$NEWEST_POSTS").data.mapNotNull { schedulePost(it) }
            for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
                val newest = posts.filter { it.date == date }.maxByOrNull { it.publishedAt } ?: continue
                try {
                    versions += read(newest)
                } catch (e: ScheduleParseException) {
                    failures += e
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        return CurrentResult(versions, failures)
    }

    private suspend fun read(post: SchedulePost): ScheduleVersion {
        // An older post would be out of date, so the newest one is never skipped, even when its title is new to us.
        val kind = TITLE.matchEntire(post.title) ?: throw ScheduleParseException("${post.date}: unknown title \"${post.title}\"")
        if (!SLUG.matches(post.slug)) throw ScheduleParseException("${post.date}: not a slug: \"${post.slug}\"")
        val content = get(PostAnswer.serializer(), "${post.slug}?lang=uk").data.content
        return CherkasyPostParser.parse(info, post.date, post.publishedAt, isUpdate = kind.groupValues[1] == UPDATE, content)
    }

    private suspend fun <T> get(
        deserializer: DeserializationStrategy<T>,
        path: String,
    ): T {
        val body = http.getBounded("Cherkasyoblenergo", "$baseUrl/$path", userAgent, MAX_BYTES)
        return try {
            json.decodeFromString(deserializer, body)
        } catch (e: SerializationException) {
            throw SourceFetchException("Cherkasyoblenergo answered with a body that is not the expected JSON for $baseUrl/$path", e)
        }
    }

    @Serializable
    private class PostList(
        val data: List<Post>,
    )

    @Serializable
    private class Post(
        val title: String,
        val slug: String,
        val publishedAt: String,
    )

    @Serializable
    private class PostAnswer(
        val data: PostBody,
    )

    @Serializable
    private class PostBody(
        val content: String,
    )

    /** A post about the outages of one [date]. */
    private class SchedulePost(
        val title: String,
        val slug: String,
        val date: LocalDate,
        val publishedAt: LocalDateTime,
    )

    companion object {
        val INFO: SourceInfo =
            SourceInfo("cherkasy", "Черкасиобленерго", "Черкаська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        /** Enough for several days: the site publishes about four posts a day. */
        private const val NEWEST_POSTS = 20
        private const val MAX_BYTES = 1L shl 20

        /** The latest day a post can be for, in days after its publication. */
        private const val MAX_DAYS_AHEAD = 2

        private const val UPDATE = "Оновлено графік"
        private val MONTHS =
            listOf(
                "січня",
                "лютого",
                "березня",
                "квітня",
                "травня",
                "червня",
                "липня",
                "серпня",
                "вересня",
                "жовтня",
                "листопада",
                "грудня",
            )
        private val TOPIC = Regex("погодинних відключень", RegexOption.IGNORE_CASE)
        private val DAY = Regex("""на (\d{1,2}) (${MONTHS.joinToString("|")})""", RegexOption.IGNORE_CASE)
        private val TITLE = Regex("""(Графік|$UPDATE) погодинних відключень \(ГПВ\) на \d{1,2} \p{L}+""")
        private val SLUG = Regex("[a-z0-9-]+")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Returns [post] with its day if it is about the outages of one day, else null. Titles have no year, so the
         * day is the one with that date at most [MAX_DAYS_AHEAD] days after publication. A post without such a day,
         * for example because its title has a typo, gives null too.
         *
         * @throws ScheduleParseException if the publication time of such a post is not one.
         */
        private fun schedulePost(post: Post): SchedulePost? {
            val title = htmlLines(post.title).joinToString(" ")
            if (TOPIC !in title) return null
            val (day, month) = DAY.find(title)?.destructured ?: return null
            val publishedAt =
                try {
                    LocalDateTime.parse(post.publishedAt)
                } catch (_: IllegalArgumentException) {
                    throw ScheduleParseException("not a publication time: \"${post.publishedAt}\" of \"$title\"")
                }
            val date =
                (0..MAX_DAYS_AHEAD)
                    .map { publishedAt.date.plus(it, DateTimeUnit.DAY) }
                    .firstOrNull { it.day == day.toInt() && MONTHS[it.month.ordinal] == month.lowercase() }
                    ?: return null
            return SchedulePost(title, post.slug, date, publishedAt)
        }
    }
}
