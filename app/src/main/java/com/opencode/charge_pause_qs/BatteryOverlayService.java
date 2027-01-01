package com.opencode.charge_pause_qs;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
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

import java.util.ArrayList;
import java.util.List;

/** Overlay mengambang (grafik arus baterai + suhu + arus) yang dikendalikan checkbox "overlay" di WebUI modul. */
public class BatteryOverlayService extends Service {
    private static final String CH = "charge_pause_overlay";
    private static final int NOTIF_ID = 4401;
    private static final long INTERVAL_MS = 2000L;
    private static final String PREF = "charge_pause_qs_prefs";
    private static final int GRAPH_MAX = 60;

    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View overlayView;
    private WindowManager.LayoutParams params;
    private TextView titleText;
    private TextView currentText;
    private TextView tempText;
    private TextView subText;
    private CurrentGraph graph;
    private boolean loop = false;
    private boolean showingPermNotif = false;
    private boolean graphLoaded = false;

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
        if (overlayView == null) return;

        String mA = s.batMa();
        String sign = mA.startsWith("-") ? "" : "+";
        titleText.setText("Bypass Charging  •  " + (s.paused() ? "ON" : "OFF"));
        titleText.setTextColor(s.paused() ? Color.parseColor("#FF8C66") : Color.parseColor("#9BE7A0"));
        currentText.setText("Arus " + sign + mA + " mA");
        tempText.setText("Suhu " + s.tempC() + "°C");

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
        subText.setText(s.capacity() + "%" + (s.flag("ext_online") && !srcText.isEmpty() ? "  •  " + srcText : ""));

        try { graph.push(Float.parseFloat(mA)); } catch (NumberFormatException ignored) {}
        if (!graphLoaded && !s.history.isEmpty()) {
            graph.load(s.history);
            graphLoaded = true;
        }
    }

    private boolean canDraw() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    @SuppressWarnings("deprecation")
    private void addOverlay() {
        if (wm == null || overlayView != null) return;

        int pad = dp(10);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#D91A1C20"));
        bg.setCornerRadius(dp(12));
        bg.setStroke(1, Color.parseColor("#55FFFFFF"));
        box.setBackground(bg);

        titleText = new TextView(this);
        titleText.setTextSize(11);
        titleText.setTypeface(null, android.graphics.Typeface.BOLD);
        titleText.setTextColor(Color.parseColor("#FF8C66"));
        titleText.setPadding(0, 0, dp(18), 0);
        box.addView(titleText);

        LinearLayout metrics = new LinearLayout(this);
        metrics.setOrientation(LinearLayout.HORIZONTAL);
        metrics.setGravity(Gravity.CENTER_VERTICAL);

        currentText = new TextView(this);
        currentText.setTextSize(15);
        currentText.setTypeface(null, android.graphics.Typeface.BOLD);
        currentText.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        metrics.addView(currentText, cl);

        tempText = new TextView(this);
        tempText.setTextSize(12);
        tempText.setTextColor(Color.parseColor("#FFCC99"));
        metrics.addView(tempText);
        box.addView(metrics);

        graph = new CurrentGraph(this);
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        gl.topMargin = dp(6);
        box.addView(graph, gl);

        subText = new TextView(this);
        subText.setTextSize(10);
        subText.setTextColor(Color.parseColor("#BBBBBB"));
        subText.setPadding(0, dp(3), 0, 0);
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
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(dp(168), FrameLayout.LayoutParams.WRAP_CONTENT);
        root.addView(box, bp);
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
                    Su.State now = Su.readState();
                    boolean wantPause = !now.paused();
                    if (currentText != null) currentText.setText("Mengubah...");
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
            graph = null;
            graphLoaded = false;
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

    /** Grafik arus baterai (mA) saja; + = baterai menyuap, - = sedang mengisi. */
    private static final class CurrentGraph extends View {
        private final List<Float> data = new ArrayList<>();
        private final Paint zeroPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint posPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint negPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CurrentGraph(Context ctx) {
            super(ctx);
            zeroPaint.setColor(Color.parseColor("#55AAAAAA"));
            zeroPaint.setStrokeWidth(1f);
            posPaint.setColor(Color.parseColor("#FF8C66"));
            posPaint.setStrokeWidth(2.2f);
            posPaint.setStyle(Paint.Style.STROKE);
            negPaint.setColor(Color.parseColor("#7BE495"));
            negPaint.setStrokeWidth(2.2f);
            negPaint.setStyle(Paint.Style.STROKE);
            labelPaint.setColor(Color.parseColor("#99AAAAAA"));
            labelPaint.setTextSize(ctx.getResources().getDisplayMetrics().density * 9f);
        }

        void push(float v) {
            data.add(v);
            while (data.size() > GRAPH_MAX) data.remove(0);
            invalidate();
        }

        void load(List<Float> values) {
            data.clear();
            for (float v : values) data.add(v);
            while (data.size() > GRAPH_MAX) data.remove(0);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float pad = 4f;
            float min = 0f, max = 0f;
            for (float v : data) {
                if (v < min) min = v;
                if (v > max) max = v;
            }
            if (max - min < 100f) {
                float mid = (max + min) / 2f;
                min = mid - 50f;
                max = mid + 50f;
            }
            float span = max - min;
            float usableH = h - 2 * pad;
            float usableW = w - 2 * pad;
            float y0 = pad + (max / span) * usableH;

            c.drawLine(0, y0, w, y0, zeroPaint);
            if (data.size() < 2) return;

            float stepX = usableW / (data.size() - 1);
            for (int i = 1; i < data.size(); i++) {
                float x1 = pad + (i - 1) * stepX;
                float x2 = pad + i * stepX;
                float y1 = pad + ((max - data.get(i - 1)) / span) * usableH;
                float y2 = pad + ((max - data.get(i)) / span) * usableH;
                c.drawLine(x1, y1, x2, y2, data.get(i) >= 0 ? posPaint : negPaint);
            }
            float lastY = pad + ((max - data.get(data.size() - 1)) / span) * usableH;
            c.drawCircle(pad + usableW, lastY, 2.6f, data.get(data.size() - 1) >= 0 ? posPaint : negPaint);
            c.drawText(String.valueOf(Math.round(max)), 2, pad + 9, labelPaint);
            c.drawText(String.valueOf(Math.round(min)), 2, h - 2, labelPaint);
        }
    }
}
