package com.bagdrop;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 手机 → 电脑：UDP 广播找到电脑，TCP 把文件原始字节 POST 过去。
 * 电脑是热点里的 DHCP 客户端、IP 不固定，所以每次先问一句「你在哪」。
 */
public final class PcClient {

    public static final int BEACON_PORT = 8851;
    private static final String FIND_MAGIC = "BAGDROP_FIND_PC_V1";
    private static final String HERE_MAGIC = "BAGDROP_PC_HERE_V1";

    private PcClient() {
    }

    public interface Progress {
        void onProgress(int percent);
    }

    public static final class Pc {
        public final String host;
        public final int port;
        public final String name;

        Pc(String host, int port, String name) {
            this.host = host;
            this.port = port;
            this.name = name;
        }
    }

    /** 广播找电脑；找不到返回 null。 */
    public static Pc discover(int timeoutMs) {
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            socket.setSoTimeout(600);

            byte[] magic = FIND_MAGIC.getBytes("UTF-8");
            List<InetAddress> targets = broadcastAddrs();
            for (InetAddress addr : targets) {
                try {
                    socket.send(new DatagramPacket(magic, magic.length, addr, BEACON_PORT));
                } catch (Exception ignored) {
                }
            }

            long deadline = System.currentTimeMillis() + timeoutMs;
            byte[] buffer = new byte[256];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (Exception e) {
                    continue; // 单次超时继续等
                }

                String text = new String(packet.getData(), 0, packet.getLength(), "UTF-8");
                if (!text.startsWith(HERE_MAGIC)) continue;

                String[] parts = text.split(" ", 3);
                int port = 8850;
                if (parts.length > 1) {
                    try {
                        port = Integer.parseInt(parts[1].trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
                String name = parts.length > 2 ? parts[2].trim() : "电脑";
                return new Pc(packet.getAddress().getHostAddress(), port, name);
            }
        } catch (Exception ignored) {
        } finally {
            if (socket != null) socket.close();
        }
        return null;
    }

    /** 用 /ping 确认电脑还活着。 */
    public static boolean ping(String host, int port) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), 1200);
            socket.setSoTimeout(1500);
            OutputStream out = socket.getOutputStream();
            out.write(("GET /ping HTTP/1.1\r\nHost: " + host + ":" + port
                    + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
            out.flush();

            byte[] buf = new byte[512];
            int n = socket.getInputStream().read(buf);
            if (n <= 0) return false;
            String head = new String(buf, 0, n, "UTF-8");
            return head.startsWith("HTTP/1.1 200") || head.startsWith("HTTP/1.0 200");
        } catch (Exception e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** 上传一个 Uri 指向的文件，返回电脑回的 JSON（含落盘路径）。 */
    public static String upload(Context ctx, Pc pc, Uri uri, String name, String kind, Progress cb)
            throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        long size = querySize(ctx, uri);

        File temp = null;
        InputStream in;
        if (size > 0) {
            in = cr.openInputStream(uri);
            if (in == null) throw new IOException("打不开这个文件");
        } else {
            temp = bufferToCache(ctx, uri);
            size = temp.length();
            in = new FileInputStream(temp);
        }

        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(pc.host, pc.port), 5000);
            socket.setSoTimeout(60000);

            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 65536);
            String path = "/upload?name=" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                    + "&kind=" + kind;
            String head = "POST " + path + " HTTP/1.1\r\n"
                    + "Host: " + pc.host + ":" + pc.port + "\r\n"
                    + "Content-Type: application/octet-stream\r\n"
                    + "Content-Length: " + size + "\r\n"
                    + "Connection: close\r\n\r\n";
            out.write(head.getBytes("UTF-8"));

            byte[] buffer = new byte[65536];
            long sent = 0;
            int lastPercent = -1;
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
                sent += n;
                int percent = (int) (sent * 100 / Math.max(1, size));
                if (percent != lastPercent) {
                    lastPercent = percent;
                    if (cb != null) cb.onProgress(percent);
                }
            }
            out.flush();

            ByteArrayOutputStream resp = new ByteArrayOutputStream();
            InputStream rs = socket.getInputStream();
            byte[] rb = new byte[1024];
            int rn;
            while ((rn = rs.read(rb)) > 0) {
                resp.write(rb, 0, rn);
                if (resp.size() > 16384) break;
            }

            String text = resp.toString("UTF-8");
            if (!text.startsWith("HTTP/1.1 200") && !text.startsWith("HTTP/1.0 200")) {
                int nl = text.indexOf("\r\n");
                throw new IOException(nl > 0 ? text.substring(0, nl) : "电脑返回异常");
            }
            return text;
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            if (temp != null) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        }
    }

    // ── 辅助 ─────────────────────────────────────────────

    public static String displayName(Context ctx, Uri uri) {
        String name = null;
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && !cursor.isNull(idx)) name = cursor.getString(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }

        if (name == null || name.length() == 0) {
            String seg = uri.getLastPathSegment();
            name = seg == null ? "file_" + System.currentTimeMillis() : seg;
        }
        return name;
    }

    public static String kindOf(Context ctx, Uri uri, String name) {
        String mime = null;
        try {
            mime = ctx.getContentResolver().getType(uri);
        } catch (Exception ignored) {
        }
        if (mime != null) {
            if (mime.startsWith("video/")) return "video";
            if (mime.startsWith("audio/")) return "audio";
            if (mime.startsWith("image/")) return "image";
        }

        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase() : "";
        String guess = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (guess != null) {
            if (guess.startsWith("video/")) return "video";
            if (guess.startsWith("audio/")) return "audio";
            if (guess.startsWith("image/")) return "image";
        }
        return "image";
    }

    private static long querySize(Context ctx, Uri uri) {
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (idx >= 0 && !cursor.isNull(idx)) return cursor.getLong(idx);
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        return -1;
    }

    private static File bufferToCache(Context ctx, Uri uri) throws IOException {
        File temp = new File(ctx.getCacheDir(), "up_" + System.currentTimeMillis());
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("打不开这个文件");
        FileOutputStream out = new FileOutputStream(temp);
        try {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
        } finally {
            try {
                out.close();
            } catch (IOException ignored) {
            }
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
        return temp;
    }

    private static List<InetAddress> broadcastAddrs() {
        List<InetAddress> list = new ArrayList<InetAddress>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress addr = ia.getBroadcast();
                    if (addr instanceof Inet4Address) list.add(addr);
                }
            }
        } catch (Exception ignored) {
        }

        try {
            list.add(InetAddress.getByName("255.255.255.255"));
        } catch (Exception ignored) {
        }
        return list;
    }
}
