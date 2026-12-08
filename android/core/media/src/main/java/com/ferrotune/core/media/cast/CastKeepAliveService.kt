package com.ferrotune.core.media.cast

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.ferrotune.core.media.NativeAudioLogger
import com.google.android.gms.cast.framework.CastContext
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Keeps the app running while it casts; see [CastKeepAliveService]. */
interface CastKeepAlive {
    fun start(deviceName: String?)

    fun stop()
}

@Singleton
class AndroidCastKeepAlive @Inject constructor(
    @ApplicationContext private val context: Context,
) : CastKeepAlive {
    override fun start(deviceName: String?) {
        val intent = Intent(context, CastKeepAliveService::class.java)
            .putExtra(CastKeepAliveService.EXTRA_DEVICE_NAME, deviceName)
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: Exception) {
            // Android refuses a foreground start from the background; casting
            // still works, only reporting pauses while the app is frozen.
            NativeAudioLogger.warn(TAG, "cast_keep_alive_start_failed", "Cast keep-alive service not started", throwable = e)
        }
    }

    override fun stop() {
        context.stopService(Intent(context, CastKeepAliveService::class.java))
    }

    private companion object {
        const val TAG = "CastKeepAlive"
    }
}

/**
 * Foreground service held while this phone casts. The phone's own player is
 * paused then, so without it Android freezes the app once the screen is off:
 * the receiver's track changes stop reaching the server, and remote commands
 * and queue edits stop reaching the receiver.
 */
class CastKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_CASTING) {
            runCatching { CastContext.getSharedInstance(this).sessionManager.endCurrentSession(true) }
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification(intent?.getStringExtra(EXTRA_DEVICE_NAME))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun buildNotification(deviceName: String?): Notification {
        NotificationManagerCompat.from(this).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Casting")
                .setDescription("Shown while Ferrotune plays on a Cast device")
                .setShowBadge(false)
                .build(),
        )
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, CastKeepAliveService::class.java).setAction(ACTION_STOP_CASTING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(androidx.media3.session.R.drawable.media3_notification_small_icon)
            .setContentTitle(deviceName?.let { "Casting to $it" } ?: "Casting")
            .setContentIntent(open)
            .addAction(0, "Stop casting", stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val EXTRA_DEVICE_NAME = "deviceName"
        private const val ACTION_STOP_CASTING = "com.ferrotune.core.media.cast.STOP_CASTING"
        private const val CHANNEL_ID = "ferrotune_casting"
        private const val NOTIFICATION_ID = 0xCA57
    }
}
