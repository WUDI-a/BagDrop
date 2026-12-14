package com.bagdrop;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/** 把收到的字节流直接写进系统相册（截图/相册 App 里立刻能看到）。 */
public final class MediaSaver {

    private MediaSaver() {
    }

    public static String[] save(Context ctx, InputStream in, long length, String rawName, String kind)
            throws IOException {
        boolean video = "video".equals(kind);
        String name = sanitize(rawName, video);
        String mime = mimeFor(name, video);

        if (Build.VERSION.SDK_INT >= 29) return saveModern(ctx, in, length, name, mime, video);
        return saveLegacy(ctx, in, length, name, mime, video);
    }

    private static String[] saveModern(Context ctx, InputStream in, long length, String name, String mime,
                                       boolean video) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        Uri collection = video
                ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);

        String folder = video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES;
        String relative = folder + "/BagDrop";

        ContentValues pending = new ContentValues();
        pending.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        pending.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        pending.put(MediaStore.MediaColumns.RELATIVE_PATH, relative);
        pending.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri uri = cr.insert(collection, pending);
        if (uri == null) throw new IOException("相册拒绝写入（检查存储是否已满）");

        OutputStream out = cr.openOutputStream(uri);
        if (out == null) {
            cr.delete(uri, null, null);
            throw new IOException("打不开相册输出流");
        }

        try {
            copy(in, out, length);
        } catch (IOException e) {
            cr.delete(uri, null, null);
            throw e;
        } finally {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }

        ContentValues done = new ContentValues();
        done.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, done, null, null);

        return new String[]{name, relative};
    }

    private static String[] saveLegacy(Context ctx, InputStream in, long length, String name, String mime,
                                       boolean video) throws IOException {
        File base = Environment.getExternalStoragePublicDirectory(
                video ? Environment.DIRECTORY_MOVIES : Environment.DIRECTORY_PICTURES);
        File dir = new File(base, "BagDrop");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建目录 " + dir.getAbsolutePath());

        File target = unique(dir, name);
        FileOutputStream out = new FileOutputStream(target);
        try {
            copy(in, out, length);
        } finally {
            try {
                out.close();
            } catch (IOException ignored) {
            }
        }

        MediaScannerConnection.scanFile(ctx, new String[]{target.getAbsolutePath()}, new String[]{mime}, null);
        return new String[]{target.getName(), dir.getAbsolutePath()};
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long left = length;
        while (left > 0) {
            int want = (int) Math.min(buffer.length, left);
            int n = in.read(buffer, 0, want);
            if (n <= 0) throw new IOException("连接中断，文件没传完");
            out.write(buffer, 0, n);
            left -= n;
        }
        out.flush();
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        if (!f.exists()) return f;

        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 5000; i++) {
            File candidate = new File(dir, stem + "_" + i + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, System.currentTimeMillis() + "_" + name);
    }

    private static String sanitize(String raw, boolean video) {
        String fallback = video ? "video_" + System.currentTimeMillis() + ".mp4"
                : "image_" + System.currentTimeMillis() + ".jpg";
        if (raw == null) return fallback;

        String name = raw.replace('\\', '_').replace('/', '_').replace(":", "_")
                .replace("*", "_").replace("?", "_").replace("\"", "_")
                .replace("<", "_").replace(">", "_").replace("|", "_").trim();

        if (name.length() == 0) return fallback;

        if (name.lastIndexOf('.') <= 0) {
            name = name + (video ? ".mp4" : ".jpg");
        }

        if (name.length() > 96) {
            int dot = name.lastIndexOf('.');
            String stem = name.substring(0, dot);
            String ext = name.substring(dot);
            name = stem.substring(0, Math.max(1, 88 - ext.length())) + ext;
        }
        return name;
    }

    private static String mimeFor(String name, boolean video) {
        int dot = name.lastIndexOf('.');
        String ext = dot >= 0 ? name.substring(dot + 1).toLowerCase() : "";
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (mime != null && mime.contains("/")) return mime;
        return video ? "video/mp4" : "image/jpeg";
    }
}
