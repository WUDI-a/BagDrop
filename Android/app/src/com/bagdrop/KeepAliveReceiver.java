package com.bagdrop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * 定时看门狗。Android 12+ 不允许后台直接拉前台服务，
 * 这种情况下弹一条「点我恢复」，点开 APP 会自动重启服务。
 */
public class KeepAliveReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.bagdrop.KEEP_ALIVE";
    private static final String CH = "bagdrop_keep";
    private static final int ID = 1010;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Prefs.alwaysOn(context) || !Prefs.sinkOn(context)) return;
        if (SinkService.running) return;

        try {
            SinkService.start(context);
        } catch (Throwable t) {
            nudge(context);
        }
    }

    private void nudge(Context ctx) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;

            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(CH, "后台恢复提醒",
                        NotificationManager.IMPORTANCE_HIGH);
                nm.createNotificationChannel(ch);
            }

            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
            PendingIntent pi = PendingIntent.getActivity(ctx, 0,
                    new Intent(ctx, MainActivity.class), flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, CH)
                    : new Notification.Builder(ctx);

            b.setSmallIcon(android.R.drawable.stat_notify_sync)
                    .setContentTitle("BagDrop 接收被系统停了")
                    .setContentText("点这里恢复（后台常开已开启）")
                    .setAutoCancel(true)
                    .setContentIntent(pi);

            nm.notify(ID, b.build());
        } catch (Throwable ignored) {
        }
    }
}
