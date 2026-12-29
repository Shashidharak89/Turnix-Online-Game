package com.shashidharak.turnix
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
object AppCheckSetup {
    @Volatile private var installed = false
    @Synchronized fun install() {
        if (installed) return
        try {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(PlayIntegrityAppCheckProviderFactory.getInstance())
            installed = true
            FirebaseDiagnostics.info("AppCheck", "installProvider", "play_integrity_provider_installed", "asia-southeast1")
        } catch (error: Exception) {
            FirebaseDiagnostics.log("AppCheck", "installProvider", "providerFactory", error,
                authReady = false, region = "asia-southeast1", stage = "provider_install")
        }
    }
}
