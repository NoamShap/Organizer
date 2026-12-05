package com.organizer.android

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.speech.tts.TextToSpeech
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.organizer.data.Platform
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.http.parameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.security.KeyStore
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Android implementation of the shared [Platform] services. */
class AndroidPlatform(private val context: Context, private val http: HttpClient) : Platform {

    /** Set by MainActivity: shows Google's consent/account screen and returns its result. */
    var resolver: (suspend (PendingIntent) -> Pair<Int, Intent?>)? = null
    var activity: WeakReference<ComponentActivity>? = null
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    // ---------------- Google authorization (read-only scopes) ----------------

    override suspend fun accessToken(scopes: List<String>, interactive: Boolean): String? {
        val client = Identity.getAuthorizationClient(context)
        val builder = AuthorizationRequest.builder().setRequestedScopes(scopes.map { Scope(it) })
        prefs.getString("email", null)?.let { builder.setAccount(Account(it, "com.google")) }
        try {
            val result = client.authorize(builder.build()).await()
            if (!result.hasResolution()) return result.accessToken?.takeIf { it.isNotBlank() }
            if (!interactive) return null
            val pi = result.pendingIntent ?: throw IllegalStateException("Google returned no sign-in screen")
            val resolve = resolver ?: throw IllegalStateException("Open the app to sign in")
            val (code, data) = resolve(pi)
            if (data == null) {
                throw IllegalStateException(
                    if (code == 0) "Sign-in was closed before finishing (no account chosen or access denied)."
                    else "Sign-in ended with result $code."
                )
            }
            return client.getAuthorizationResultFromIntent(data).accessToken?.takeIf { it.isNotBlank() }
        } catch (e: ApiException) {
            throw IllegalStateException(explain(e.statusCode, e.message))
        }
    }

    private fun explain(code: Int, raw: String?): String = when (code) {
        CommonStatusCodes.DEVELOPER_ERROR ->
            "Google rejected the app registration (code 10). In Google Cloud > Clients, the Android client must use " +
                "package com.organizer.app and SHA-1 DE:E0:14:09:4E:2B:6B:F2:45:1F:4D:CD:C3:CC:CC:B5:54:A5:66:BC, " +
                "in the same project where the APIs are enabled."
        CommonStatusCodes.NETWORK_ERROR -> "No connection to Google (code 7). Check the internet connection."
        CommonStatusCodes.CANCELED, 12501 -> "Sign-in was cancelled."
        CommonStatusCodes.SIGN_IN_REQUIRED -> "Choose a Google account on this phone first (code 4)."
        else -> "Google sign-in failed (code $code): ${raw ?: "unknown error"}"
    }

    override suspend fun forgetToken(token: String) = withContext(Dispatchers.IO) {
        runCatching { com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, token) }
        Unit
    }

    /** Remembers which account was used so later background syncs pick the same one. */
    fun rememberAccount(email: String?) {
        prefs.edit().apply { if (email == null) remove("email") else putString("email", email) }.apply()
    }

    override suspend fun signOut(token: String?) {
        if (token != null) runCatching {
            http.submitForm("https://oauth2.googleapis.com/revoke", parameters { append("token", token) })
        }
        rememberAccount(null)
    }

    // ---------------- Encrypted state (AES-GCM, key in Android Keystore) ----------------

    private val stateFile get() = File(context.noBackupFilesDir, "state.bin")
    private val keyAlias = "organizer_state_key"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(keyAlias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    override suspend fun loadState(): ByteArray? = withContext(Dispatchers.IO) {
        val f = stateFile
        if (!f.exists()) return@withContext null
        val bytes = f.readBytes()
        val iv = bytes.copyOfRange(0, 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    override suspend fun saveState(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(bytes)
        val tmp = File(context.noBackupFilesDir, "state.tmp")
        tmp.writeBytes(out)
        tmp.renameTo(stateFile)
        Unit
    }

    override suspend fun clearState() = withContext(Dispatchers.IO) {
        stateFile.delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(keyAlias) }
        rememberAccount(null)
        Unit
    }

    // ---------------- Read aloud (on-device text-to-speech) ----------------

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pending: Pair<String, Boolean>? = null

    override fun speak(text: String, hebrew: Boolean) {
        val engine = tts
        if (engine == null) {
            pending = text to hebrew
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                pending?.let { (t, h) -> if (ttsReady) say(t, h) }
                pending = null
            }
        } else if (ttsReady) say(text, hebrew) else pending = text to hebrew
    }

    private fun say(text: String, hebrew: Boolean) {
        val engine = tts ?: return
        engine.language = if (hebrew) Locale("iw", "IL") else Locale.ENGLISH
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "brief")
    }

    override fun stopSpeaking() {
        tts?.stop()
    }

    // ---------------- Misc ----------------

    override fun openLink(url: String) {
        val uri = Uri.parse(url)
        val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // The Gmail app ignores links to a single message (it opens the inbox or fails), so open
        // Gmail message links in the default browser instead.
        if (uri.host == "mail.google.com") defaultBrowser()?.let { intent.setPackage(it) }
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    override fun composeEmail(to: List<String>, cc: List<String>, subject: String, body: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            putExtra(Intent.EXTRA_EMAIL, to.toTypedArray())
            if (cc.isNotEmpty()) putExtra(Intent.EXTRA_CC, cc.toTypedArray())
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Let the user pick the mail app (and account) every time; they have several.
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Write with…").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    override fun openLinkWithChooser(url: String, title: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
        runCatching { context.startActivity(Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { openLink(url) }
    }

    private fun defaultBrowser(): String? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val pm = context.packageManager
        val def = pm.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (def != null && def != "android" && !def.contains("resolver")) return def
        return pm.queryIntentActivities(probe, 0).map { it.activityInfo.packageName }
            .firstOrNull { it != "com.google.android.gm" }
    }

    override fun systemLanguageIsHebrew(): Boolean = Locale.getDefault().language in setOf("iw", "he")

    override fun setScreenSecure(secure: Boolean) {
        main.post {
            val w = activity?.get()?.window ?: return@post
            if (secure) w.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun scheduleMorningSync(minuteOfDay: Int) {
        // Run about 30 minutes before the brief time so the plan is ready.
        val target = (minuteOfDay - 30 + 24 * 60) % (24 * 60)
        val now = Calendar.getInstance()
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val delay = ((target - nowMin) + 24 * 60) % (24 * 60)
        val req = PeriodicWorkRequestBuilder<SyncWorker>(24, TimeUnit.HOURS)
            .setInitialDelay(delay.toLong(), TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("morning-brief", ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    override val supportsGoogle: Boolean = true
    override val platformName: String = "Android"
}
