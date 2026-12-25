package party.orlyk.outages.core.source.ternopil

import io.ktor.client.HttpClient
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.atTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import party.orlyk.outages.core.model.Kyiv
import party.orlyk.outages.core.source.Capability
import party.orlyk.outages.core.source.CurrentResult
import party.orlyk.outages.core.source.ScheduleParseException
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceFetchException
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.getBounded
import kotlin.io.encoding.Base64
import kotlin.time.Clock

/**
 * Some of the operator's groups as one source, [info]. The operator names a group by its id and [suffix].
 *
 * The API answers only for an address, so each group of [towns] has the API's ids of towns that belong to it. The first
 * stands for the group, and the next is for when the operator has moved the first to another group. A town that is
 * in more than two groups gets no answer.
 */
class TernopilPart internal constructor(
    val info: SourceInfo,
    internal val suffix: String,
    internal val towns: Map<String, List<Int>>,
)

/**
 * The schedules of one [part] of Тернопільобленерго's groups, from the API behind its website, for today and, once it is
 * published, tomorrow.
 *
 * One fetch asks for every group, one request at a time, or only for the first group when no day is published. The
 * versions need all the answers, so one failed request fails the fetch, and nothing is read if none of a group's towns is
 * in it any more. A day with a missing or unknown table does not hold back the other, but an answer that is not in the
 * known format holds back both. Every body is read through a 1 MiB cap.
 */
class TernopilSource(
    private val http: HttpClient,
    private val userAgent: String,
    private val clock: Clock,
    private val part: TernopilPart,
    private val baseUrl: String = "https://api-poweron.toe.com.ua/api",
) : ScheduleSource {
    override val info: SourceInfo get() = part.info

    override suspend fun fetchCurrent(): CurrentResult {
        val now = clock.now().toLocalDateTime(Kyiv.zone)
        val answers = LinkedHashMap<String, List<TernopilDay>>()
        return try {
            for ((group, towns) in part.towns) {
                val days =
                    towns.firstNotNullOfOrNull { town ->
                        val days = TernopilScheduleParser.days(answer(town, now))
                        if (days == null && answers.isEmpty()) return CurrentResult(emptyList(), emptyList())
                        days?.takeIf { it.any { day -> group + part.suffix in day.dataJson } }
                    }
                answers[group] = days ?: throw ScheduleParseException("no hours of group $group${part.suffix} for the towns $towns")
            }
            TernopilScheduleParser.parse(info, part.suffix, answers)
        } catch (e: ScheduleParseException) {
            CurrentResult(emptyList(), listOf(e))
        }
    }

    /**
     * Returns the API's answer for [town], for the days that start less than a day before or after [now].
     *
     * The header names the town. A cache in front of the API keeps an answer for up to two hours by its URL alone, so the
     * URL needs the town too, or the answer could be another town's, and the present time, or it could be an old one.
     */
    private suspend fun answer(
        town: Int,
        now: LocalDateTime,
    ): JsonObject {
        val yesterday = parameter(now.date.minus(1, DateTimeUnit.DAY).atTime(now.time))
        val tomorrow = parameter(now.date.plus(1, DateTimeUnit.DAY).atTime(now.time))
        val url = "$baseUrl/a_gpv_g?after=$yesterday&before=$tomorrow&time=$town"
        val address = Base64.encode("$town".encodeToByteArray())
        val body = http.getBounded("Ternopiloblenergo", url, userAgent, MAX_BYTES, headers = mapOf("X-debug-key" to address))
        return try {
            Json.decodeFromString(JsonObject.serializer(), body)
        } catch (e: SerializationException) {
            throw SourceFetchException("Ternopiloblenergo answered with a body that is not a JSON object for $url", e)
        }
    }

    /** Returns [time] as the operator's site sends it: the time of Kyiv, marked as UTC. */
    private fun parameter(time: LocalDateTime): String = "${LocalDateTime.Formats.ISO.format(time).take(ISO_SECONDS)}%2B00:00"

    companion object {
        /** The groups "1.1" to "6.2" of the whole region. */
        val MAIN: TernopilPart =
            part(
                id = "ternopil",
                name = "Тернопільобленерго",
                region = "Тернопільська область",
                suffix = "",
                // The towns of a pair are in different communities where the group allows it, because the operator moves
                // neighbouring towns together. Group 4.1 has no towns of its own: these are in 5.2 too.
                "1.1" to listOf(22205, 22192), // Мізюринці, Соснівка
                "1.2" to listOf(20999, 21762), // Варваринці, Гриньки
                "2.1" to listOf(21155, 21171), // Квіткове, Залужжя
                "2.2" to listOf(21848, 21503), // Маркова, Чорний Ліс
                "3.1" to listOf(21563, 21341), // Щепанів, Вікно
                "3.2" to listOf(21106, 21100), // Медведівці, Озеряни
                "4.1" to listOf(22053, 22042), // Смиківці, Шляхтинці
                "4.2" to listOf(20997, 21034), // Сапова, Гниловоди
                "5.1" to listOf(21883, 22034), // Медин, Прошова
                "5.2" to listOf(21995, 22061), // Мирне, Стегниківці
                "6.1" to listOf(21894, 21895), // Кошляки, Полупанівка
                "6.2" to listOf(21613, 21649), // Кобзарівка, Серединці
            )

        /**
         * The groups that only the south of the region has. They have other hours than the main groups of the same number,
         * and the operator's site shows both by the number alone.
         */
        val SOUTH: TernopilPart =
            part(
                id = "ternopil-south",
                name = "Тернопільобленерго, південь",
                region = "Тернопільська область: Борщів, Гусятин, Заліщики, Теребовля, Чортків",
                suffix = "#Пд",
                "1.1" to listOf(21261, 21230), // Козаччина, Окопи
                "3.1" to listOf(266, 21120), // Хоростків, Трибухівці
                "4.2" to listOf(21045, 21060), // Панталиха, Боричівка
                "6.1" to listOf(919, 22075), // Чортків, Ягільниця
                "6.2" to listOf(329, 21402), // Заліщики, Буряківка
            )

        private fun part(
            id: String,
            name: String,
            region: String,
            suffix: String,
            vararg towns: Pair<String, List<Int>>,
        ) = TernopilPart(SourceInfo(id, name, region, towns.map { it.first }, setOf(Capability.SCHEDULE)), suffix, towns.toMap())

        /** The length of "2026-12-25T16:20:31", to leave out a fraction of a second. */
        private const val ISO_SECONDS = 19

        private const val MAX_BYTES = 1L shl 20
    }
}
