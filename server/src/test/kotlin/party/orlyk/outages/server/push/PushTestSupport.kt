package party.orlyk.outages.server.push

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Base64
import kotlin.time.Clock
import kotlin.time.Instant

/** A [Clock] whose time only moves when a test sets [current]. */
internal class TestClock(
    var current: Instant,
) : Clock {
    override fun now(): Instant = current
}

/** The messages of this throwable and every throwable in its cause chain, joined, for asserting that none quotes a secret. */
internal fun Throwable.messageChain(): String = generateSequence(this) { it.cause }.joinToString(" | ") { it.message.orEmpty() }

/** A generated RSA key pair and a [ServiceAccount] whose private key is the pair's private half in Google's PEM layout. */
internal object TestServiceAccount {
    const val TOKEN_URI = "https://oauth2.example.test/token"

    val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    val account =
        ServiceAccount(
            projectId = "test-project",
            clientEmail = "sender@test-project.example.test",
            privateKey = pem(keyPair.private.encoded),
            tokenUri = TOKEN_URI,
        )

    private fun pem(pkcs8: ByteArray): String {
        val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pkcs8)
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }
}
