package party.orlyk.outages.push

import android.annotation.SuppressLint
import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import party.orlyk.outages.OutagesApp
import kotlin.time.Duration.Companion.seconds

/**
 * Receives the topic pushes that carry a schedule. It does not observe token changes: [TopicSync] subscribes the
 * topics again every day, which covers a new token, and `onNewToken` is deprecated.
 */
@SuppressLint("MissingFirebaseInstanceTokenRefresh")
class OutagesMessagingService : FirebaseMessagingService() {
    /**
     * Applies the pushed schedule before returning. FCM runs this on a worker thread and allows about 20 seconds, so
     * the work stops after [HandleTimeout]. A push that cannot be applied in time, or at all, requests a refresh
     * instead; nothing escapes to crash the service.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        val graph = (applicationContext as OutagesApp).graph
        try {
            runBlocking { withTimeout(HandleTimeout) { graph.pushHandler.handle(message.data) } }
        } catch (e: Exception) {
            Log.w(TAG, "Could not apply a push; requesting a refresh", e)
            graph.refreshScheduler.refreshNow()
        }
    }

    private companion object {
        const val TAG = "OutagesMessaging"
        val HandleTimeout = 8.seconds
    }
}
