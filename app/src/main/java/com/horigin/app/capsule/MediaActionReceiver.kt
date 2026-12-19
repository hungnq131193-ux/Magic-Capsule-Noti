package com.horigin.app.capsule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Internal receiver forwarding `Notification.MediaStyle` transport button taps to the active player. */
class MediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        MediaCapsuleTracker.onTransportAction(context, intent.action)
    }
}
