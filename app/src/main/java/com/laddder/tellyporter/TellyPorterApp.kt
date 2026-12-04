package com.laddder.tellyporter

import android.app.Application
import com.laddder.tellyporter.receiver.Receiver
import com.laddder.tellyporter.settings.MirrorSettings

class TellyPorterApp : Application() {

    lateinit var settings: MirrorSettings
        private set

    lateinit var receiver: Receiver
        private set

    override fun onCreate() {
        super.onCreate()
        settings = MirrorSettings(this)
        receiver = Receiver(this, settings)
    }
}
