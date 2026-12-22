package com.winlator.cmod.services;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.winlator.cmod.MainActivity;
import com.winlator.cmod.R;
import com.winlator.cmod.core.ProcessHelper;

import java.util.concurrent.atomic.AtomicBoolean;

public class NotificationService extends Service {
    private static final String TAG = "WinlatorNotification";
    public static final String ACTION_EXIT = "com.winlator.cmod.action.EXIT";
    private static boolean isRunning = false;
    private final AtomicBoolean exiting = new AtomicBoolean(false);
    public static PowerManager.WakeLock wakeLock = null;

    public static boolean isRunning() {
        return isRunning;
    }

    /**
     * Allulator: made when Home shows for the first time, not at the first game. For an app with our targetSdk Android asks the person
     * about notifications when the first channel is made, and without the answer the service below never starts.
     */
    public static void createChannel(android.content.Context context) {
        context.getSystemService(android.app.NotificationManager.class).createNotificationChannel(new android.app.NotificationChannel(
                MainActivity.NOTIFICATION_CHANNEL_ID, "Running game", android.app.NotificationManager.IMPORTANCE_LOW));
    }

    /** Allulator: runs as long as a game does; the game starts and stops it. */
    public static void start(android.content.Context context) {
        createChannel(context);
        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, NotificationService.class));
        } catch (RuntimeException e) {
            Log.w(TAG, "No notification for this game", e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Handle Exit before checking the notification permission. The action must still
        // work when the user has disabled notifications after the service started.
        if (intent != null && ACTION_EXIT.equals(intent.getAction())) {
            exitApplication();
            return START_NOT_STICKY;
        }
        if (exiting.get()) return START_NOT_STICKY;

        if (Build.VERSION.SDK_INT >= 33
                && ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            stopSelf();
            return START_NOT_STICKY;
        }

        // Allulator: the app's own window: brings the task back as it is, with the game on top
        Intent launchIntent = com.allulator.core.AppWindow.intent(this);
        PendingIntent contentIntent = launchIntent == null ? null : PendingIntent.getActivity(
                this, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        PendingIntent exitPendingIntent = exitPendingIntent(this);

        Notification notification = new NotificationCompat.Builder(this, MainActivity.NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.icon_gamepad)
                .setContentTitle(getApplicationInfo().loadLabel(getPackageManager()))
                .setContentText("A Windows game is running")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(contentIntent)
                .addAction(R.drawable.icon_exit, "Exit", exitPendingIntent)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setOngoing(true)
                .build();

        startForeground(MainActivity.NOTIFICATION_ID, notification);
        isRunning = true;

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        if (powerManager != null && wakeLock == null) {
            wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Winlator::KeepAlive");
        }
        return START_NOT_STICKY;
    }

    public static PendingIntent exitPendingIntent(android.content.Context context) {
        return PendingIntent.getService(context, 1,
                new Intent(context, NotificationService.class).setAction(ACTION_EXIT),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void exitApplication() {
        if (!exiting.compareAndSet(false, true)) return;

        com.winlator.cmod.steam.SteamService.shutdown(this);
        androidx.core.app.NotificationManagerCompat.from(this).cancel(com.winlator.cmod.XServerDisplayActivity.NOTIFICATION_ID);
        // Allulator: the same end as from the game's own menu (saves are copied, Home stays). What follows is for a game that hangs.
        if (com.winlator.cmod.core.GameProcess.current() instanceof com.winlator.cmod.XServerDisplayActivity) {
            ((com.winlator.cmod.XServerDisplayActivity) com.winlator.cmod.core.GameProcess.current()).exitSteamLaunchFailure();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this::endProcess, 15000);
        } else endProcess();
    }

    private void endProcess() {
        // Do not block the service main thread while terminating Wine processes.
        new Thread(() -> {
            try {
                ProcessHelper.terminateAllWineProcesses();
                long deadline = SystemClock.uptimeMillis() + 1500;
                while (SystemClock.uptimeMillis() < deadline
                        && !ProcessHelper.listRunningWineProcesses().isEmpty()) {
                    Thread.sleep(50);
                }
                ProcessHelper.killAllWineProcesses();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                ProcessHelper.killAllWineProcesses();
            } catch (Exception e) {
                Log.w(TAG, "Unable to stop all Wine processes cleanly", e);
            } finally {
                // Remove the persistent notification and all Winlator tasks before
                // terminating the app process, including when a game is active.
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                ActivityManager manager = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
                if (manager != null) {
                    for (ActivityManager.AppTask task : manager.getAppTasks()) {
                        task.finishAndRemoveTask();
                    }
                }
                com.winlator.cmod.core.GameProcess.left();   // Allulator
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        }, "WinlatorNotificationExit").start();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        com.winlator.cmod.steam.SteamService.shutdown(this);
        androidx.core.app.NotificationManagerCompat.from(this).cancel(com.winlator.cmod.XServerDisplayActivity.NOTIFICATION_ID);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        isRunning = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        com.winlator.cmod.core.GameProcess.left();   // Allulator
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isRunning = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
