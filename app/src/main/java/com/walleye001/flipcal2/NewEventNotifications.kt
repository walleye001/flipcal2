package com.walleye001.flipcal2

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.atomic.AtomicInteger

internal object AppVisibility {
    private val resumed = AtomicInteger()
    fun isVisible() = resumed.get() > 0
    fun resumed() { resumed.incrementAndGet() }
    fun paused() { resumed.decrementAndGet() }
}

class CalendarApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) = AppVisibility.resumed()
            override fun onActivityPaused(activity: Activity) = AppVisibility.paused()
            override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}

internal object NewEventNotifications {
    fun notify(context: Context, feedId: String, event: IcsParser.FeedChange) {
        if (AppVisibility.isVisible()) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val channel = "flipcal_new_events"
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "New calendar events", NotificationManager.IMPORTANCE_DEFAULT))
        val id = reminderKey("$feedId\u0000${event.uid}").hashCode()
        val intent = PendingIntent.getActivity(context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = "${event.title.replace('\n', ' ').take(80)} · ${event.whenText}"
        try {
            manager.notify(id, NotificationCompat.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("New calendar event")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setAutoCancel(true).setContentIntent(intent).build())
        } catch (e: SecurityException) {
            Log.w("NewEventNotification", "Notification permission is unavailable", e)
        }
    }
}
