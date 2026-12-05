package com.organizer.android

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.organizer.core.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Morning job: silent read-only sync, then a notification that shows counts only (no content). */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OrganizerApplication
        val model = app.model
        val ok = withContext(Dispatchers.Main) {
            model.loadNow()
            model.syncNow(interactive = false)
        }
        val brief = model.state.value.brief
        val meetings = brief?.timed?.count { it.status == Status.OPEN && !it.item.allDay } ?: 0
        val items = brief?.flexible?.count { it.status == Status.OPEN } ?: 0
        notify(
            if (ok) "Your plan for today is ready"
            else "Open Organizer to update today's plan",
            "$meetings meetings · $items action items",
        )
        return Result.success()
    }

    private fun notify(title: String, text: String) {
        val ctx = applicationContext
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(ctx, OrganizerApplication.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("Organizer")
            .setContentText("Your daily plan is ready")
            .build()
        val n = NotificationCompat.Builder(ctx, OrganizerApplication.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .build()
        NotificationManagerCompat.from(ctx).notify(1, n)
    }
}
