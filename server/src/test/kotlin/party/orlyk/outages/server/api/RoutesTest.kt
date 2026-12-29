package party.orlyk.outages.server.api

import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.builtins.ListSerializer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import party.orlyk.outages.core.api.ApiJson
import party.orlyk.outages.core.api.HealthResponse
import party.orlyk.outages.core.api.HistoryResponse
import party.orlyk.outages.core.api.ScheduleResponse
import party.orlyk.outages.core.api.SourceErrorKind
import party.orlyk.outages.core.model.ScheduleVersion
import party.orlyk.outages.core.model.TimeRange
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.SourceInfo
import party.orlyk.outages.core.source.loe.LoeScheduleParser
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.server.poll.FakeScheduleSource
import party.orlyk.outages.server.poll.baseRanges
import party.orlyk.outages.server.poll.scheduleVersion
import party.orlyk.outages.server.store.VersionStore
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class RoutesTest {
    @TempDir
    lateinit var tempDir: Path

    private lateinit var store: VersionStore

    private var now = Instant.parse("2026-12-16T10:00:00Z")
    private val clock =
        object : Clock {
            override fun now() = now
        }

    @BeforeEach
    fun openStore() {
        store = VersionStore(tempDir.resolve("outages.db").toString())
    }

    @AfterEach
    fun closeStore() = store.close()

    private fun at(
        day: Int,
        hour: Int,
    ) = LocalDateTime(2026, 12, day, hour, 0)

    private fun withApi(
        sources: List<ScheduleSource> = listOf(FakeScheduleSource()),
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        application { module(store, sources, pushMode = "logging", clock = clock) }
        block()
    }

    private val twoSources = listOf(FakeScheduleSource(), FakeScheduleSource(LoeSource.INFO.copy(id = "other")))

    private suspend fun HttpResponse.health() = ApiJson.json.decodeFromString(HealthResponse.serializer(), bodyAsText())

    @Test
    fun scheduleReturnsTodayAndTomorrow() =
        withApi {
            for (day in 15..17) store.record(scheduleVersion(LocalDate(2026, 12, day), at(day - 1, 20)), now)
            store.markSuccess("loe", now - 5.minutes)

            val response = client.get("/v1/sources/loe/schedule")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("public, max-age=60", response.headers[HttpHeaders.CacheControl])
            val body = ApiJson.json.decodeFromString(ScheduleResponse.serializer(), response.bodyAsText())
            assertEquals(LoeSource.INFO, body.source)
            assertEquals(now - 5.minutes, body.checkedAt)
            assertEquals(listOf(LocalDate(2026, 12, 16), LocalDate(2026, 12, 17)), body.days.map { it.date })
            assertEquals(
                baseRanges("3.1"),
                body.days
                    .first()
                    .groups
                    .getValue("3.1"),
            )
        }

    @Test
    fun scheduleMarksTheGroupUnderEmergency() =
        withApi {
            val hours = scheduleVersion(LocalDate(2026, 12, 16), at(15, 20))
            store.record(hours.copy(groups = hours.groups - "3.1", emergency = setOf("3.1")), now)

            val body = ApiJson.json.decodeFromString(ScheduleResponse.serializer(), client.get("/v1/sources/loe/schedule").bodyAsText())

            val day = body.days.single()
            assertEquals(setOf("3.1"), day.emergency)
            assertEquals(hours.groups.keys - "3.1", day.groups.keys)
        }

    @Test
    fun scheduleHasTheNotice() =
        withApi {
            val noticeAt = LocalDateTime(2026, 12, 16, 9, 32, 30)
            store.record(scheduleVersion(LocalDate(2026, 12, 16), noticeAt).copy(emergencyNoticeAt = noticeAt), now)

            assertContains(client.get("/v1/sources/loe/schedule").bodyAsText(), "\"emergencyNoticeAt\":\"2026-12-16T09:32:30\"")
        }

    @Test
    fun scheduleHasThePossibleHours() =
        withApi {
            val possible = mapOf("3.1" to listOf(TimeRange(600, 720)))
            store.record(scheduleVersion(LocalDate(2026, 12, 16), at(15, 20)).copy(possible = possible), now)

            assertContains(client.get("/v1/sources/loe/schedule").bodyAsText(), """"possible":{"3.1":[{"start":600,"end":720}]}""")
        }

    @Test
    fun scheduleHasNoGroupsForADayThatWaitsAfterAnEmergency() =
        withApi {
            val date = LocalDate(2026, 12, 17)
            store.record(ScheduleVersion("loe", date, at(15, 20), emptyMap(), LoeScheduleParser.GROUPS.toSet()), now)
            store.record(ScheduleVersion("loe", date, at(16, 11), emptyMap()), now)

            val body = ApiJson.json.decodeFromString(ScheduleResponse.serializer(), client.get("/v1/sources/loe/schedule").bodyAsText())

            assertEquals(listOf(ScheduleVersion("loe", date, at(16, 11), emptyMap())), body.days)
        }

    @Test
    fun scheduleUsesTheKyivDateAfterKyivMidnight() =
        withApi {
            now = Instant.parse("2026-12-16T22:30:00Z")
            for (day in 15..17) store.record(scheduleVersion(LocalDate(2026, 12, day), at(day - 1, 20)), now)

            val body = ApiJson.json.decodeFromString(ScheduleResponse.serializer(), client.get("/v1/sources/loe/schedule").bodyAsText())

            assertEquals(listOf(LocalDate(2026, 12, 17)), body.days.map { it.date })
        }

    @Test
    fun scheduleOfSourceNeverFetchedHasNoCheckedAt() =
        withApi {
            val response = client.get("/v1/sources/loe/schedule")

            assertEquals(HttpStatusCode.OK, response.status)
            val body = ApiJson.json.decodeFromString(ScheduleResponse.serializer(), response.bodyAsText())
            assertNull(body.checkedAt)
            assertEquals(emptyList(), body.days)
        }

    /** The state `server/scripts/smoke.sh` checks: an empty database and LOE unreachable since startup. */
    @Test
    fun scheduleOnEmptyDatabaseWithLoeUnreachable() =
        withApi {
            val message = "LOE request to https://api.loe.lviv.ua/api/menu_items/241 failed: Connection refused"
            store.markError("loe", SourceErrorKind.UNREACHABLE, message, now)

            val response = client.get("/v1/sources/loe/schedule")

            assertEquals(HttpStatusCode.OK, response.status)
            val body = response.bodyAsText()
            assertTrue(""""checkedAt":null""" in body && """"days":[]""" in body, "body was: $body")
        }

    @Test
    fun unknownSourceIs404() =
        withApi {
            assertEquals(HttpStatusCode.NotFound, client.get("/v1/sources/nope/schedule").status)
        }

    @Test
    fun sourcesListsLoe() =
        withApi {
            val response = client.get("/v1/sources")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("public, max-age=3600", response.headers[HttpHeaders.CacheControl])
            val body = ApiJson.json.decodeFromString(ListSerializer(SourceInfo.serializer()), response.bodyAsText())
            assertEquals(listOf(LoeSource.INFO), body)
        }

    @Test
    fun healthOkWhenFresh() =
        withApi {
            store.markSuccess("loe", now - 5.minutes)

            val response = client.get("/health")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
            val body = response.health()
            assertEquals("logging", body.push)
            assertEquals(listOf("loe"), body.sources.map { it.id })
            assertEquals(now - 5.minutes, body.sources.single().lastSuccess)
        }

    @Test
    fun healthFailsWhenStale() =
        withApi {
            store.markSuccess("loe", now - 40.minutes)

            val response = client.get("/health")

            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
            assertEquals(
                now - 40.minutes,
                response
                    .health()
                    .sources
                    .single()
                    .lastSuccess,
            )
        }

    @Test
    fun healthOkWhenOneOfTwoSourcesIsStale() =
        withApi(twoSources) {
            store.markSuccess("loe", now - 5.minutes)
            store.markSuccess("other", now - 40.minutes)

            val response = client.get("/health")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals(listOf("loe", "other"), response.health().sources.map { it.id })
        }

    @Test
    fun healthFailsWhenEverySourceIsStale() =
        withApi(twoSources) {
            store.markSuccess("loe", now - 40.minutes)
            store.markSuccess("other", now - 40.minutes)

            assertEquals(HttpStatusCode.ServiceUnavailable, client.get("/health").status)
        }

    @Test
    fun healthFailsWhenSourceNeverSucceeded() =
        withApi {
            store.markError("loe", SourceErrorKind.UNREACHABLE, "LOE answered HTTP 500", now - 1.minutes)

            val response = client.get("/health")

            assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
            val health = response.health().sources.single()
            assertNull(health.lastSuccess)
            assertEquals("LOE answered HTTP 500", health.lastError)
        }

    private suspend fun ApplicationTestBuilder.shownFor(message: String): String? {
        store.markError("loe", SourceErrorKind.UNREACHABLE, message, now)
        return client
            .get("/health")
            .health()
            .sources
            .single()
            .lastError
    }

    @Test
    fun healthHidesTheAddressOfARequestAndItsHost() =
        withApi {
            assertEquals(
                "The files request to <address> failed: Connect timeout has expired [url=<address>, connect_timeout=10000 ms]",
                shownFor(
                    "The files request to http://fetcher:8080/a.json failed: " +
                        "Connect timeout has expired [url=http://fetcher:8080/a.json, connect_timeout=10000 ms]",
                ),
            )
            assertEquals(
                "LOE request to <address> failed: No server host: <address> in the server certificate",
                shownFor("LOE request to https://relay.test:8443/x failed: No server host: relay.test in the server certificate"),
            )
        }

    @Test
    fun metricsOfEverySource() =
        withApi(twoSources) {
            store.markSuccess("loe", now - 5.minutes)
            store.markSuccess("other", now - 40.minutes)
            store.markError("other", SourceErrorKind.FORMAT, "unknown line", now - 2.minutes)

            val response = client.get("/metrics")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("text/plain; version=0.0.4; charset=utf-8", response.headers[HttpHeaders.ContentType])
            assertEquals("no-store", response.headers[HttpHeaders.CacheControl])
            assertEquals(
                listOf(
                    "outages_source_last_success_timestamp_seconds{source=\"loe\",operator=\"Львівобленерго\"} 1797414900",
                    "outages_source_last_success_timestamp_seconds{source=\"other\",operator=\"Львівобленерго\"} 1797412800",
                    "outages_source_last_poll_info{source=\"loe\",result=\"ok\"} 1",
                    "outages_source_last_poll_info{source=\"other\",result=\"format\"} 1",
                ),
                response.bodyAsText().lines().filter { it.isNotEmpty() && !it.startsWith("#") },
            )
        }

    @Test
    fun metricsCountFromTheStartForASourceNeverRead() =
        withApi {
            assertContains(client.get("/metrics").bodyAsText(), "} 1797415200\n")

            now += 40.minutes

            assertContains(client.get("/metrics").bodyAsText(), "} 1797415200\n")
        }

    @Test
    fun historyHasThePastDaysAndTodaysVersions() =
        withApi {
            val moved = listOf(TimeRange(1200, 1260))
            store.record(scheduleVersion(LocalDate(2026, 12, 15), at(14, 20)), now)
            store.record(scheduleVersion(LocalDate(2026, 12, 16), at(15, 20)), now)
            store.record(scheduleVersion(LocalDate(2026, 12, 16), at(16, 0), "3.1" to moved), now)
            store.record(scheduleVersion(LocalDate(2026, 12, 17), at(16, 11)), now)

            val response = client.get("/v1/sources/loe/groups/3.1/history")

            assertEquals(HttpStatusCode.OK, response.status)
            assertEquals("public, max-age=60", response.headers[HttpHeaders.CacheControl])
            val body = response.history()
            assertEquals("loe" to "3.1", body.sourceId to body.group)
            assertEquals(LocalDate(2026, 12, 16), body.today)
            assertEquals(
                listOf(LocalDate(2026, 12, 15) to baseRanges("3.1"), LocalDate(2026, 12, 16) to moved),
                body.days.map { it.date to it.ranges },
            )
            assertEquals(
                listOf(mapOf("3.1" to baseRanges("3.1")), mapOf("3.1" to moved)),
                body.versions.map { it.groups },
            )
        }

    @Test
    fun historyGoesBackAYear() =
        withApi {
            for (day in 15..16) store.record(scheduleVersion(LocalDate(2025, 12, day), LocalDateTime(2025, 12, day, 0, 0)), now)
            store.markSuccess("loe", now)

            val days = client.get("/v1/sources/loe/groups/3.1/history").history().days

            assertEquals(listOf(LocalDate(2025, 12, 16), LocalDate(2026, 12, 16)), days.map { it.date })
            assertNull(days.last().ranges)
        }

    @Test
    fun historyOfAnUnknownSourceOrGroupIs404() =
        withApi {
            assertEquals(HttpStatusCode.NotFound, client.get("/v1/sources/nope/groups/3.1/history").status)
            assertEquals(HttpStatusCode.NotFound, client.get("/v1/sources/loe/groups/9.9/history").status)
            assertEquals(HttpStatusCode.OK, client.get("/v1/sources/loe/groups/3.1/history").status)
        }

    private suspend fun HttpResponse.history() = ApiJson.json.decodeFromString(HistoryResponse.serializer(), bodyAsText())
}
