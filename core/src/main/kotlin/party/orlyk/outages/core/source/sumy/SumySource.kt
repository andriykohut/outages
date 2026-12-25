package party.orlyk.outages.core.source.sumy

import io.ktor.client.HttpClient
import io.ktor.http.ContentType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.SIX_QUEUES
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import party.orlyk.outages.core.source.getBoundedBytes
import party.orlyk.outages.core.source.withNotice
import kotlin.time.Clock

/**
 * The schedules of Сумиобленерго, which publishes each version as a post with a picture among the news on its site.
 *
 * One fetch reads the news up to the page with the first post from before today, mostly the first or the second one,
 * and then the pictures of the newest posts for today and for tomorrow in Kyiv, by [clock], one request at a time. A
 * picture never changes, so one that was read is not asked for again while it is the newest of its day. A post that does
 * not parse is not replaced by an older one and does not hold back the other day.
 *
 * Emergency shutdowns that the operator announces among the news today are reported as today's
 * [emergencyNoticeAt][ScheduleVersion.emergencyNoticeAt]. A page is read through a cap of 1 MiB and a picture through
 * one of 4 MiB.
 */
class SumySource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val baseUrl: String = "https://www.soe.com.ua",
) : ScheduleSource {
    override val info: SourceInfo get() = INFO

    /** The hours in the pictures that the last fetch read, by day and path. */
    @Volatile
    private var known: Map<Pair<LocalDate, String>, Map<String, List<TimeRange>>> = emptyMap()

    override suspend fun fetchCurrent(): CurrentResult {
        val today = Kyiv.today(clock)
        val versions = mutableListOf<ScheduleVersion>()
        val failures = mutableListOf<ScheduleParseException>()
        val read = mutableMapOf<Pair<LocalDate, String>, Map<String, List<TimeRange>>>()
        try {
            val posts = postsSince(today)
            val schedules = posts.filter { it.isSchedule }
            failures += withoutDay(schedules, today)
            for (date in listOf(today, today.plus(1, DateTimeUnit.DAY))) {
                val newest = schedules.filter { it.day == date }.maxByOrNull { it.publishedAt } ?: continue
                try {
                    val path = picturePath(newest)
                    val hours = known[date to path] ?: SumyPictureParser.parse(info.groups, date, picture(path))
                    read[date to path] = hours
                    versions += ScheduleVersion(info.id, date, newest.publishedAt, hours).withNotice(posts.flatMap { it.announcements })
                } catch (e: ScheduleParseException) {
                    failures += ScheduleParseException("$date: ${e.message}")
                }
            }
        } catch (e: ScheduleParseException) {
            failures += e
        }
        known = read
        return CurrentResult(versions, failures)
    }

    /**
     * A post that does not tell its day can be a change of today's schedule. It is reported until there is a newer
     * schedule for [today].
     */
    private fun withoutDay(
        schedules: List<SumyPost>,
        today: LocalDate,
    ): List<ScheduleParseException> {
        val newestToday = schedules.filter { it.day == today }.maxOfOrNull { it.publishedAt }
        return schedules
            .filter { it.day == null && it.listedOn >= today && (newestToday == null || it.publishedAt > newestToday) }
            .map { ScheduleParseException("the post \"${it.title}\" does not tell its day in a known form") }
    }

    /**
     * The posts that the site lists on [today] or later, and the others on the last page read. A post can be listed on the
     * day before its publication, and is then among the first of that day.
     */
    private suspend fun postsSince(today: LocalDate): List<SumyPost> {
        val posts = mutableListOf<SumyPost>()
        for (page in 1..MAX_PAGES) {
            val url = "$baseUrl/press-service/news?page=$page"
            posts += SumyNewsParser.parse(http.getBounded(PROVIDER, url, userAgent, MAX_PAGE_BYTES, accept = ContentType.Text.Html))
            if (posts.last().listedOn < today) return posts
        }
        throw ScheduleParseException("the news of today do not end on $MAX_PAGES pages")
    }

    private fun picturePath(post: SumyPost): String {
        val link = post.pictures.singleOrNull() ?: throw ScheduleParseException("${post.pictures.size} pictures in \"${post.title}\"")
        return PICTURE.matchEntire(link)?.groupValues?.get(1) ?: throw ScheduleParseException("unknown link \"$link\"")
    }

    private suspend fun picture(path: String): ByteArray =
        http.getBoundedBytes(PROVIDER, "$baseUrl$path", userAgent, MAX_PICTURE_BYTES, accept = ContentType.Image.PNG)

    companion object {
        val INFO: SourceInfo =
            SourceInfo("sumy", "Сумиобленерго", "Сумська область", SIX_QUEUES, setOf(Capability.SCHEDULE))

        private const val PROVIDER = "Sumyoblenergo"

        /** A page has six posts, and the most for a day and the day after it were 22. */
        private const val MAX_PAGES = 6
        private const val MAX_PAGE_BYTES = 1L shl 20
        private const val MAX_PICTURE_BYTES = 4L shl 20

        private val PICTURE = Regex("""https://www\.soe\.com\.ua(/uploads/public/news/[0-9a-f]{32}\.png)""")
    }
}
