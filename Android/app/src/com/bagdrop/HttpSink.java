package com.bagdrop;

import android.content.Context;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 极简 HTTP 服务：只认 /ping、/、/upload。
 * /upload?name=xx&kind=image 的 body 就是文件原始字节，直接落进相册。
 */
public final class HttpSink implements Runnable {

    public static final int PORT = 8848;

    public interface Callback {
        void onSaved(String displayName, String location, long bytes);

        void onProblem(String message);
    }

    private final Context app;
    private final Callback cb;
    private ServerSocket server;
    private volatile boolean running;

    public HttpSink(Context ctx, Callback cb) {
        this.app = ctx.getApplicationContext();
        this.cb = cb;
    }

    public boolean start() {
        try {
            server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(PORT));
            running = true;
            Thread t = new Thread(this, "bagdrop-http");
            t.setDaemon(true);
            t.start();
            return true;
        } catch (IOException e) {
            cb.onProblem("端口 " + PORT + " 被占用，接收服务没启动");
            return false;
        }
    }

    public void stop() {
        running = false;
        ServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    @Override
    public void run() {
        while (running) {
            try {
                ServerSocket ss = server;
                if (ss == null) break;
                final Socket client = ss.accept();
                client.setSoTimeout(20000);
                Thread worker = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        handle(client);
                    }
                }, "bagdrop-req");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException e) {
                if (running) cb.onProblem("连接中断：" + e.getMessage());
            }
        }
    }

    private void handle(Socket client) {
        try {
            InputStream in = client.getInputStream();
            String requestLine = readLine(in);
            if (requestLine == null) return;

            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "";
            String target = parts.length > 1 ? parts[1] : "/";

            long contentLength = -1;
            String header;
            while ((header = readLine(in)) != null && header.length() > 0) {
                int idx = header.indexOf(':');
                if (idx <= 0) continue;
                String key = header.substring(0, idx).trim().toLowerCase(Locale.US);
                if ("content-length".equals(key)) {
                    try {
                        contentLength = Long.parseLong(header.substring(idx + 1).trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            String path = target;
            Map<String, String> query = new HashMap<String, String>();
            int qm = target.indexOf('?');
            if (qm >= 0) {
                path = target.substring(0, qm);
                parseQuery(target.substring(qm + 1), query);
            }

            if ("/ping".equals(path)) {
                String json = "{\"ok\":true,\"app\":\"bagdrop\",\"name\":\"" + escape(Build.MODEL)
                        + "\",\"port\":" + PORT + ",\"ver\":1}";
                respond(client, 200, "application/json; charset=utf-8", json.getBytes("UTF-8"));
                return;
            }

            if ("/".equals(path) || "/index.html".equals(path)) {
                String html = "<!doctype html><meta name=viewport content='width=device-width'>"
                        + "<body style='background:#0B0E13;color:#E6EBF2;font-family:sans-serif;padding:28px'>"
                        + "<h3>BagDrop 正在运行</h3><p>把图片/视频拖进电脑上的悬浮窗就会出现在相册里。</p>"
                        + "<p style='color:#8B96A6'>" + escape(Build.MODEL) + " · 端口 " + PORT + "</p></body>";
                respond(client, 200, "text/html; charset=utf-8", html.getBytes("UTF-8"));
                return;
            }

            if ("/upload".equals(path) && "POST".equals(method)) {
                if (contentLength < 0) {
                    respond(client, 411, "text/plain; charset=utf-8", "missing content-length".getBytes("UTF-8"));
                    return;
                }

                String name = query.get("name");
                String kind = query.get("kind");
                if (kind == null) kind = "image";
                if (!"video".equals(kind)) kind = "image";

                String[] saved = MediaSaver.save(app, in, contentLength, name, kind);
                String body = "{\"ok\":true,\"name\":\"" + escape(saved[0]) + "\",\"where\":\""
                        + escape(saved[1]) + "\"}";
                respond(client, 200, "application/json; charset=utf-8", body.getBytes("UTF-8"));
                cb.onSaved(saved[0], saved[1], contentLength);
                return;
            }

            respond(client, 404, "text/plain; charset=utf-8", "not found".getBytes("UTF-8"));
        } catch (Exception e) {
            cb.onProblem(String.valueOf(e.getMessage()));
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void respond(Socket client, int code, String type, byte[] body) throws IOException {
        String reason = code == 200 ? "OK" : code == 411 ? "Length Required" : code == 404 ? "Not Found" : "Error";
        OutputStream out = client.getOutputStream();
        String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') buf.write(c);
            if (buf.size() > 8192) break;
        }
        if (c == -1 && buf.size() == 0) return null;
        return new String(buf.toByteArray(), "UTF-8");
    }

    private static void parseQuery(String raw, Map<String, String> into) {
        for (String pair : raw.split("&")) {
            if (pair.length() == 0) continue;
            int eq = pair.indexOf('=');
            try {
                String k = eq > 0 ? URLDecoder.decode(pair.substring(0, eq), "UTF-8") : pair;
                String v = eq > 0 ? URLDecoder.decode(pair.substring(eq + 1), "UTF-8") : "";
                into.put(k, v);
            } catch (UnsupportedEncodingException ignored) {
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }
}
