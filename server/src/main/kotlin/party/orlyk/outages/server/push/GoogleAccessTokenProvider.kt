package party.orlyk.outages.server.push

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.http.parameters
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import party.orlyk.outages.core.api.ApiJson
import java.io.IOException
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Thrown when Google's token endpoint answers with the non-2xx [status]. */
class TokenEndpointException(
    val status: HttpStatusCode,
    message: String,
) : IOException(message)

/**
 * Obtains OAuth access tokens for [account] with the Firebase Cloud Messaging scope, using the
 * service-account JWT bearer flow: it signs a short-lived RS256 JWT with the account's private key
 * and exchanges it at the account's token endpoint. The JWT is built with `java.security` directly so
 * the server needs no JWT library.
 *
 * A token is reused until five minutes before it expires. Concurrent callers share one refresh, and its
 * failure too, so that a slow or unreachable endpoint delays them all by one request instead of one each.
 *
 * @throws java.security.GeneralSecurityException from the constructor if `account.privateKey` is not
 * a PKCS#8 RSA key.
 */
class GoogleAccessTokenProvider(
    private val http: HttpClient,
    private val account: ServiceAccount,
    private val clock: Clock,
) {
    private class CachedToken(
        val value: String,
        val refreshAt: Instant,
    )

    @Serializable
    private class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("expires_in") val expiresInSeconds: Long,
    )

    private val privateKey = parsePrivateKey(account.privateKey)
    private val mutex = Mutex()
    private var cached: CachedToken? = null

    @Volatile
    private var lastFailure: Exception? = null

    /**
     * Returns a valid access token, requesting a new one when none is cached or the cached one is
     * within five minutes of expiry.
     *
     * @throws TokenEndpointException if the token endpoint answers with a non-2xx status.
     * @throws IOException if the token endpoint answers with a body that is not a token response; the message
     * never quotes the body, which holds the token. A failure to reach the endpoint propagates as the HTTP
     * client reports it.
     */
    suspend fun token(): String {
        val failureBefore = lastFailure
        return mutex.withLock {
            val current = cached
            if (current != null && clock.now() < current.refreshAt) return current.value
            // Another failure than before the wait for the lock means that a refresh failed during that wait.
            lastFailure?.let { if (it !== failureBefore) throw it }
            try {
                fetchToken().also { cached = it }.value
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
                throw e
            }
        }
    }

    /**
     * Drops the token [refused] by Google from the cache, so the next [token] call requests a new one. A token that has
     * already replaced it stays.
     */
    suspend fun invalidate(refused: String) =
        mutex.withLock {
            if (cached?.value == refused) cached = null
        }

    private suspend fun fetchToken(): CachedToken {
        val requestedAt = clock.now()
        val response =
            http.submitForm(
                url = account.tokenUri,
                formParameters =
                    parameters {
                        append("grant_type", "urn:ietf:params:oauth:grant-type:jwt-bearer")
                        append("assertion", signedJwt(requestedAt))
                    },
            )
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw TokenEndpointException(
                response.status,
                "Google token endpoint answered HTTP ${response.status.value}: ${body.take(MAX_ERROR_BODY)}",
            )
        }
        val token =
            try {
                ApiJson.json.decodeFromString(TokenResponse.serializer(), body)
            } catch (_: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException; its message quotes the body, which holds the token.
                throw IOException("Google token endpoint answered HTTP ${response.status.value} with a body that is not a token response")
            }
        return CachedToken(token.accessToken, refreshAt = requestedAt + token.expiresInSeconds.seconds - REFRESH_MARGIN)
    }

    private fun signedJwt(issuedAt: Instant): String {
        val claims =
            buildJsonObject {
                put("iss", account.clientEmail)
                put("scope", FCM_SCOPE)
                put("aud", account.tokenUri)
                put("iat", issuedAt.epochSeconds)
                put("exp", issuedAt.epochSeconds + JWT_LIFETIME_SECONDS)
            }
        val signingInput = "${base64Url(JWT_HEADER.toByteArray())}.${base64Url(claims.toString().toByteArray())}"
        val signature =
            Signature.getInstance("SHA256withRSA").run {
                initSign(privateKey)
                update(signingInput.toByteArray(Charsets.US_ASCII))
                sign()
            }
        return "$signingInput.${base64Url(signature)}"
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private companion object {
        const val FCM_SCOPE = "https://www.googleapis.com/auth/firebase.messaging"
        const val JWT_HEADER = """{"alg":"RS256","typ":"JWT"}"""
        const val JWT_LIFETIME_SECONDS = 3600L
        const val MAX_ERROR_BODY = 500
        val REFRESH_MARGIN = 5.minutes

        fun parsePrivateKey(pem: String): PrivateKey {
            val base64 = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
            val der = Base64.getMimeDecoder().decode(base64)
            return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
        }
    }
}
