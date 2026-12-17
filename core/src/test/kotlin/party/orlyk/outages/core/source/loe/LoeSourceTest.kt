package party.orlyk.outages.core.source.loe

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import party.orlyk.outages.core.source.SourceFetchException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LoeSourceTest {
    private fun resource(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/loe/$name")) { "missing test resource $name" }
            .use { it.readBytes().toString(Charsets.UTF_8) }

    private val document = resource("today-2026-12-16.html")
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun item(
        id: Int,
        name: String,
        rawHtml: String? = null,
        children: List<LoeItem> = emptyList(),
    ) = Json.encodeToString(LoeItem(id, name, rawHtml, children))

    private fun menu(
        today: Int,
        tomorrow: Int,
        archive: Int,
    ) = """{"hydra:member":[{"menuItems":[""" +
        """{"id":$archive,"name":"Arhiv"},{"id":$today,"name":"Today"},{"id":$tomorrow,"name":"Tomorrow"}]}]}"""

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    /** A LOE server stand-in that serves [responses] by request path and records every path it is asked for. */
    private class FakeLoe(
        private val responses: Map<String, () -> Pair<HttpStatusCode, String>>,
    ) {
        val requested = mutableListOf<String>()

        val source =
            LoeSource(
                LoeClient(
                    HttpClient(
                        MockEngine { request ->
                            val path = request.url.encodedPath.removePrefix("/api")
                            requested += path
                            val (status, body) = checkNotNull(responses[path]) { "unexpected request to $path" }()
                            respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
                        },
                    ),
                    userAgent = "outages-server/test",
                ),
            )
    }

    private fun ok(body: String): () -> Pair<HttpStatusCode, String> = { HttpStatusCode.OK to body }

    @Test
    fun infoDescribesLoe() {
        assertEquals("loe", LoeSource.INFO.id)
        assertEquals(12, LoeSource.INFO.groups.size)
    }

    @Test
    fun fetchCurrentSkipsUnpublishedTomorrow() =
        test {
            val loe =
                FakeLoe(
                    mapOf(
                        "/menu_items/238" to ok(item(238, "Today", document)),
                        "/menu_items/256" to ok(item(256, "Tomorrow", "")),
                    ),
                )

            val versions = loe.source.fetchCurrent().versions

            assertEquals(listOf(LocalDate(2026, 12, 16)), versions.map { it.date })
            assertEquals(listOf("/menu_items/238", "/menu_items/256"), loe.requested)
        }

    @Test
    fun parseFailureInOneDocumentKeepsTheOther() =
        test {
            val knownLine = "Група 1.1. Електроенергії немає з 12:30 до 16:30."
            val unknownLine = "Група 1.1. Відключення за ГАВ."
            require(knownLine in document)
            val loe =
                FakeLoe(
                    mapOf(
                        "/menu_items/238" to ok(item(238, "Today", document.replace(knownLine, unknownLine))),
                        "/menu_items/256" to ok(item(256, "Tomorrow", document.replace("на 16.12.2026", "на 17.12.2026"))),
                    ),
                )

            val current = loe.source.fetchCurrent()

            assertEquals(listOf(LocalDate(2026, 12, 17)), current.versions.map { it.date })
            val failure = current.parseFailures.single()
            assertTrue(unknownLine in failure.message.orEmpty(), "message was: ${failure.message}")
        }

    @Test
    fun reResolvesIdsWhenItemRenumbered() =
        test {
            val loe =
                FakeLoe(
                    mapOf(
                        "/menu_items/238" to { HttpStatusCode.NotFound to "{}" },
                        "/menus" to ok(menu(today = 300, tomorrow = 256, archive = 241)),
                        "/menu_items/300" to ok(item(300, "Today", document)),
                        "/menu_items/256" to ok(item(256, "Tomorrow", "")),
                    ),
                )

            val versions = loe.source.fetchCurrent().versions
            loe.source.fetchCurrent()

            assertEquals(1, versions.size)
            assertEquals(
                listOf(
                    "/menu_items/238",
                    "/menus",
                    "/menu_items/300",
                    "/menu_items/256",
                    "/menu_items/300",
                    "/menu_items/256",
                ),
                loe.requested,
            )
        }

    @Test
    fun reResolvesWhenNameUnexpected() =
        test {
            val loe =
                FakeLoe(
                    mapOf(
                        "/menu_items/238" to ok(item(238, "Arhiv")),
                        "/menus" to ok(menu(today = 300, tomorrow = 256, archive = 238)),
                        "/menu_items/300" to ok(item(300, "Today", document)),
                        "/menu_items/256" to ok(item(256, "Tomorrow", "")),
                    ),
                )

            val versions = loe.source.fetchCurrent().versions

            assertEquals(listOf(LocalDate(2026, 12, 16)), versions.map { it.date })
            assertEquals(listOf("/menu_items/238", "/menus", "/menu_items/300", "/menu_items/256"), loe.requested)
        }

    @Test
    fun givesUpWhenItemIsStillWrongAfterReResolving() =
        test {
            val loe =
                FakeLoe(
                    mapOf(
                        "/menu_items/238" to ok(item(238, "Arhiv")),
                        "/menus" to ok(menu(today = 238, tomorrow = 256, archive = 241)),
                    ),
                )

            val failure = assertFailsWith<SourceFetchException> { loe.source.fetchCurrent() }

            assertTrue("Today" in failure.message.orEmpty(), "message was: ${failure.message}")
            assertEquals(listOf("/menu_items/238", "/menus", "/menu_items/238"), loe.requested)
        }

    @Test
    fun archiveCountsUnparseable() =
        test {
            val children =
                listOf(
                    LoeItem(1, "a", document),
                    LoeItem(2, "b", ""),
                    LoeItem(3, "c", "<p>garbage</p>"),
                    LoeItem(4, "d"),
                )
            val loe = FakeLoe(mapOf("/menu_items/241" to ok(item(241, "Arhiv", children = children))))

            val result = loe.source.fetchArchive()

            assertEquals(1, result.versions.size)
            assertEquals(1, result.unparseable)
        }

    @Test
    fun archiveMayExceedOneMebibyte() =
        test {
            val children = List(1500) { LoeItem(it, "v$it", document) }
            val body = item(241, "Arhiv", children = children)
            assertTrue(body.toByteArray().size > 1 shl 20, "fixture is only ${body.toByteArray().size} bytes")
            val loe = FakeLoe(mapOf("/menu_items/241" to ok(body)))

            val result = loe.source.fetchArchive()

            assertEquals(1500, result.versions.size)
            assertEquals(0, result.unparseable)
        }
}
