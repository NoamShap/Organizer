package com.organizer.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.organizer.ui.OrganizerApp
import kotlinx.coroutines.CompletableDeferred
import java.lang.ref.WeakReference

class MainActivity : FragmentActivity() {
    private val locked = mutableStateOf(true)
    private var backgroundedAt = 0L
    private var pendingAuth: CompletableDeferred<ActivityResult>? = null

    private val authLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        pendingAuth?.complete(it)
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as OrganizerApplication
        val platform = app.platform
        platform.activity = WeakReference(this)
        platform.resolver = { pi ->
            val d = CompletableDeferred<ActivityResult>()
            pendingAuth = d
            authLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
            val r = d.await()
            // Even a cancelled result may carry Google's error details in its data.
            r.resultCode to r.data
        }
        platform.setScreenSecure(app.model.state.value.app.blockScreenshots)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
        setContent {
            OrganizerApp(
                app.model, locked = locked.value, onUnlock = { unlock() },
                version = version,
                htmlView = { html, remote, m -> EmailWebView(html, remote, m) { app.model.open(it) } },
                logo = { m ->
                    androidx.compose.foundation.Image(
                        androidx.compose.ui.res.painterResource(R.drawable.smart_logo), "Smart Solutions", m,
                    )
                },
            )
        }
        if (savedInstanceState == null) lifecycleScope.launch {
            app.model.loadNow()
            if (app.model.state.value.app.appLock) unlock() else locked.value = false
        }
    }

    override fun onStop() {
        super.onStop()
        backgroundedAt = SystemClock.elapsedRealtime()
        (application as OrganizerApplication).model.stopReading()
    }

    override fun onStart() {
        super.onStart()
        val model = (application as OrganizerApplication).model
        if (backgroundedAt != 0L && SystemClock.elapsedRealtime() - backgroundedAt > 5 * 60_000) {
            locked.value = true
            if (model.state.value.app.appLock) unlock()
        }
        // Refresh in the background when the plan is older than 30 minutes.
        val last = model.state.value.app.lastSync ?: 0L
        if (model.state.value.app.accountEmail != null && System.currentTimeMillis() - last > 30 * 60_000) {
            model.sync(interactive = false)
        }
    }

    private fun unlock() {
        val authenticators = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            Toast.makeText(this, "Set a screen lock on this phone to protect Organizer.", Toast.LENGTH_LONG).show()
            locked.value = false
            return
        }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                locked.value = false
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Organizer")
                .setAllowedAuthenticators(authenticators)
                .build()
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }
}
