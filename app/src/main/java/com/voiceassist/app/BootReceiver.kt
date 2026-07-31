package com.voiceassist.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Only restart the listener for a signed-in, subscribed user —
            // there's no free/signed-out mode for this service to run in.
            // TailorWakeService double-checks both itself too, but no
            // sense starting a foreground service just to have it
            // immediately stop itself.
            if (AccountManager.isLoggedIn(context) && SubscriptionManager.isSubscribed(context)) {
                val serviceIntent = Intent(context, TailorWakeService::class.java)
                context.startForegroundService(serviceIntent)
            }
        }
    }
}
