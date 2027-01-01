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
                String paused = Su.get("paused", "0");
                if (!"1".equals(paused)) {
                    stopSelf();
                    return;
                }
                String bat = Su.get("available", "0").equals("1") ? readBatteryLine() : "Jeda aktif";
                postNotif(bat);
                h.postDelayed(tick, INTERVAL_MS);
            }).start();
        }
    };

    public static void sync(Context ctx) {
        new Thread(() -> {
            boolean paused = Su.isPaused();
            boolean overlayOn = "1".equals(Su.run("cat /data/adb/modules/charge_pause/state/overlay_enabled 2>/dev/null").out.trim());
            Intent i = new Intent(ctx, BatteryOverlayService.class);
            if (paused && overlayOn) {
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
                else ctx.startService(i);
            } else {
                ctx.stopService(i);
            }
        }).start();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel();
        startForeground(NOTIF_ID, build("Jeda isi daya aktif"));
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

    private String readBatteryLine() {
        Su.Result r = Su.run("sh /data/adb/modules/charge_pause/scripts/control.sh state; "
                + "cat /sys/class/power_supply/battery/capacity 2>/dev/null; "
                + "cat /sys/class/power_supply/battery/current_now 2>/dev/null");
        String cap = "?";
        String ma = "";
        String[] lines = r.out.split("\n");
        // best-effort: last 2 lines are capacity/current when state is short
        for (String line : lines) {
            line = line.trim();
            if (line.matches("-?\\d+") && cap.equals("?")) cap = line;
            else if (line.matches("-?\\d+") && !cap.equals("?")) ma = line;
        }
        if (!ma.isEmpty()) {
            try {
                long v = Long.parseLong(ma);
                long mA = Math.abs(v) > 10000 ? v / 1000 : v;
                return "Baterai " + cap + "% • " + mA + " mA (dijeda)";
            } catch (Exception ignored) {}
        }
        return "Baterai " + cap + "% (dijeda)";
    }

    private void postNotif(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, build(text));
    }

    private Notification build(String text) {
        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_battery_tile)
                .setContentTitle("Jeda Isi Daya")
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH, "Jeda Isi Daya overlay", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Status jeda isi daya");
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }
}
