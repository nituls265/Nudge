package com.nitulshah.nudge

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat

object NotificationHelper {
    private const val CHANNEL_ID = "nudge_intervention"
    private const val NOTIFICATION_ID = 1001

    private const val STATUS_CHANNEL_ID = "nudge_status"
    private const val WATCHER_CHANNEL_ID = "nudge_watcher"
    private const val PAUSED_NOTIFICATION_ID = 1002
    private const val RESUME_NOTIFICATION_ID = 1003
    const val WATCHER_NOTIFICATION_ID = 1004

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Scroll Intervention",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Alerts when scrolling becomes excessive"
                enableVibration(true)
            }
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
            manager.createNotificationChannel(
                NotificationChannel(
                    STATUS_CHANNEL_ID,
                    "Tracking status",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply { description = "Tells you when scroll tracking pauses or can be resumed" }
            )
            manager.createNotificationChannel(
                NotificationChannel(
                    WATCHER_CHANNEL_ID,
                    "Background tracking",
                    NotificationManager.IMPORTANCE_MIN
                ).apply {
                    description = "Shown while Nudge tracks unlocks and sessions in the background"
                    setShowBadge(false)
                }
            )
        }
    }

    /** The app's name as the user knows it, falling back to the package name. */
    fun appLabel(context: Context, packageName: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName
    }

    private fun accessibilitySettingsIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun openAppIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /** Shown the moment Nudge steps aside for [appName]. */
    fun sendPaused(context: Context, appName: String) {
        createChannel(context)   // a notification to a missing channel is dropped
        val notification = NotificationCompat.Builder(context, STATUS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Scroll tracking paused")
            .setContentText("Paused while $appName is open. If $appName showed a warning, close it and open it again.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Some apps refuse to run next to an accessibility service, so Nudge stepped aside " +
                        "while $appName is open. If $appName showed a warning, close it and open it again. " +
                        "Turn Nudge back on whenever you like."
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openAppIntent(context, 10))
            .addAction(0, "Turn back on", accessibilitySettingsIntent(context, 11))
            .build()
        context.getSystemService(NotificationManager::class.java)
            .notify(PAUSED_NOTIFICATION_ID, notification)
    }

    /** Offered when a feed app opens while scroll tracking is paused. */
    fun sendResumePrompt(context: Context, feedAppName: String) {
        createChannel(context)
        val notification = NotificationCompat.Builder(context, STATUS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Resume scroll tracking?")
            .setContentText("You're back in $feedAppName. Turn Nudge on to keep counting.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setTimeoutAfter(2 * 60_000L)
            .setContentIntent(accessibilitySettingsIntent(context, 12))
            .addAction(0, "Turn on", accessibilitySettingsIntent(context, 13))
            .build()
        context.getSystemService(NotificationManager::class.java)
            .notify(RESUME_NOTIFICATION_ID, notification)
    }

    /** Clears the pause and resume notifications once tracking is back on. */
    fun clearPauseNotifications(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(PAUSED_NOTIFICATION_ID)
        manager.cancel(RESUME_NOTIFICATION_ID)
    }

    /** The persistent notification the watcher service must show. */
    fun watcherNotification(context: Context, standardMode: Boolean): android.app.Notification =
        NotificationCompat.Builder(context, WATCHER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Nudge is tracking")
            .setContentText(
                if (standardMode) "Unlocks, sessions and feed-app time. No accessibility service."
                else "Ready to resume scroll tracking after a pause."
            )
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(openAppIntent(context, 14))
            .build()

    fun sendLevel2Notification(context: Context) {
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, InterventionActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("You're scrolling fast")
            .setContentText("Take a breath? Tap to take a break.")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
    }
}
