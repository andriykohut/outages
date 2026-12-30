package party.orlyk.outages.server

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.embeddedServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import party.orlyk.outages.core.source.ArchiveSource
import party.orlyk.outages.core.source.ScheduleSource
import party.orlyk.outages.core.source.cherkasy.CherkasySource
import party.orlyk.outages.core.source.chernihiv.ChernihivSource
import party.orlyk.outages.core.source.chernivtsi.ChernivtsiSource
import party.orlyk.outages.core.source.dtek.DtekSource
import party.orlyk.outages.core.source.kharkiv.KharkivSource
import party.orlyk.outages.core.source.kherson.KhersonSource
import party.orlyk.outages.core.source.khmelnytskyi.KhmelnytskyiSource
import party.orlyk.outages.core.source.kirovohrad.KirovohradSource
import party.orlyk.outages.core.source.loe.LoeClient
import party.orlyk.outages.core.source.loe.LoeSource
import party.orlyk.outages.core.source.mykolaiv.MykolaivSource
import party.orlyk.outages.core.source.poltava.PoltavaSource
import party.orlyk.outages.core.source.prykarpattia.PrykarpattiaSource
import party.orlyk.outages.core.source.rivne.RivneSource
import party.orlyk.outages.core.source.sumy.SumySource
import party.orlyk.outages.core.source.ternopil.TernopilSource
import party.orlyk.outages.core.source.volyn.VolynSource
import party.orlyk.outages.core.source.yasno.YasnoClient
import party.orlyk.outages.core.source.yasno.YasnoSource
import party.orlyk.outages.core.source.zakarpattia.ZakarpattiaSource
import party.orlyk.outages.core.source.zaporizhzhia.ZaporizhzhiaSource
import party.orlyk.outages.core.source.zhytomyr.ZhytomyrSource
import party.orlyk.outages.server.api.module
import party.orlyk.outages.server.poll.PollLoop
import party.orlyk.outages.server.poll.Poller
import party.orlyk.outages.server.push.FcmPushSender
import party.orlyk.outages.server.push.GoogleAccessTokenProvider
import party.orlyk.outages.server.push.LoggingPushSender
import party.orlyk.outages.server.push.PushSender
import party.orlyk.outages.server.push.ServiceAccount
import party.orlyk.outages.server.store.VersionStore
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.server.cio.CIO as ServerCIO

private val log = LoggerFactory.getLogger("party.orlyk.outages.server.Main")

private const val CONNECT_TIMEOUT_MILLIS = 10_000L
private const val SOCKET_TIMEOUT_MILLIS = 30_000L

/** Enough for LOE's 2.6 MB archive over a slow link. */
private const val REQUEST_TIMEOUT_MILLIS = 90_000L

private val YASNO_POLL_INTERVAL = 3.minutes

/**
 * For the Telegram channels of three operators and of Kherson's council, the other operators' own sites, which are smaller
 * than LOE's and YASNO's APIs, the files of DTEK's pages with DTEK's own Telegram channel, and the file of
 * Zhytomyroblenergo's page.
 */
private val OBLENERGO_POLL_INTERVAL = 5.minutes

/**
 * Runs the server until the process is stopped: polls LOE, YASNO's operators and the operators of Cherkasy, Rivne,
 * Ivano-Frankivsk, Kharkiv, Khmelnytskyi, Kirovohrad, Volyn, Sumy, Mykolaiv, Chernivtsi, Ternopil, Zakarpattia,
 * Chernihiv, Poltava and Zaporizhzhia regions and of the city of Kherson in the background, each on its own loop, and
 * serves the HTTP API on the configured port, with settings from the environment (see [Config.fromEnv]). Odesa region and
 * Kyiv oblast are among them when [Config.dtekFilesUrl] is set, and Zhytomyr region when [Config.zhytomyrFileUrl] is.
 *
 * Exits with status 1 when the configuration is invalid, when a service-account file is present but unusable (the
 * server never falls back to logging pushes silently, because that would hide a broken production setup), or when
 * the HTTP server cannot start. On SIGTERM Ktor's shutdown hook stops the server, after which the poll loops are
 * cancelled and the HTTP client and the store are closed.
 */
fun main() {
    val config =
        try {
            Config.fromEnv(System.getenv())
        } catch (e: IllegalArgumentException) {
            fail("Invalid configuration: ${e.message}")
        }
    val clock = Clock.System

    val http =
        HttpClient(ClientCIO) {
            engine { https { trustManager = outboundTrustManager() } }
            configureOutboundClient()
        }
    val push =
        try {
            createPushSender(config, http, clock)
        } catch (e: Exception) {
            fail("Cannot set up FCM pushes: ${e.message}")
        }
    val store = VersionStore(config.dbPath)

    val loe = LoeSource(LoeClient(http, config.userAgent))
    // One client for all of YASNO's operators: it sends their requests one at a time.
    val yasnoClient = YasnoClient(http, config.userAgent)
    val yasno = YasnoSource.OPERATORS.map { YasnoSource(yasnoClient, it) }
    val oblenergos =
        listOf(
            CherkasySource(http, config.userAgent, clock),
            RivneSource(http, config.userAgent),
            PrykarpattiaSource(http, config.userAgent),
            KharkivSource(http, config.userAgent, clock),
            KhmelnytskyiSource(http, config.userAgent, clock),
            KirovohradSource(http, config.userAgent, clock),
            VolynSource(http, config.userAgent, clock),
            SumySource(http, config.userAgent, clock),
            MykolaivSource(http, config.userAgent),
            ChernivtsiSource(http, config.userAgent),
            TernopilSource(http, config.userAgent, clock, TernopilSource.MAIN),
            TernopilSource(http, config.userAgent, clock, TernopilSource.SOUTH),
            ZakarpattiaSource(http, config.userAgent, clock),
            ChernihivSource(http, config.userAgent, clock),
            PoltavaSource(http, config.userAgent, clock, config.poltavaUrl, readsChannel = true),
            ZaporizhzhiaSource(http, config.userAgent, clock, config.zaporizhzhiaUrl),
            KhersonSource(http, config.userAgent, clock),
        )
    val dtek =
        config.dtekFilesUrl
            ?.let { url -> DtekSource.NETWORKS.map { DtekSource(http, config.userAgent, clock, url, it) } }
            .orEmpty()
    val zhytomyr = listOfNotNull(config.zhytomyrFileUrl?.let { ZhytomyrSource(http, config.userAgent, clock, it) })

    fun pollLoop(
        source: ScheduleSource,
        archive: ArchiveSource?,
        interval: Duration,
        maxBackoff: Duration = PollLoop.MAX_BACKOFF,
    ) = PollLoop(Poller(source, store, push, clock), archive, store, clock, interval, maxBackoff = maxBackoff)

    val loops =
        listOf(pollLoop(loe, loe, config.pollInterval)) +
            yasno.map { pollLoop(it, null, YASNO_POLL_INTERVAL) } +
            oblenergos.map { pollLoop(it, null, OBLENERGO_POLL_INTERVAL) } +
            // The program that writes these files backs off from the operators' sites. Doing it here too would only show
            // the hours later.
            (dtek + zhytomyr).map { pollLoop(it, null, OBLENERGO_POLL_INTERVAL, maxBackoff = OBLENERGO_POLL_INTERVAL) }
    // The store is blocking JDBC, so the loops run on the IO dispatcher.
    val polling = SupervisorJob()
    val pollScope = CoroutineScope(polling + Dispatchers.IO)
    loops.forEach { pollScope.launch { it.run() } }

    val server =
        embeddedServer(ServerCIO, port = config.port, host = "0.0.0.0") {
            module(store, listOf(loe) + yasno + oblenergos + dtek + zhytomyr, push.mode, clock)
        }
    server.monitor.subscribe(ApplicationStopped) {
        log.info("Shutting down")
        runBlocking { polling.cancelAndJoin() }
        http.close()
        store.close()
    }
    try {
        server.start(wait = true)
    } catch (e: Exception) {
        log.error("The HTTP server failed", e)
        exitProcess(1)
    }
}

/**
 * Configures the one HTTP client the server uses for all operators and FCM. Its users read status codes themselves,
 * so it keeps the default of not throwing on non-2xx answers. It asks for gzip or deflate responses and decodes
 * them before the caller reads the body, so the byte caps of the sources count decoded bytes.
 */
internal fun HttpClientConfig<*>.configureOutboundClient() {
    // The timeouts stop a response that trickles in from stalling a poll for good.
    install(HttpTimeout) {
        connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
        socketTimeoutMillis = SOCKET_TIMEOUT_MILLIS
        requestTimeoutMillis = REQUEST_TIMEOUT_MILLIS
    }
    // LOE's menu and archive are 2.6 MB of JSON each.
    install(ContentEncoding) {
        gzip()
        deflate()
    }
}

/**
 * Returns a [FcmPushSender] for the service account at [Config.fcmServiceAccountPath], or a [LoggingPushSender]
 * when there is no file at that path.
 *
 * @throws java.io.IOException if the file exists but cannot be read.
 * @throws IllegalArgumentException if the file is not a usable service-account key. The message never quotes the file.
 */
private fun createPushSender(
    config: Config,
    http: HttpClient,
    clock: Clock,
): PushSender {
    val path = config.fcmServiceAccountPath
    if (!File(path).exists()) {
        log.warn("No FCM service account at {}; pushes are only logged", path)
        return LoggingPushSender()
    }
    val account = ServiceAccount.load(path)
    val tokens =
        try {
            GoogleAccessTokenProvider(http, account, clock)
        } catch (_: Exception) {
            // The exception's message can quote part of the key.
            throw IllegalArgumentException("$path does not hold a PKCS#8 RSA private key")
        }
    return FcmPushSender(http, account, tokens)
}

private fun fail(message: String): Nothing {
    log.error(message)
    exitProcess(1)
}
