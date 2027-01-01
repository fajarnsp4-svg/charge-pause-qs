package com.opencode.charge_pause_qs;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.app.NotificationCompat;

/** Overlay mengambang + foreground notification, dikendalikan checkbox "overlay" di WebUI modul. */
public class BatteryOverlayService extends Service {
    private static final String CH = "charge_pause_overlay";
    private static final int NOTIF_ID = 4401;
    private static final long INTERVAL_MS = 2000L;
    private static final String PREF = "charge_pause_qs_prefs";

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View overlayView;
    private WindowManager.LayoutParams params;
    private TextView titleText;
    private TextView mainText;
    private TextView subText;
    private boolean loop = false;
    private boolean showingPermNotif = false;

    private float downX, downY;
    private float paramX, paramY;
    private boolean dragging = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!loop) return;
            new Thread(() -> {
                Su.State s = Su.readSnapshotLog();
                h.post(() -> {
                    if (!loop) return;
                    if (!s.paused() || !s.overlay()) {
                        stopSelf();
                        return;
                    }
                    render(s);
                    h.postDelayed(tick, INTERVAL_MS);
                });
            }).start();
        }
    };

    public static void sync(Context ctx) {
        new Thread(() -> {
            Su.State s = Su.readState();
            sync(ctx, s.paused(), s.overlay());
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
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureChannel();
        startForeground(NOTIF_ID, build("Overlay aktif"));
        showingPermNotif = false;
        if (!loop) {
            loop = true;
            h.removeCallbacks(tick);
            h.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        loop = false;
        h.removeCallbacksAndMessages(null);
        removeOverlay();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    private void render(Su.State s) {
        if (!canDraw()) {
            showPermissionNotification();
            return;
        }
        if (overlayView == null) addOverlay();

        String mA = s.batMa();
        String sign = mA.startsWith("-") ? "" : "+";
        titleText.setText("Bypass Charging  •  " + (s.paused() ? "ON" : "OFF"));
        titleText.setTextColor(s.paused() ? Color.parseColor("#FF8C66") : Color.parseColor("#9BE7A0"));
        mainText.setText(s.capacity() + "%   " + sign + mA + " mA");

        String src = s.get("ext_label", "");
        String v = s.get("ext_v_mv", "");
        String i = s.get("ext_i_ma", "");
        String srcText = src.isEmpty() ? "" : src;
        if (!v.isEmpty()) {
            try { srcText += (srcText.isEmpty() ? "" : " ") + String.format(java.util.Locale.US, "%.2fV", Double.parseDouble(v) / 1000.0); }
            catch (NumberFormatException ignored) {}
        }
        if (!i.isEmpty()) {
            try { srcText += (srcText.isEmpty() ? "" : " • ") + String.format(java.util.Locale.US, "%.0fmA", Double.parseDouble(i)); }
            catch (NumberFormatException ignored) {}
        }
        String temp = s.tempC().equals("?") ? "" : " • " + s.tempC() + "°C";
        subText.setText(srcText + temp);
    }

    private boolean canDraw() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    @SuppressLint("InflateParams")
    private void addOverlay() {
        if (wm == null || overlayView != null) return;

        int pad = dp(12);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D91A1C20"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(1, Color.parseColor("#55FFFFFF"));
        box.setBackground(bg);

        titleText = new TextView(this);
        titleText.setTextSize(12);
        titleText.setTypeface(null, android.graphics.Typeface.BOLD);
        titleText.setTextColor(Color.parseColor("#FF8C66"));
        box.addView(titleText);

        mainText = new TextView(this);
        mainText.setTextSize(18);
        mainText.setTypeface(null, android.graphics.Typeface.BOLD);
        mainText.setTextColor(Color.WHITE);
        mainText.setPadding(0, dp(2), 0, 0);
        box.addView(mainText);

        subText = new TextView(this);
        subText.setTextSize(11);
        subText.setTextColor(Color.parseColor("#CCCCCC"));
        box.addView(subText);

        TextView close = new TextView(this);
        close.setText("×");
        close.setTextSize(18);
        close.setTextColor(Color.parseColor("#BBFFFFFF"));
        close.setPadding(dp(8), dp(2), dp(2), dp(2));
        close.setOnClickListener(v -> {
            Su.setOverlayFlag(false);
            stopSelf();
        });

        FrameLayout root = new FrameLayout(this);
        root.addView(box);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        root.addView(close, cp);

        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        android.content.SharedPreferences prefs = getSharedPreferences(PREF, MODE_PRIVATE);
        params.x = prefs.getInt("x", dp(16));
        params.y = prefs.getInt("y", dp(180));

        root.setOnTouchListener(this::onOverlayTouch);
        try {
            wm.addView(root, params);
            overlayView = root;
        } catch (Exception e) {
            showPermissionNotification();
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private boolean onOverlayTouch(View v, MotionEvent e) {
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getRawX();
                downY = e.getRawY();
                paramX = params.x;
                paramY = params.y;
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downX;
                float dy = e.getRawY() - downY;
                if (!dragging && (Math.abs(dx) > 8 || Math.abs(dy) > 8)) dragging = true;
                if (dragging && overlayView != null) {
                    params.x = (int) (paramX + dx);
                    params.y = (int) (paramY + dy);
                    try { wm.updateViewLayout(overlayView, params); } catch (Exception ignored) {}
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (!dragging) {
                    // Ketuk overlay = toggle bypass, respons instan.
                    Su.State now = Su.readState();
                    boolean wantPause = !now.paused();
                    if (mainText != null) {
                        mainText.setText(wantPause ? "Mengaktifkan..." : "Menonaktifkan...");
                    }
                    h.postDelayed(tick, 50);
                    new Thread(() -> {
                        Su.State s = Su.toggleAndRead(wantPause);
                        h.post(() -> {
                            if (loop) render(s);
                            BatteryOverlayService.sync(BatteryOverlayService.this, s.paused(), s.overlay());
                        });
                    }).start();
                } else if (overlayView != null) {
                    getSharedPreferences(PREF, MODE_PRIVATE).edit()
                            .putInt("x", params.x).putInt("y", params.y).apply();
                }
                return true;
            default:
                return false;
        }
    }

    private void removeOverlay() {
        if (wm != null && overlayView != null) {
            try { wm.removeView(overlayView); } catch (Exception ignored) {}
            overlayView = null;
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void showPermissionNotification() {
        if (showingPermNotif) return;
        showingPermNotif = true;
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i, flags);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_battery_tile)
                .setContentTitle("Bypass Charging")
                .setContentText("Izinkan \"Tampilkan di atas aplikasi lain\" untuk overlay")
                .setContentIntent(pi)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build());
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
