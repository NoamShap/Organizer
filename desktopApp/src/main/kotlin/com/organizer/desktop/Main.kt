package com.organizer.desktop

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.organizer.data.AppModel
import com.organizer.data.GoogleClient
import com.organizer.data.Platform
import com.organizer.data.createHttpClient
import com.organizer.ui.OrganizerApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Desktop (Windows / Mac / Linux) preview: shared planner and screens with in-app notes.
 * Google sign-in for desktop and OS-keychain storage come in the next version.
 */
class DesktopPlatform : Platform {
    private val dir = File(System.getProperty("user.home"), ".organizer").apply { mkdirs() }
    private val stateFile = File(dir, "state.bin")
    private val keyFile = File(dir, "key.bin")

    private fun key(): SecretKeySpec {
        if (!keyFile.exists()) {
            keyFile.writeBytes(ByteArray(32).also { SecureRandom().nextBytes(it) })
            runCatching { Files.setPosixFilePermissions(keyFile.toPath(), PosixFilePermissions.fromString("rw-------")) }
        }
        return SecretKeySpec(keyFile.readBytes(), "AES")
    }

    override suspend fun accessToken(scopes: List<String>, interactive: Boolean): String? = null
    override suspend fun signOut(token: String?) {}

    override suspend fun loadState(): ByteArray? = withContext(Dispatchers.IO) {
        if (!stateFile.exists()) return@withContext null
        val b = stateFile.readBytes()
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12)))
            doFinal(b, 12, b.size - 12)
        }
    }

    override suspend fun saveState(bytes: ByteArray) = withContext(Dispatchers.IO) {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        stateFile.writeBytes(iv + c.doFinal(bytes))
    }

    override suspend fun clearState() = withContext(Dispatchers.IO) {
        stateFile.delete(); keyFile.delete(); Unit
    }

    override fun speak(text: String, hebrew: Boolean) {}
    override fun stopSpeaking() {}
    override fun openLink(url: String) {
        runCatching { Desktop.getDesktop().browse(URI(url)) }
    }
    override fun systemLanguageIsHebrew(): Boolean = Locale.getDefault().language in setOf("iw", "he")
    override fun setScreenSecure(secure: Boolean) {}
    override fun scheduleMorningSync(minuteOfDay: Int) {}
    override val supportsGoogle: Boolean = false
    override val platformName: String = "desktop"
}

fun main() = application {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val model = AppModel(DesktopPlatform(), GoogleClient(createHttpClient()), scope).also { it.load() }
    Window(onCloseRequest = ::exitApplication, title = "Organizer", state = rememberWindowState(width = 480.dp, height = 860.dp)) {
        OrganizerApp(model, locked = false, onUnlock = {})
    }
}
