package com.laddder.tellyporter.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.laddder.tellyporter.TellyPorterApp

/** "Start when TV turns on": brings the receiver up in the background after boot. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as TellyPorterApp
        if (app.settings.state.value.startOnBoot) {
            MirrorService.start(context)
        }
    }
}
