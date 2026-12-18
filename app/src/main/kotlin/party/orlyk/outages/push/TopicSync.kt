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
import party.orlyk.outages.core.api.topicFor
import party.orlyk.outages.data.PlaceRepository
import party.orlyk.outages.sync.PushAvailability
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Joins and leaves the FCM topics that the server sends pushes to. */
interface TopicSubscriber {
    /** Subscribes this install to [topic]; subscribing to a topic it already has is harmless. Throws if FCM cannot be reached. */
    suspend fun subscribe(topic: String)

    /** Unsubscribes this install from [topic]. Throws if FCM cannot be reached. */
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
 * Keeps the FCM topic subscriptions equal to the groups of the saved places, so the server's `loe-<group>` pushes
 * reach exactly the groups the user follows. It does nothing while push is unavailable.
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

    /** The topics that the last successful [sync] subscribed to; empty before the first one. */
    suspend fun subscribed(): Set<String> = state.data.first()[Topics].orEmpty()

    /**
     * Subscribes to every [desired] topic and unsubscribes from the [subscribed] ones that are no longer desired.
     * The new set and the time are stored only after every call has succeeded, so a failure leaves the stored set
     * as it was and the next sync redoes the work.
     *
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
        return desired() != stored[Topics].orEmpty() || lastFullSync == null || clock.now() - lastFullSync >= ResubscribeAfter
    }

    private suspend fun syncAll() {
        val desired = desired()
        val stale = subscribed() - desired
        val topics = subscriber.value
        desired.forEach { topics.subscribe(it) }
        stale.forEach { topics.unsubscribe(it) }
        state.edit {
            it[Topics] = desired
            it[LastFullSyncMillis] = clock.now().toEpochMilliseconds()
        }
    }

    private companion object {
        val Topics = stringSetPreferencesKey("topics")
        val LastFullSyncMillis = longPreferencesKey("last_full_sync_millis")
        val ResubscribeAfter = 24.hours
    }
}
