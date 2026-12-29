package com.shashidharak.turnix

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.credentials.CredentialManager
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.NoCredentialException
import kotlinx.coroutines.CancellationException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.tasks.await

class MainActivity : ComponentActivity() {
    private val vm: TurnixViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TurnixApp(vm, signIn = ::googleLogin, signOut = ::googleLogout)
        }
    }

    override fun onStart() {
        super.onStart()
        vm.resumeOnlineListeners()
    }

    override fun onStop() {
        vm.pauseOnlineListeners()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        vm.onForeground()
    }

    private suspend fun googleLogin() {
        val option = GetSignInWithGoogleOption.Builder(getString(R.string.default_web_client_id)).build()
        val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val credential = try {
            CredentialManager.create(this).getCredential(context = this, request = request).credential
        } catch (_: NoCredentialException) {
            vm.showMessage("No Google account was available. Add a Google account to this device and try again.")
            return
        }
        require(credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
            "Select a Google account."
        }
        val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
        FirebaseAuth.getInstance().signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
        try {
            FirebaseAccess.requireGoogleSession()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            FirebaseDiagnostics.log("FirebaseAuth", "verifyGoogleSession", "currentSession", error,
                authReady = FirebaseAuth.getInstance().currentUser != null)
            vm.showMessage(FirebaseDiagnostics.userMessage(error,
                "Google sign-in completed, but Turnix could not verify the Firebase session yet. Your account remains signed in; retry when connected."))
        }
        vm.offerReferralOnboarding()
    }

    private suspend fun googleLogout() {
        if (!vm.signOut()) return
        try {
            CredentialManager.create(this).clearCredentialState(ClearCredentialStateRequest())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            FirebaseDiagnostics.log("GoogleCredential", "clearCredentialState", "CredentialManager", error,
                authReady = FirebaseAuth.getInstance().currentUser != null)
            vm.showMessage("Signed out. The device could not clear its Google account selection.")
        }
    }
}
