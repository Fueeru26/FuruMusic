package com.furumusic.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.io.File;
import java.util.List;

/**
 * Foreground service untuk pemisahan stem (bisa 10+ menit). Status dibagikan ke Activity lewat
 * field statis yang dibaca berkala (tanpa callback, jadi tidak ada kebocoran Activity).
 */
public class SeparationService extends Service {

    public static final String EXTRA_INPUT = "input";
    private static final String CHANNEL = "separation";
    private static final int NOTIF_ID = 1;

    public static volatile boolean running = false;
    public static volatile boolean cancel = false;
    public static volatile String message = "";
    public static volatile float fraction = 0f;
    public static volatile String error = null;
    public static volatile List<File> result = null;

    private int lastPct = -1;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || running) return START_NOT_STICKY;
        final String input = intent.getStringExtra(EXTRA_INPUT);
        if (input == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        running = true;
        cancel = false;
        error = null;
        result = null;
        fraction = 0f;
        message = "Memulai...";

        startAsForeground(buildNotification("Memulai...", 0));

        final PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        final PowerManager.WakeLock wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FuruMusic:separation");
        wl.acquire(3 * 60 * 60 * 1000L);

        new Thread(() -> {
            try {
                File model = new File(new File(getFilesDir(), "demucs"), "htdemucs_6s.onnx");
                File outDir = new File(getFilesDir(), "stems");
                List<File> files = DemucsSeparator.separate(this, Uri.fromFile(new File(input)),
                        model, outDir, (msg, frac) -> publish(msg, frac), () -> cancel);
                result = files;
            } catch (Throwable t) {
                error = cancel ? "Dibatalkan" : (t.getMessage() != null ? t.getMessage() : t.toString());
            } finally {
                try {
                    if (wl.isHeld()) wl.release();
                } catch (Exception ignored) { }
                running = false;
                stopForeground(true);
                stopSelf();
            }
        }).start();

        return START_NOT_STICKY;
    }

    private void publish(String msg, float frac) {
        message = msg;
        fraction = frac;
        int pct = Math.round(frac * 100);
        if (pct != lastPct) {
            lastPct = pct;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(NOTIF_ID, buildNotification(msg, pct));
        }
    }

    private void startAsForeground(Notification n) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private Notification buildNotification(String text, int pct) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL, "Pemisahan stem", NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("FuruMusic")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .setProgress(100, pct, false);
        return b.build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
    }
}
