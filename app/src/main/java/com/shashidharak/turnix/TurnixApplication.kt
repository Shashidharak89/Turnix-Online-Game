package com.shashidharak.turnix

import android.app.Application

class TurnixApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppCheckSetup.install()
    }
}
