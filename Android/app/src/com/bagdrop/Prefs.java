package com.bagdrop;

import android.content.Context;
import android.content.SharedPreferences;

/** 记一点状态，重启/开机后能恢复。 */
public final class Prefs {

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("bagdrop", Context.MODE_PRIVATE);
    }

    /** 接收服务是否该开着（用户意图，不是运行时状态）。 */
    public static boolean sinkOn(Context c) {
        return sp(c).getBoolean("sink_on", true);
    }

    public static void setSinkOn(Context c, boolean on) {
        sp(c).edit().putBoolean("sink_on", on).apply();
    }

    /** 后台常开：开机自启 + 定时看门狗 + 忽略电池优化。 */
    public static boolean alwaysOn(Context c) {
        return sp(c).getBoolean("always_on", false);
    }

    public static void setAlwaysOn(Context c, boolean on) {
        sp(c).edit().putBoolean("always_on", on).apply();
    }

    public static String pcHost(Context c) {
        return sp(c).getString("pc_host", "");
    }

    public static int pcPort(Context c) {
        return sp(c).getInt("pc_port", 8850);
    }

    public static void setPc(Context c, String host, int port, String name) {
        sp(c).edit()
                .putString("pc_host", host)
                .putInt("pc_port", port)
                .putString("pc_name", name)
                .apply();
    }

    public static String pcName(Context c) {
        return sp(c).getString("pc_name", "电脑");
    }
}
