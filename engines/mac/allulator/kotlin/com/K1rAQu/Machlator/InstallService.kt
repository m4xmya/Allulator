package com.K1rAQu.Machlator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.allulator.core.AppWindow

/**
 * Keeps the app alive and the processor awake while a game is installed from a disk image ([MacInstall]), with Allulator closed or the
 * screen off, and shows how far it is. The work is not done here: without this service it goes on for as long as the system lets it.
 */
class InstallService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private var lastStart = 0
    private val tick = Runnable { look() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == STOP) MacInstall.job?.let { MacInstall.stop(it) }
        try {
            startForeground(ID, build(MacInstall.job), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } catch (e: Exception) {  // Android does not allow it here and now
            StoreLog.i("MLR_STORE", "the service for installing was refused: $e")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (wake == null) wake = runCatching {
            (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "allulator:install").apply {
                setReferenceCounted(false)
                acquire(6L * 60 * 60 * 1000)
            }
        }.getOrNull()
        look()
        // After the process was killed the next start of the app goes on with it (MacInstall.afterRestart).
        return START_NOT_STICKY
    }

    private fun look() {
        main.removeCallbacks(tick)
        val job = MacInstall.job ?: return finish()
        runCatching { notifications(this).notify(ID, build(job)) }
        main.postDelayed(tick, 1000)
    }

    private fun finish() {
        main.removeCallbacks(tick)
        release()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf(lastStart)  // only when no newer start is on its way
    }

    private fun release() {
        runCatching { wake?.release() }
        wake = null
    }

    /** Android 15 and later give such a service six hours a day. */
    override fun onTimeout(startId: Int, fgsType: Int) = finish()

    override fun onDestroy() {
        main.removeCallbacks(tick)
        release()
        super.onDestroy()
    }

    private fun build(job: MacInstall.Job?): Notification {
        val (what, percent) = job?.state() ?: ("Finishing" to -1)
        val stop = PendingIntent.getService(this, 1, Intent(this, InstallService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return base(this, "Installing ${job?.title ?: "a game"}", if (percent < 0) what else if (what == MacInstall.INSTALLING) "$percent%" else "$what: $percent%")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, percent.coerceAtLeast(0), percent < 0)
            .apply { if (job != null && !job.stopping) addAction(Notification.Action.Builder(null as Icon?, "Cancel", stop).build()) }
            .build()
    }

    companion object {
        private const val CHANNEL = "mac_installing"
        const val ID = 2079
        const val ID_END = 2080
        const val STOP = "com.allulator.mac.STOP_INSTALLING"

        private fun notifications(ctx: Context) = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        private fun base(ctx: Context, title: String, text: String): Notification.Builder {
            notifications(ctx).createNotificationChannel(NotificationChannel(CHANNEL, "Installing Mac games", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            val open = AppWindow.intent(ctx)?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE) }
            return Notification.Builder(ctx, CHANNEL).setContentTitle(title).setContentText(text).setOnlyAlertOnce(true).setContentIntent(open)
        }

        fun start(ctx: Context) {
            runCatching { ctx.startForegroundService(Intent(ctx, InstallService::class.java)) }
                .onFailure { StoreLog.i("MLR_STORE", "the service for installing was not started: $it") }
        }

        /** How it ended, for someone who is not looking at Allulator. */
        fun say(ctx: Context, title: String, text: String) {
            runCatching {
                notifications(ctx).notify(ID_END, base(ctx, title, text).setSmallIcon(android.R.drawable.stat_sys_download_done).setStyle(Notification.BigTextStyle().bigText(text))
                    .setAutoCancel(true).build())
            }
        }

        fun unsay(ctx: Context) = notifications(ctx).cancel(ID_END)
    }
}
