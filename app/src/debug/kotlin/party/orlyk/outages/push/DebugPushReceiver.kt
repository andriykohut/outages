package party.orlyk.outages.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import party.orlyk.outages.OutagesApp
import kotlin.time.Duration.Companion.seconds

/**
 * Debug builds only: applies the push whose JSON is in the [EXTRA_PAYLOAD] extra of a [ACTION] broadcast, as if FCM had
 * delivered it. The manifest requires the DUMP permission to send it.
 */
class DebugPushReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val payload = intent.getStringExtra(EXTRA_PAYLOAD)
        if (intent.action != ACTION || payload == null) return
        val handler = (context.applicationContext as OutagesApp).graph.pushHandler
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeout(HandleTimeout) { handler.handle(mapOf(EXTRA_PAYLOAD to payload)) }
            } catch (e: Exception) {
                Log.w(TAG, "Could not apply the debug push", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "party.orlyk.outages.DEBUG_PUSH"

        /** The intent extra with the push's JSON. It is named as Android names intent extras. */
        @Suppress("ktlint:standard:property-naming")
        const val EXTRA_PAYLOAD = "payload"
        private const val TAG = "DebugPushReceiver"
        private val HandleTimeout = 8.seconds
    }
}
