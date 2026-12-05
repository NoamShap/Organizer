package com.orgnaizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import com.orgnaizer.data.AppModel
import com.orgnaizer.data.GoogleClient
import com.orgnaizer.data.Platform
import com.orgnaizer.data.createHttpClient
import com.orgnaizer.ui.OrgnaizerApp
import kotlinx.coroutines.MainScope

/**
 * iPhone preview shell: shared planner and screens with in-app notes only.
 * Google sign-in, Keychain storage, Face ID lock and speech come in the next version.
 */
private class IosPreviewPlatform : Platform {
    private var state: ByteArray? = null
    override suspend fun accessToken(scopes: List<String>, interactive: Boolean): String? = null
    override suspend fun signOut(token: String?) {}
    override suspend fun loadState(): ByteArray? = state
    override suspend fun saveState(bytes: ByteArray) { state = bytes }
    override suspend fun clearState() { state = null }
    override fun speak(text: String, hebrew: Boolean) {}
    override fun stopSpeaking() {}
    override fun openLink(url: String) {}
    override fun systemLanguageIsHebrew(): Boolean = false
    override fun setScreenSecure(secure: Boolean) {}
    override fun scheduleMorningSync(minuteOfDay: Int) {}
    override val supportsGoogle: Boolean = false
    override val platformName: String = "iPhone"
}

fun MainViewController() = ComposeUIViewController {
    val model = remember { AppModel(IosPreviewPlatform(), GoogleClient(createHttpClient()), MainScope()).also { it.load() } }
    var locked by remember { mutableStateOf(false) }
    OrgnaizerApp(model, locked = locked, onUnlock = { locked = false })
}
