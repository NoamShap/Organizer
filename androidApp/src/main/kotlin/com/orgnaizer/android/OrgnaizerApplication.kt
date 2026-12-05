package com.orgnaizer.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.orgnaizer.data.AppModel
import com.orgnaizer.data.GoogleClient
import com.orgnaizer.data.createHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class OrganizerApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var platform: AndroidPlatform
    lateinit var model: AppModel

    override fun onCreate() {
        super.onCreate()
        val http = createHttpClient()
        platform = AndroidPlatform(this, http)
        model = AppModel(platform, GoogleClient(http), scope)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Daily brief", NotificationManager.IMPORTANCE_DEFAULT)
        )
        scope.launch {
            model.loadNow()
            platform.scheduleMorningSync(model.state.value.app.morningMinute)
            model.state.map { it.app.accountEmail }.distinctUntilChanged().collect { platform.rememberAccount(it) }
        }
    }

    companion object { const val CHANNEL = "brief" }
}
