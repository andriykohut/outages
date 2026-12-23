package party.orlyk.outages.core.source.yasno

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import party.orlyk.outages.core.source.Capability
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class YasnoSourceTest {
    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/yasno/$name")) { "missing test resource $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private fun source(
        id: String,
        body: String,
        requested: MutableList<String> = mutableListOf(),
    ): YasnoSource {
        val engine =
            MockEngine { request ->
                requested += request.url.encodedPath
                respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        val client = YasnoClient(HttpClient(engine), userAgent = "outages-server/test")
        return YasnoSource(client, YasnoSource.OPERATORS.single { it.info.id == id })
    }

    @Test
    fun operatorsAreTheThreeSources() {
        val operators = YasnoSource.OPERATORS

        assertEquals(listOf("dtek-kem", "dtek-dnem", "cek"), operators.map { it.info.id })
        assertEquals(
            listOf("ДТЕК Київські електромережі", "ДТЕК Дніпровські електромережі", "ЦЕК"),
            operators.map { it.info.name },
        )
        assertEquals(listOf("Київ", "Дніпропетровська область", "Дніпропетровська область"), operators.map { it.info.region })
        assertEquals(listOf(25 to 902, 3 to 301, 3 to 303), operators.map { it.region to it.dso })
        assertEquals((1..60).map { "$it.1" }, operators[0].info.groups)
        assertEquals((1..18).map { "$it.1" }, operators[1].info.groups)
        assertEquals((1..6).flatMap { listOf("$it.1", "$it.2") }, operators[2].info.groups)
        assertTrue(operators.all { it.info.capabilities == setOf(Capability.SCHEDULE) })
    }

    @Test
    fun fetchCurrentReadsTheOperatorsDocument() =
        runBlocking {
            val requested = mutableListOf<String>()
            val source = source("cek", resource("cek-2026-12-23.json"), requested)

            val current = source.fetchCurrent()

            assertEquals("cek", source.info.id)
            assertEquals(listOf("/api/blackout-service/public/shutdowns/regions/3/dsos/303/planned-outages"), requested)
            assertEquals(listOf(LocalDate(2026, 12, 23), LocalDate(2026, 12, 24)), current.versions.map { it.date })
            assertEquals(emptyList(), current.parseFailures)
        }

    @Test
    fun documentThatDoesNotParseIsAParseFailure() =
        runBlocking {
            val current = source("cek", """{"message":"moved"}""").fetchCurrent()

            assertEquals(emptyList(), current.versions)
            assertEquals(1, current.parseFailures.size)
        }
}
