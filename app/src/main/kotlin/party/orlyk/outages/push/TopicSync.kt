package party.orlyk.outages.push

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.firebase.messaging.FirebaseMessaging
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import party.orlyk.outages.core.api.topicFor
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.sync.PushAvailability
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Joins and leaves the FCM topics that the server sends pushes to. FCM may keep a call pending for as long as the
 * device is offline or Play services are missing, because it retries by itself, so callers bound each call.
 */
interface TopicSubscriber {
    /** Subscribes this install to [topic]; subscribing to a topic it already has is harmless. Throws if FCM reports a failure. */
    suspend fun subscribe(topic: String)

    /** Unsubscribes this install from [topic]. Throws if FCM reports a failure. */
    suspend fun unsubscribe(topic: String)
}

/** The [TopicSubscriber] of Firebase Cloud Messaging. Use it only while [PushAvailability.enabled] is true. */
@Inject
@ContributesBinding(AppScope::class)
class FirebaseTopicSubscriber : TopicSubscriber {
    override suspend fun subscribe(topic: String) {
        FirebaseMessaging.getInstance().subscribeToTopic(topic).await()
    }

    override suspend fun unsubscribe(topic: String) {
        FirebaseMessaging.getInstance().unsubscribeFromTopic(topic).await()
    }
}

/**
 * Keeps the FCM topic subscriptions equal to the groups of the saved places, so the server's pushes, which go to
 * `<sourceId>-<group>`, reach exactly the groups the user follows. It does nothing while push is unavailable.
 *
 * Subscriptions do not follow the install to a new FCM token, and token callbacks are deprecated, so the topics are
 * subscribed again once a day. Subscribing to a topic the install already has is harmless.
 */
@Inject
@SingleIn(AppScope::class)
class TopicSync(
    private val places: PlaceRepository,
    @Named("pushState") private val state: DataStore<Preferences>,
    private val subscriber: Lazy<TopicSubscriber>,
    private val push: PushAvailability,
    private val clock: Clock,
) {
    /** Serialises the syncs, which a refresh, a topic worker and a retry may start at the same time. */
    private val syncing = Mutex()

    /** The topics of the saved places' groups. */
    suspend fun desired(): Set<String> = places.places().mapTo(linkedSetOf()) { topicFor(it.sourceId, it.groupId) }

    /**
     * The topics this install may be subscribed to; empty before the first [sync]. After a sync that failed or was
     * cancelled it also holds the topics that sync tried, because FCM may have accepted them.
     */
    suspend fun subscribed(): Set<String> = state.data.first()[Topics].orEmpty()

    /**
     * Subscribes to every [desired] topic and unsubscribes from the [subscribed] ones that are no longer desired.
     *
     * The desired topics join the stored set before any call is made, so an attempt that fails or is cancelled still
     * leaves its topics to be unsubscribed by a later sync once they are no longer desired. Only after every call has
     * succeeded is the stored set narrowed to exactly the desired topics and the time of the full sync recorded.
     *
     * @throws IOException if a [TopicSubscriber] call does not complete within 30 seconds.
     * @throws Exception whatever the first failing [TopicSubscriber] call threw.
     */
    suspend fun sync() {
        if (!push.enabled()) return
        syncing.withLock { syncAll() }
    }

    /** Calls [sync] when the [desired] topics differ from the [subscribed] ones or the last full sync is a day old. */
    suspend fun syncIfDue() {
        if (!push.enabled()) return
        syncing.withLock { if (isDue()) syncAll() }
    }

    private suspend fun isDue(): Boolean {
        val stored = state.data.first()
        val lastFullSync = stored[LastFullSyncMillis]?.let(Instant::fromEpochMilliseconds)
        // A time later than now was recorded while the device's clock was ahead, and does not count.
        val recentlySynced = lastFullSync != null && clock.now() - lastFullSync in Duration.ZERO..<ResubscribeAfter
        return desired() != stored[Topics].orEmpty() || !recentlySynced
    }

    private suspend fun syncAll() {
        val desired = desired()
        val stale = subscribed() - desired
        state.edit { it[Topics] = it[Topics].orEmpty() + desired }
        val topics = subscriber.value
        desired.forEach { bounded(it) { topics.subscribe(it) } }
        stale.forEach { bounded(it) { topics.unsubscribe(it) } }
        state.edit {
            it[Topics] = desired
            it[LastFullSyncMillis] = clock.now().toEpochMilliseconds()
        }
    }

    /**
     * Runs [call] for [topic], giving up after [CallTimeout] with an [IOException]. It is not `withTimeout`, whose
     * exception is a `CancellationException` that the workers rethrow instead of retrying.
     */
    private suspend fun bounded(
        topic: String,
        call: suspend () -> Unit,
    ) {
        withTimeoutOrNull(CallTimeout) { call() } ?: throw IOException("FCM did not answer for $topic within $CallTimeout")
    }

    private companion object {
        val Topics = stringSetPreferencesKey("topics")
        val LastFullSyncMillis = longPreferencesKey("last_full_sync_millis")
        val ResubscribeAfter = 24.hours
        val CallTimeout = 30.seconds
    }
}
