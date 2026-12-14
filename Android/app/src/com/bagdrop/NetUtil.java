package com.bagdrop;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.List;

public final class NetUtil {

    private NetUtil() {
    }

    /** 手机在热点/局域网里的地址（电脑要连的那个）。 */
    public static String localIp() {
        try {
            List<NetworkInterface> all = Collections.list(NetworkInterface.getNetworkInterfaces());
            for (NetworkInterface ni : all) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress ia : Collections.list(ni.getInetAddresses())) {
                    if (!(ia instanceof Inet4Address) || ia.isLoopbackAddress()) continue;
                    String host = ia.getHostAddress();
                    if (host == null) continue;
                    if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                        return host;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }
}
