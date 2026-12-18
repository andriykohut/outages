package party.orlyk.outages.alarm

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import party.orlyk.outages.OutagesApp

/**
 * Plans the alarms again after something cleared or invalidated them: a reboot, an update of the app, a change of the
 * time or the time zone, or a grant of the permission for exact alarms. It tells every change listener, so the widgets
 * follow too. The manifest lists the broadcasts it listens to, and no other app can send it one.
 */
class RescheduleReceiver : BroadcastReceiver() {
    // The receiver is not exported, so only the system and this app can send it a broadcast, and any action plans the alarms again.
    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val graph = (context.applicationContext as OutagesApp).graph
        goAsyncIn(graph.appScope) { graph.changeDispatcher.dispatch() }
    }
}
