package de.hsan.kameratest;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Läuft im Hintergrund. Sobald eine andere App (z. B. die 360-App beim Rückwärtsgang)
 * die Rückfahrkamera belegt, holt der Dienst unsere App nach vorne. Weil die vordere App
 * unter Android Vorrang hat, übernimmt sie dann die Kamera.
 */
public class ReverseWatchService extends Service {

    private static final String CHANNEL = "rueckcam_watch";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private CameraManager cm;
    private long lastLaunch;

    private final CameraManager.AvailabilityCallback callback = new CameraManager.AvailabilityCallback() {
        @Override
        public void onCameraUnavailable(String cameraId) {
            SharedPreferences p = getSharedPreferences("rueckcam", MODE_PRIVATE);
            if (!p.getBoolean("autoOpen", true)) return;
            String target = p.getString("cam", "auto");
            if ("auto".equals(target)) target = p.getString("lastCam", "0");
            if (!cameraId.equals(target)) return;
            if (MainActivity.foreground) return;
            long now = SystemClock.elapsedRealtime();
            if (now - MainActivity.lastPauseAt < 2500) return;   // wir haben sie gerade selbst freigegeben
            if (now - lastLaunch < 4000) return;
            lastLaunch = now;
            handler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (MainActivity.foreground) return;
                    Intent i = new Intent(ReverseWatchService.this, MainActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    i.putExtra("fromReverse", true);
                    try { startActivity(i); } catch (Throwable ignored) { }
                }
            }, 250);
        }
    };

    public static void start(Context c) {
        Intent i = new Intent(c, ReverseWatchService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
        } catch (Throwable ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Notification.Builder nb;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Rückfahrkamera-Wächter",
                    NotificationManager.IMPORTANCE_MIN));
            nb = new Notification.Builder(this, CHANNEL);
        } else {
            nb = new Notification.Builder(this);
        }
        Notification n = nb.setContentTitle("Rückfahrkamera bereit")
                .setContentText("Öffnet sich beim Rückwärtsgang")
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .build();
        startForeground(1, n);

        cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try { cm.registerAvailabilityCallback(callback, handler); } catch (Throwable ignored) { }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        try { cm.unregisterAvailabilityCallback(callback); } catch (Throwable ignored) { }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
