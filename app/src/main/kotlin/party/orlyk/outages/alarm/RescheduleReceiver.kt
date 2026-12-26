package party.orlyk.outages.alarm

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import party.orlyk.outages.OutagesApp
import party.orlyk.outages.notify.Channels

/**
 * Plans the alarms again after something cleared or invalidated them: a reboot, an update of the app, a change of the
 * time or the time zone, or a grant of the permission for exact alarms. It tells every change listener, so the widgets
 * follow too. After a change of the language, the phone's or only the app's, planning again translates the pinned
 * countdowns, and it renames the notification channels as well. The manifest lists the broadcasts it listens to, and no
 * other app can send it one.
 */
class RescheduleReceiver : BroadcastReceiver() {
    // The receiver is not exported, so only the system and this app can send it a broadcast, and any action plans the alarms again.
    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == Intent.ACTION_LOCALE_CHANGED) Channels.create(context)
        val graph = (context.applicationContext as OutagesApp).graph
        goAsyncIn(graph.appScope) { graph.changeDispatcher.dispatch() }
    }
}
