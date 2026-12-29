package com.shashidharak.turnix

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

internal suspend fun referralCall(
    name: String,
    args: Map<String, String> = emptyMap(),
    expectedUid: String,
    retrySafe: Boolean = false,
): Map<*, *> = FirebaseAccess.callable(name, args, expectedUid, retrySafe) as? Map<*, *>
    ?: error("Invalid response from $name.")

private suspend fun installReferral(context: Context): String? = withTimeoutOrNull(4_000) {
    suspendCancellableCoroutine { continuation ->
        val client = InstallReferrerClient.newBuilder(context.applicationContext).build()
        fun complete(code: String?) {
            if (continuation.isActive) continuation.resume(code)
            runCatching { client.endConnection() }
        }
        continuation.invokeOnCancellation { runCatching { client.endConnection() } }
        try {
            client.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(response: Int) {
                    val code = if (response == InstallReferrerClient.InstallReferrerResponse.OK) runCatching {
                        "https://turnix.invalid/?${client.installReferrer.installReferrer}".toUri()
                            .getQueryParameter("referral")?.uppercase()?.takeIf { it.matches(Regex("[A-Z0-9]{8,12}")) }
                    }.getOrNull() else null
                    complete(code)
                }
                override fun onInstallReferrerServiceDisconnected() = complete(null)
            })
        } catch (error: Exception) {
            FirebaseDiagnostics.log("InstallReferrer", "readInstallReferral", "PlayInstallReferrer", error,
                authReady = FirebaseAuth.getInstance().currentUser != null)
            complete(null)
        }
    }
}

@Composable
internal fun ReferralOnboarding(busy: Boolean, error: String?, submit: (String) -> Unit, skip: () -> Unit) {
    val context = LocalContext.current
    var code by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { installReferral(context)?.let { if (code.isBlank()) code = it } }
    AlertDialog(onDismissRequest = { if (!busy) skip() },
        title = { Text("Have an invite code?") },
        text = {
            Column {
                Text("Enter the code from the person who invited you.")
                OutlinedTextField(code, { code = it.trim().uppercase().take(12) },
                    label = { Text("Referral code") }, singleLine = true, enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { submit(code) },
            enabled = !busy && code.matches(Regex("[A-Z0-9]{8,12}"))) { Text(if (busy) "Saving…" else "Apply code") } },
        dismissButton = { TextButton(onClick = skip, enabled = !busy) { Text("Skip") } })
}

internal class ReferralCache {
    var code by mutableStateOf("")
    var summary by mutableStateOf<Map<*, *>?>(null)
    var rows by mutableStateOf<List<Map<*, *>>>(emptyList())
    var next by mutableStateOf<String?>(null)
}

@Composable
internal fun ReferralScreen(cache: ReferralCache, uid: String) {
    val context = LocalContext.current
    var request by remember { mutableIntStateOf(0) }
    var more by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf("Could not refresh invitations. Check your connection.") }
    var copied by remember { mutableStateOf("") }
    LaunchedEffect(request) {
        busy = true
        error = false
        errorMessage = "Could not refresh invitations. Check your connection."
        try {
            if (cache.code.isBlank()) cache.code = referralCall(
                "getReferralCode", expectedUid = uid, retrySafe = true)["code"] as String
            val args = if (more) cache.next?.let { mapOf("after" to it) }.orEmpty() else emptyMap()
            val data = referralCall("getReferralHistory", args, expectedUid = uid, retrySafe = true)
            val rows = (data["rows"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            cache.rows = if (more) (cache.rows + rows).distinctBy { it["id"] } else rows
            cache.summary = data
            cache.next = data["next"] as? String
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            FirebaseDiagnostics.log("Functions", "getReferralCodeAndHistory", "callable", failure,
                authReady = FirebaseAuth.getInstance().currentUser != null, region = "asia-southeast1")
            error = true
            errorMessage = FirebaseDiagnostics.userMessage(failure, "Could not refresh invitations. Check your connection.")
        }
        finally { busy = false }
    }
    val colors = if (isSystemInDarkTheme()) darkColorScheme(surface = Panel, onSurface = White,
        primary = Violet, surfaceVariant = Tile) else lightColorScheme(primary = Color(0xFF6546A7))
    MaterialTheme(colorScheme = colors) {
        Surface(shape = FeatureShape) {
            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val stats = cache.summary
                if (busy && stats == null) SkeletonScreen("referrals")
                if (error) {
                    Text(errorMessage)
                    TextButton({ more = false; request++ }) { Text("Retry") }
                }
                if (cache.code.isNotBlank()) {
                    val link = Uri.Builder().scheme("https").authority("play.google.com")
                        .path("/store/apps/details").appendQueryParameter("id", context.packageName)
                        .appendQueryParameter("referrer", "referral=${cache.code}").build().toString()
                    Column(Modifier.fillMaxWidth().depthSurface(colors.surfaceVariant, 22.dp).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Art(R.drawable.turnix_referral_gift, Modifier.size(64.dp))
                        Text("Invite friends", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Text("Potential reward: ${stats?.get("amount") ?: 50} coins per approved referral.")
                        Text("Rewards require review and credit approval.")
                    }
                    Text("Your code", style = MaterialTheme.typography.labelLarge)
                    Text(cache.code, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    fun copy(label: String, value: String) {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText(label, value))
                        copied = "$label copied"
                    }
                    fun share(whatsapp: Boolean) {
                        val intent = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, "Join me on Turnix. My referral code is ${cache.code}. $link")
                        if (whatsapp) intent.setPackage("com.whatsapp")
                        try { context.startActivity(if (whatsapp) intent else Intent.createChooser(intent, "Share Turnix")) }
                        catch (_: android.content.ActivityNotFoundException) {
                            context.startActivity(Intent.createChooser(intent.setPackage(null), "Share Turnix"))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton({ copy("Code", cache.code) }) { Text("Copy code") }
                        OutlinedButton({ copy("Link", link) }) { Text("Copy link") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button({ share(false) }) { Text("Share") }
                        OutlinedButton({ share(true) }) { Text("WhatsApp") }
                    }
                    if (copied.isNotEmpty()) Text(copied)
                }
                if (stats != null) {
                    Text("${stats["total"]} invited · ${stats["qualified"]} qualified · ${stats["pending"]} pending")
                    Text("${stats["coins"]} referral coins credited", fontWeight = FontWeight.Bold)
                    Text("Referral history", style = MaterialTheme.typography.titleLarge)
                    if (cache.rows.isEmpty()) Text("No invitations accepted yet.")
                    cache.rows.forEach { row -> key(row["id"]) {
                        val status = (row["status"] as? String).orEmpty().replace('_', ' ')
                            .replaceFirstChar { it.titlecase() }
                        val progress = ((row["progress"] as? Number)?.toInt() ?: 0).coerceIn(0, 3)
                        Column(Modifier.fillMaxWidth().depthSurface(colors.surfaceVariant).padding(12.dp)) {
                            val joined = (row["joinedAt"] as? Number)?.toLong() ?: 0
                            val date = java.text.DateFormat.getDateInstance().format(java.util.Date(joined))
                            Text("$status · $date", fontWeight = FontWeight.Bold)
                            Text("$progress / 3 qualifying opponents")
                            LinearProgressIndicator(progress = { progress / 3f }, Modifier.fillMaxWidth())
                        }
                    } }
                    if (cache.next != null) OutlinedButton({ more = true; request++ }, enabled = !busy) {
                        Text(if (busy) "Loading…" else "Load more")
                    }
                }
                Text("How it works", style = MaterialTheme.typography.titleMedium)
                Text("Share your code. Your friend enters it when joining, then completes three verified online battles against three different opponents other than you.")
            }
        }
    }
}

internal fun referralError(error: Exception): String =
    when ((error as? FirebaseFunctionsException)?.code) {
        FirebaseFunctionsException.Code.NOT_FOUND -> "That referral code was not found."
        FirebaseFunctionsException.Code.FAILED_PRECONDITION -> error.message ?: "This account is not eligible."
        else -> "Could not apply the code. Check your connection and retry."
    }
