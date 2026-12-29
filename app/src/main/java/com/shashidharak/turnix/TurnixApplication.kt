package com.shashidharak.turnix

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class TurnixApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCheckSetup.install()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("turnix_social", "Turnix updates", NotificationManager.IMPORTANCE_DEFAULT)
            )
        }
    }
}
