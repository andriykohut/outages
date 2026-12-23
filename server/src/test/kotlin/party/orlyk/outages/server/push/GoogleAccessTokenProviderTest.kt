package party.orlyk.outages.server.push

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import io.ktor.http.parseUrlEncodedParameters
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.IOException
import java.security.Signature
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class GoogleAccessTokenProviderTest {
    private val account = TestServiceAccount.account
    private val start = Instant.parse("2026-12-17T10:00:00Z")
    private val clock = TestClock(start)

    private val requests = mutableListOf<HttpRequestData>()
    private val forms = mutableListOf<Parameters>()

    private val provider =
        GoogleAccessTokenProvider(
            http =
                HttpClient(
                    MockEngine { request ->
                        requests += request
                        forms +=
                            request.body
                                .toByteArray()
                                .decodeToString()
                                .parseUrlEncodedParameters()
                        respond(
                            """{"access_token":"t${requests.size}","expires_in":3600,"token_type":"Bearer"}""",
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                ),
            account = account,
            clock = clock,
        )

    private fun base64UrlDecode(part: String): ByteArray = Base64.getUrlDecoder().decode(part)

    @Test
    fun tokenRequestCarriesValidJwt() =
        runTest {
            assertEquals("t1", provider.token())

            val request = requests.single()
            assertEquals(HttpMethod.Post, request.method)
            assertEquals(TestServiceAccount.TOKEN_URI, request.url.toString())
            val form = forms.single()
            assertEquals("urn:ietf:params:oauth:grant-type:jwt-bearer", form["grant_type"])
            val (header, claims, signature) = checkNotNull(form["assertion"]).split('.')
            assertEquals(
                Json.parseToJsonElement("""{"alg":"RS256","typ":"JWT"}"""),
                Json.parseToJsonElement(base64UrlDecode(header).decodeToString()),
            )
            val claimSet = Json.parseToJsonElement(base64UrlDecode(claims).decodeToString()).jsonObject
            assertEquals(setOf("iss", "scope", "aud", "iat", "exp"), claimSet.keys)
            assertEquals(account.clientEmail, claimSet.getValue("iss").jsonPrimitive.content)
            assertEquals("https://www.googleapis.com/auth/firebase.messaging", claimSet.getValue("scope").jsonPrimitive.content)
            assertEquals(account.tokenUri, claimSet.getValue("aud").jsonPrimitive.content)
            val issuedAt =
                claimSet
                    .getValue("iat")
                    .jsonPrimitive.content
                    .toLong()
            val expiresAt =
                claimSet
                    .getValue("exp")
                    .jsonPrimitive.content
                    .toLong()
            assertEquals(start.epochSeconds, issuedAt)
            assertEquals(3600, expiresAt - issuedAt)
            val verifier =
                Signature.getInstance("SHA256withRSA").apply {
                    initVerify(TestServiceAccount.keyPair.public)
                    update("$header.$claims".toByteArray(Charsets.US_ASCII))
                }
            assertTrue(verifier.verify(base64UrlDecode(signature)), "signature does not verify with the public key")
        }

    @Test
    fun tokenIsCached() =
        runTest {
            assertEquals("t1", provider.token())
            clock.current = start + 30.minutes
            assertEquals("t1", provider.token())

            assertEquals(1, requests.size)
        }

    @Test
    fun invalidatedTokenIsFetchedAgain() =
        runTest {
            assertEquals("t1", provider.token())

            provider.invalidate("t1")

            assertEquals("t2", provider.token())
            assertEquals(2, requests.size)
        }

    @Test
    fun refusalOfAnOlderTokenKeepsTheCurrentOne() =
        runTest {
            assertEquals("t1", provider.token())
            provider.invalidate("t1")
            assertEquals("t2", provider.token())

            provider.invalidate("t1")

            assertEquals("t2", provider.token())
            assertEquals(2, requests.size)
        }

    @Test
    fun malformedTokenResponseErrorDoesNotQuoteTheToken() =
        runTest {
            val malformed =
                GoogleAccessTokenProvider(
                    http =
                        HttpClient(
                            MockEngine {
                                respond(
                                    """{"access_token":"SECRET-TOKEN","expires_in":"soon"}""",
                                    HttpStatusCode.OK,
                                    headersOf(HttpHeaders.ContentType, "application/json"),
                                )
                            },
                        ),
                    account = account,
                    clock = clock,
                )

            val failure = assertFailsWith<IOException> { malformed.token() }

            assertFalse("SECRET-TOKEN" in failure.messageChain(), failure.messageChain())
            assertNull(failure.cause)
        }

    @Test
    fun tokenRefreshedNearExpiry() =
        runTest {
            assertEquals("t1", provider.token())

            clock.current = start + 54.minutes
            assertEquals("t1", provider.token())
            assertEquals(1, requests.size)

            clock.current = start + 56.minutes
            assertEquals("t2", provider.token())
            assertEquals(2, requests.size)
        }
}
