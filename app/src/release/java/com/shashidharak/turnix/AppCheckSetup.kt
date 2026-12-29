package com.shashidharak.turnix
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
object AppCheckSetup {
    @Volatile private var installed = false
    @Synchronized fun install() {
        if (installed) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
        installed = true
    }
}
