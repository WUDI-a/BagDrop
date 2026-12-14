package com.bagdrop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机自启，热点一开就能收。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }

        if (Prefs.alwaysOn(context)) KeepAlive.schedule(context);
        if (!Prefs.sinkOn(context)) return;

        try {
            SinkService.start(context);
        } catch (Throwable ignored) {
            // Android 15 起开机启动 dataSync 服务受限，用户手动打开 APP 即可
        }
    }
}
