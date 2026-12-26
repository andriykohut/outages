package party.orlyk.outages.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class ConfigTest {
    @Test
    fun configDefaults() {
        val config = Config.fromEnv(emptyMap())

        assertEquals(
            Config(
                port = 8080,
                dbPath = "/data/outages.db",
                fcmServiceAccountPath = "/run/secrets/fcm-service-account.json",
                pollInterval = 120.seconds,
                userAgent = "outages-server/0.1 (+https://github.com/andriykohut/outages)",
                dtekFilesUrl = null,
                poltavaUrl = "https://www.poe.pl.ua",
                zaporizhzhiaUrl = "https://www.zoe.com.ua",
                vinnytsiaFileUrl = null,
            ),
            config,
        )
    }

    @Test
    fun configOverrides() {
        val config =
            Config.fromEnv(
                mapOf(
                    "PORT" to "9000",
                    "DB_PATH" to "/tmp/x.db",
                    "FCM_SERVICE_ACCOUNT" to "/tmp/sa.json",
                    "POLL_INTERVAL_SECONDS" to "60",
                    "USER_AGENT" to "outages-server/9",
                    "DTEK_FILES_URL" to "http://files.test/dtek",
                    "POLTAVA_URL" to "https://poltava.test:8443",
                    "ZAPORIZHZHIA_URL" to "https://zaporizhzhia.test:8443",
                    "VINNYTSIA_FILE_URL" to "http://files.test/vinnytsia.json",
                ),
            )

        assertEquals(
            Config(
                port = 9000,
                dbPath = "/tmp/x.db",
                fcmServiceAccountPath = "/tmp/sa.json",
                pollInterval = 60.seconds,
                userAgent = "outages-server/9",
                dtekFilesUrl = "http://files.test/dtek",
                poltavaUrl = "https://poltava.test:8443",
                zaporizhzhiaUrl = "https://zaporizhzhia.test:8443",
                vinnytsiaFileUrl = "http://files.test/vinnytsia.json",
            ),
            config,
        )
    }

    @Test
    fun blankVariablesTakeTheirDefaults() {
        val names =
            listOf(
                "PORT",
                "DB_PATH",
                "POLL_INTERVAL_SECONDS",
                "DTEK_FILES_URL",
                "POLTAVA_URL",
                "ZAPORIZHZHIA_URL",
                "VINNYTSIA_FILE_URL",
            )
        val config = Config.fromEnv(names.associateWith { " " })

        assertEquals(8080, config.port)
        assertEquals("/data/outages.db", config.dbPath)
        assertEquals(120.seconds, config.pollInterval)
        assertEquals(null, config.dtekFilesUrl)
        assertEquals("https://www.poe.pl.ua", config.poltavaUrl)
        assertEquals("https://www.zoe.com.ua", config.zaporizhzhiaUrl)
        assertEquals(null, config.vinnytsiaFileUrl)
    }

    @Test
    fun invalidNumbersAreRejectedByName() {
        for ((name, value) in listOf(
            "PORT" to "abc",
            "PORT" to "0",
            "PORT" to "70000",
            "POLL_INTERVAL_SECONDS" to "0",
            "POLL_INTERVAL_SECONDS" to "-5",
            "POLL_INTERVAL_SECONDS" to "59",
        )) {
            val failure = assertFailsWith<IllegalArgumentException>("$name=$value") { Config.fromEnv(mapOf(name to value)) }

            assertEquals(true, name in failure.message.orEmpty(), failure.message)
        }
    }
}
