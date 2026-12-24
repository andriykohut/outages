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
import party.orlyk.outages.core.source.cherkasy.CherkasyPostParser.isDayOf
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.htmlLines
import kotlin.time.Clock

/**
 * The schedules of Черкасиобленерго, which publishes them as posts on its website: a first one for a day and an update
 * for each change. The newest post for a day is its schedule. An update published on the day itself lists only the
 * hours still to come, so the hours before it are taken from the earlier posts for that day.
 *
 * One fetch reads the list of posts and then the newest post for today and for tomorrow in Kyiv, by [clock], one
 * request at a time. The earlier posts are read once and kept in memory; one that does not parse is left out. Every
 * body is read through a 1 MiB cap.
 */
class CherkasySource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://www.cherkasyoblenergo.com/api/v1/posts",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The posts that are not the newest ones of their day any more, null for one that does not parse. */
    @Volatile
    private var earlierPosts: Map<SchedulePost, ScheduleVersion?> = emptyMap()

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        try {
            val posts = newestPosts().mapNotNull { schedulePost(it) }
            earlierPosts = earlierPosts.filterKeys { it in posts }
            failures += withoutDay(posts, today)
            for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
                val newestFirst = posts.filter { it.date == date }.sortedByDescending { it.publishedAt }
                try {
                    if (newestFirst.isNotEmpty()) versions += readDay(newestFirst, date)
                } catch (e: ScheduleParseException) {
                    failures += e
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        return CurrentResult(versions, failures)
    }

    private suspend fun newestPosts(): List<Post> {
        val posts = get(PostList.serializer(), "main?lang=uk&limit=$NEWEST_POSTS").data
        // The site always has older posts, so an empty list is a fault and not a time without schedules.
        if (posts.isEmpty()) throw SourceFetchException("Cherkasyoblenergo answered with an empty list of posts")
        return posts
    }

    /**
     * Returns a failure for each of [posts] that may be a newer schedule for [today] or tomorrow but does not tell its
     * day. One that is older than the newest post for [today] is out of date.
     */
    private fun withoutDay(
        posts: List<SchedulePost>,
        today: LocalDate,
    ): List<ScheduleParseException> {
        val newestToday = posts.filter { it.date == today }.maxOfOrNull { it.publishedAt }
        return posts
            .filter { it.date == null && it.publishedAt.date.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY) >= today }
            .filter { newestToday == null || it.publishedAt > newestToday }
            .map { ScheduleParseException("no day near its publication in the title \"${it.title}\"") }
    }

    /** Returns the schedule of [date] from all posts for it, [newestFirst]. */
    private suspend fun readDay(
        newestFirst: List<SchedulePost>,
        date: LocalDate,
    ): ScheduleVersion {
        // An older post would be out of date, so the newest one is never skipped, even when its title is new to us.
        val newest = read(newestFirst.first(), date)
        if (newestFirst.first().hasWholeDay(date)) return newest

        val older = newestFirst.drop(1).filter { it.kind != null }
        val wholeDay = older.indexOfFirst { it.hasWholeDay(date) }
        val sinceWholeDay = if (wholeDay < 0) older else older.take(wholeDay + 1)
        return (sinceWholeDay.asReversed().mapNotNull { readEarlier(it, date) } + newest)
            .reduce { earlier, version -> version.withPastHoursOf(earlier) }
    }

    private suspend fun readEarlier(
        post: SchedulePost,
        date: LocalDate,
    ): ScheduleVersion? {
        val known = earlierPosts
        if (post in known) return known[post]
        val version =
            try {
                read(post, date)
            } catch (_: ScheduleParseException) {
                null
            }
        earlierPosts += post to version
        return version
    }

    private suspend fun read(
        post: SchedulePost,
        date: LocalDate,
    ): ScheduleVersion {
        val kind = post.kind ?: throw ScheduleParseException("$date: unknown title \"${post.title}\"")
        if (!SLUG.matches(post.slug)) throw ScheduleParseException("$date: not a slug: \"${post.slug}\"")
        val content = get(PostAnswer.serializer(), "${post.slug}?lang=uk").data.content
        return CherkasyPostParser.parse(info, date, post.publishedAt, isUpdate = kind == UPDATE, content)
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

    /** A post about the outages of one [date], which is null if the title of a schedule does not tell it. */
    private data class SchedulePost(
        val title: String,
        val slug: String,
        val date: LocalDate?,
        val publishedAt: LocalDateTime,
    ) {
        /** [FIRST] or [UPDATE], or null if the title is not exactly that of a schedule. */
        val kind: String? get() = TITLE.matchEntire(title)?.groupValues?.get(1)

        /** Whether this post lists all hours of [date], and not only those after its publication. */
        fun hasWholeDay(date: LocalDate): Boolean = kind == FIRST || publishedAt.date < date
    }

    companion object {
        val INFO: SourceInfo =
            SourceInfo("cherkasy", "Черкасиобленерго", "Черкаська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        /** Enough for several days: the site publishes four posts a day on average, and up to ten. */
        private const val NEWEST_POSTS = 40
        private const val MAX_BYTES = 1L shl 20

        /** The latest day a post can be for, in days after its publication. */
        private const val MAX_DAYS_AHEAD = 2

        private const val FIRST = "Графік"
        private const val UPDATE = "Оновлено графік"
        private val TOPIC = Regex("погодинних відключень", RegexOption.IGNORE_CASE)
        private val DAY_OF_TITLE = Regex("на ${CherkasyPostParser.DAY.pattern}", RegexOption.IGNORE_CASE)

        /** How the title of a schedule starts, but not that of an article about schedules («Графіки погодинних…»). */
        private val SCHEDULE_START = Regex("^($FIRST|$UPDATE) погодинних відключень", RegexOption.IGNORE_CASE)
        private val TITLE = Regex("""($FIRST|$UPDATE) погодинних відключень \(ГПВ\) на \d{1,2} \p{L}+""")
        private val SLUG = Regex("[a-z0-9-]+")
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Returns [post] if it is about the outages of one day or its title starts like that of a schedule, else null.
         * Titles have no year, so the day is the one with that date at most [MAX_DAYS_AHEAD] days after publication.
         *
         * @throws ScheduleParseException if the publication time of such a post is not one.
         */
        private fun schedulePost(post: Post): SchedulePost? {
            val title = htmlLines(post.title).joinToString(" ")
            val day = if (TOPIC in title) DAY_OF_TITLE.find(title) else null
            val isSchedule = SCHEDULE_START in title
            if (day == null && !isSchedule) return null
            val publishedAt =
                try {
                    LocalDateTime.parse(post.publishedAt)
                } catch (_: IllegalArgumentException) {
                    throw ScheduleParseException("not a publication time: \"${post.publishedAt}\" of \"$title\"")
                }
            val date =
                (0..MAX_DAYS_AHEAD)
                    .map { publishedAt.date.plus(it, DateTimeUnit.DAY) }
                    .firstOrNull { day?.isDayOf(it) == true }
            if (date == null && !isSchedule) return null
            return SchedulePost(title, post.slug, date, publishedAt)
        }
    }
}
