package com.shashidharak.turnix
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
object AppCheckSetup {
    @Volatile private var installed = false
    @Synchronized fun install() {
        if (installed) return
        try {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(DebugAppCheckProviderFactory.getInstance())
            installed = true
            FirebaseDiagnostics.info("AppCheck", "installProvider", "debug_provider_installed", "asia-southeast1")
        } catch (error: Exception) {
            FirebaseDiagnostics.log("AppCheck", "installProvider", "providerFactory", error,
                authReady = false, region = "asia-southeast1", stage = "provider_install")
        }
    }
}
