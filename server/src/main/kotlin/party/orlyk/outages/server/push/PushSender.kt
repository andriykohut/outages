package party.orlyk.outages.server.push

import org.slf4j.LoggerFactory
import party.orlyk.outages.core.api.PushPayload

/** Delivers a [PushPayload] to the devices subscribed to a topic. */
interface PushSender {
    /** The delivery mechanism, "fcm" or "logging", as reported in the server's health output. */
    val mode: String

    /**
     * Sends [payload] to [topic] (see [party.orlyk.outages.core.api.topicFor]).
     *
     * Pushes to several topics are sent at the same time. Delivery problems are the sender's to handle: it
     * never throws for them, so one failed push does not stop the others. Coroutine cancellation still
     * propagates.
     */
    suspend fun send(
        topic: String,
        payload: PushPayload,
    )
}

/** A [PushSender] that only logs each push at INFO, for running the server without Firebase credentials. */
class LoggingPushSender : PushSender {
    override val mode = "logging"

    private val log = LoggerFactory.getLogger(LoggingPushSender::class.java)

    override suspend fun send(
        topic: String,
        payload: PushPayload,
    ) {
        log.info("Push to topic {}: {}", topic, payload)
    }
}
