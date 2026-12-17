package party.orlyk.outages.server.push

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ServiceAccountTest {
    @TempDir
    lateinit var tempDir: Path

    private fun keyFile(content: String): String = tempDir.resolve("key.json").also { it.writeText(content) }.toString()

    @Test
    fun loadsTheFieldsItNeedsAndIgnoresTheRest() {
        val path =
            keyFile(
                """
            {"type":"service_account","project_id":"p","private_key_id":"abc",
             "private_key":"-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n",
             "client_email":"sender@p.example","client_id":"1","token_uri":"https://oauth2.example/token"}
            """,
            )

        assertEquals(
            ServiceAccount(
                projectId = "p",
                clientEmail = "sender@p.example",
                privateKey = "-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----\n",
                tokenUri = "https://oauth2.example/token",
            ),
            ServiceAccount.load(path),
        )
    }

    @Test
    fun corruptFileErrorDoesNotQuoteThePrivateKey() {
        val corruptFiles =
            listOf(
                """{"project_id":"p","private_key":"SECRET-KEY-MATERIAL","client_email":""",
                """{"project_id":"p","private_key":"SECRET-KEY-MATERIAL","client_email":"e","token_uri":"u""",
                """{"project_id":"p","private_key":"SECRET-KEY-MATERIAL","client_email":["e"],"token_uri":"u"}""",
                """{"project_id":"p","private_key":"SECRET-KEY-MATERIAL","client_email":"e","token_uri":"u"} trailing""",
            )

        for (content in corruptFiles) {
            val path = keyFile(content)

            val failure = assertFailsWith<IllegalArgumentException>(content) { ServiceAccount.load(path) }

            assertFalse("SECRET-KEY-MATERIAL" in failure.messageChain(), failure.messageChain())
            assertNull(failure.cause, content)
        }
    }

    @Test
    fun fileMissingAFieldIsRejected() {
        val path = keyFile("""{"project_id":"p","client_email":"e","token_uri":"u"}""")

        assertFailsWith<IllegalArgumentException> { ServiceAccount.load(path) }
    }
}
