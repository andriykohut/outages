package party.orlyk.outages.server

import party.orlyk.outages.core.source.poltava.PoltavaSource
import party.orlyk.outages.core.source.zaporizhzhia.ZaporizhzhiaSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The server's settings: where to listen and store data, how to reach FCM and how to behave towards the operators. */
data class Config(
    val port: Int,
    val dbPath: String,
    val fcmServiceAccountPath: String,
    val pollInterval: Duration,
    val userAgent: String,
    val dtekFilesUrl: String?,
    val poltavaUrl: String,
    val zaporizhzhiaUrl: String,
    val vinnytsiaFileUrl: String?,
) {
    companion object {
        /**
         * Reads the settings from [env]. Each variable that is unset or blank takes its default:
         * - `PORT` (8080), the TCP port to listen on;
         * - `DB_PATH` (`/data/outages.db`), the SQLite database file;
         * - `FCM_SERVICE_ACCOUNT` (`/run/secrets/fcm-service-account.json`), the Firebase key file;
         * - `POLL_INTERVAL_SECONDS` (120), the time between polls of LOE, at least 60 so that no
         *   configuration polls LOE more than once a minute;
         * - `USER_AGENT` (`outages-server/0.1 (+https://github.com/andriykohut/outages)`), sent with every request to an
         *   operator;
         * - `DTEK_FILES_URL` (none), the address of the folder with the files that
         *   [DtekSource][party.orlyk.outages.core.source.dtek.DtekSource] reads. Without it the server does not offer
         *   Odesa region and Kyiv oblast;
         * - `POLTAVA_URL` (`https://www.poe.pl.ua`) and `ZAPORIZHZHIA_URL` (`https://www.zoe.com.ua`), the addresses at
         *   which this server reaches the sites of Полтаваобленерго and Запоріжжяобленерго, which can be reached only from
         *   Ukraine;
         * - `VINNYTSIA_FILE_URL` (none), the address of the file that
         *   [VinnytsiaSource][party.orlyk.outages.core.source.vinnytsia.VinnytsiaSource] reads. Without it the server does
         *   not offer Vinnytsia region.
         *
         * @throws IllegalArgumentException if `PORT` is not a whole number from 1 to 65535 or
         * `POLL_INTERVAL_SECONDS` is not a whole number of at least 60. The message names the variable.
         */
        fun fromEnv(env: Map<String, String>): Config {
            fun text(
                name: String,
                default: String,
            ) = env[name]?.takeIf { it.isNotBlank() } ?: default

            fun optional(name: String) = env[name]?.trim()?.takeIf { it.isNotEmpty() }

            fun number(
                name: String,
                default: Int,
                range: IntRange,
            ): Int {
                val raw = env[name]?.takeIf { it.isNotBlank() } ?: return default
                return raw.trim().toIntOrNull()?.takeIf { it in range }
                    ?: throw IllegalArgumentException("$name must be a whole number in $range, got \"$raw\"")
            }

            return Config(
                port = number("PORT", 8080, 1..65535),
                dbPath = text("DB_PATH", "/data/outages.db"),
                fcmServiceAccountPath = text("FCM_SERVICE_ACCOUNT", "/run/secrets/fcm-service-account.json"),
                pollInterval = number("POLL_INTERVAL_SECONDS", 120, 60..Int.MAX_VALUE).seconds,
                userAgent = text("USER_AGENT", "outages-server/0.1 (+https://github.com/andriykohut/outages)"),
                dtekFilesUrl = optional("DTEK_FILES_URL"),
                poltavaUrl = text("POLTAVA_URL", PoltavaSource.SITE_URL).trim(),
                zaporizhzhiaUrl = text("ZAPORIZHZHIA_URL", ZaporizhzhiaSource.SITE_URL).trim(),
                vinnytsiaFileUrl = optional("VINNYTSIA_FILE_URL"),
            )
        }
    }
}
