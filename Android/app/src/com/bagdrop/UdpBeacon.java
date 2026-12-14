package com.bagdrop;

import android.os.Build;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;

/** 应答电脑的 UDP 广播，让电脑不用手填 IP。 */
public final class UdpBeacon implements Runnable {

    public static final int PORT = 8849;
    private static final String MAGIC = "BAGDROP_DISCOVER_V1";

    private volatile boolean running;
    private DatagramSocket socket;
    private Thread thread;

    public void start() {
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(PORT));
            running = true;
            thread = new Thread(this, "bagdrop-udp");
            thread.setDaemon(true);
            thread.start();
        } catch (Exception ignored) {
            // 广播端口被占也不影响 HTTP 接收
        }
    }

    public void stop() {
        running = false;
        DatagramSocket s = socket;
        socket = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void run() {
        byte[] buffer = new byte[512];
        while (running) {
            try {
                DatagramSocket s = socket;
                if (s == null) break;

                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                s.receive(packet);

                String text = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                if (!text.startsWith(MAGIC)) continue;

                String reply = "BAGDROP_HERE_V1 " + HttpSink.PORT + " " + Build.MODEL;
                byte[] out = reply.getBytes("UTF-8");
                s.send(new DatagramPacket(out, out.length, packet.getAddress(), packet.getPort()));
            } catch (Exception e) {
                if (!running) break;
            }
        }
    }
}
