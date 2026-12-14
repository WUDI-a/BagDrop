package com.bagdrop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/** 前台服务：常驻后台监听，电脑拖进来的文件直接落相册。 */
public class SinkService extends Service implements HttpSink.Callback {

    public static volatile boolean running = false;
    public static volatile int count = 0;
    public static volatile String last = "";
    public static volatile String lastWhere = "";
    public static volatile String ip = "";
    public static volatile String problem = "";

    public interface Listener {
        void onUpdate();
    }

    public static volatile Listener listener;

    private static final String CH_FG = "bagdrop_fg";
    private static final String CH_RECV = "bagdrop_recv";
    private static final int ID_FG = 1001;
    private static final int ID_RECV = 1002;

    private HttpSink http;
    private UdpBeacon beacon;
    private final Handler main = new Handler(Looper.getMainLooper());

    public static void start(Context ctx) {
        Intent i = new Intent(ctx, SinkService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.stopService(new Intent(ctx, SinkService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        ensureForeground();

        if (http == null) {
            ip = NetUtil.localIp();
            http = new HttpSink(this, this);
            http.start();
            beacon = new UdpBeacon();
            beacon.start();
            running = true;
        }

        push();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (http != null) {
            http.stop();
            http = null;
        }
        if (beacon != null) {
            beacon.stop();
            beacon = null;
        }
        push();
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE);
        else stopForeground(true);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onSaved(String displayName, String location, long bytes) {
        count++;
        last = displayName;
        lastWhere = location;
        problem = "";

        notifyReceived(displayName, location);
        refreshForeground();
        push();
    }

    @Override
    public void onProblem(String message) {
        problem = message == null ? "" : message;
        push();
    }

    // ── 通知 ──────────────────────────────────────────────

    private void ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel fg = new NotificationChannel(CH_FG, "接收服务", NotificationManager.IMPORTANCE_LOW);
        fg.setShowBadge(false);
        fg.setSound(null, null);
        nm.createNotificationChannel(fg);

        NotificationChannel recv = new NotificationChannel(CH_RECV, "收到文件", NotificationManager.IMPORTANCE_DEFAULT);
        nm.createNotificationChannel(recv);
    }

    private void ensureForeground() {
        try {
            Notification n = buildForeground();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(ID_FG, n);
            }
        } catch (Throwable t) {
            problem = "后台服务启动失败：" + t.getMessage();
        }
    }

    private Notification buildForeground() {
        PendingIntent pi = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_FG)
                : new Notification.Builder(this);

        String text = count > 0
                ? "已存入 " + count + " 个文件 · 相册/BagDrop"
                : "电脑拖进来的文件会直接进相册";

        b.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("BagDrop 正在接收")
                .setContentText(text)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(pi);

        return b.build();
    }

    private void refreshForeground() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID_FG, buildForeground());
        } catch (Throwable ignored) {
        }
    }

    private void notifyReceived(String name, String where) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            PendingIntent pi = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CH_RECV)
                    : new Notification.Builder(this);

            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("已存入相册")
                    .setContentText(name + " → " + where)
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            nm.notify(ID_RECV + (count % 64), b.build());
        } catch (Throwable ignored) {
        }
    }

    private void push() {
        main.post(new Runnable() {
            @Override
            public void run() {
                Listener l = listener;
                if (l != null) l.onUpdate();
            }
        });
    }
}
