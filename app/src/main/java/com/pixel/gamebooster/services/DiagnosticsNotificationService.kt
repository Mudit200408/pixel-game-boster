package com.pixel.gamebooster.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.pixel.gamebooster.MainActivity
import com.pixel.gamebooster.R
import com.pixel.gamebooster.data.repository.SettingsRepository
import com.pixel.gamebooster.diagnostics.SessionDiagnosticsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground notification service shown whenever Session Diagnostics is enabled,
 * reflecting whether logging is on standby or actively recording a session.
 */
class DiagnosticsNotificationService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    companion object {
        private const val CHANNEL_ID = "session_diagnostics_channel"
        private const val NOTIFICATION_ID = 2002
        private const val ACTION_DISABLE_DIAGNOSTICS =
            "com.pixel.gamebooster.action.DISABLE_SESSION_DIAGNOSTICS"
        private const val ACTION_STOP_LOGGING =
            "com.pixel.gamebooster.action.STOP_SESSION_LOGGING"

        fun sync(context: Context, enabled: Boolean) {
            if (enabled) {
                start(context)
            } else {
                stop(context)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, DiagnosticsNotificationService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DiagnosticsNotificationService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val isRecording = SessionDiagnosticsManager.activeRecordingFileName.value != null
        startForeground(NOTIFICATION_ID, buildNotification(isRecording))

        serviceScope.launch {
            SessionDiagnosticsManager.activeRecordingFileName.collectLatest { activeFile ->
                val manager = getSystemService(NotificationManager::class.java) ?: return@collectLatest
                manager.notify(NOTIFICATION_ID, buildNotification(activeFile != null))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISABLE_DIAGNOSTICS -> {
                SettingsRepository.getInstance(applicationContext).setSessionDiagnosticsEnabled(false)
                SessionDiagnosticsManager.stopImmediately(applicationContext)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_LOGGING -> {
                SessionDiagnosticsManager.stopImmediately(applicationContext)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.diagnostics_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.diagnostics_notif_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(isRecording: Boolean): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val disableIntent = Intent(this, DiagnosticsNotificationService::class.java).apply {
            action = ACTION_DISABLE_DIAGNOSTICS
        }
        val disablePendingIntent = PendingIntent.getService(
            this,
            1,
            disableIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val titleRes = if (isRecording) {
            R.string.diagnostics_notif_title_recording
        } else {
            R.string.diagnostics_notif_title_idle
        }
        val textRes = if (isRecording) {
            R.string.diagnostics_notif_text_recording
        } else {
            R.string.diagnostics_notif_text_idle
        }

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(titleRes))
            .setContentText(getString(textRes))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPendingIntent)

        if (isRecording) {
            val stopLoggingIntent = Intent(this, DiagnosticsNotificationService::class.java).apply {
                action = ACTION_STOP_LOGGING
            }
            val stopLoggingPendingIntent = PendingIntent.getService(
                this,
                2,
                stopLoggingIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(
                0,
                getString(R.string.diagnostics_notif_action_stop_logging),
                stopLoggingPendingIntent,
            )
        }

        return builder
            .addAction(
                0,
                getString(R.string.diagnostics_notif_action_turn_off),
                disablePendingIntent,
            )
            .build()
    }
}
