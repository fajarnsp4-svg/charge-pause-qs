package com.opencode.charge_pause_qs;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

public class BatteryOverlayService extends Service {
    private static final String CH = "charge_pause_overlay";
    private static final int NOTIF_ID = 4401;
    private static final long INTERVAL_MS = 2000L;

    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean loop = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!loop) return;
            new Thread(() -> {
                Su.State s = Su.readState();
                if (!s.paused || !s.overlay) {
                    stopSelf();
                    return;
                }
                String line = s.currentMa.isEmpty()
                        ? "Baterai " + s.capacity + "% (bypass)"
                        : "Baterai " + s.capacity + "% • " + s.currentMa + " mA (bypass)";
                postNotif(line);
                h.postDelayed(tick, INTERVAL_MS);
            }).start();
        }
    };

    public static void sync(Context ctx) {
        new Thread(() -> {
            Su.State s = Su.readState();
            sync(ctx, s.paused, s.overlay);
        }).start();
    }

    public static void sync(Context ctx, boolean paused, boolean overlayOn) {
        Intent i = new Intent(ctx, BatteryOverlayService.class);
        if (paused && overlayOn) {
            try {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
                else ctx.startService(i);
            } catch (Exception ignored) {
                // Android 12+ bisa menolak FGS dari latar belakang saat boot.
            }
        } else {
            ctx.stopService(i);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel();
        startForeground(NOTIF_ID, build("Bypass Charging aktif"));
        if (!loop) {
            loop = true;
            h.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        loop = false;
        h.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void postNotif(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, build(text));
    }

    private Notification build(String text) {
        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_battery_tile)
                .setContentTitle("Bypass Charging")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Bypass Charging overlay", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Status Bypass Charging");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
