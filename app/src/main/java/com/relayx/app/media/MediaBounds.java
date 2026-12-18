package com.relayx.app.media;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/** No directory or file name from a provider/remote peer is used as a path component. */
final class MediaBounds {
    static final long MAX_FILE = 64L * 1024 * 1024;
    static final long MAX_STAGING = 256L * 1024 * 1024;
    static final long MAX_PHOTO = 10_000_000L;
    static final int MAX_EDGE = 1600;
    interface Tick { void progress(long copied) throws IOException; }

    static String account(String id) {
        if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException("Invalid account.");
        return id;
    }
    static boolean inside(File root, File file) throws IOException {
        return file.getCanonicalPath().startsWith(root.getCanonicalPath() + File.separator);
    }
    static boolean readable(File root, File file) throws IOException {
        if (!file.isFile() || !inside(root, file)) return false;
        File base = root.getCanonicalFile(), target = file.getCanonicalFile();
        File media = new File(base, "media"), outbox = new File(base, "outbox");
        if (media.equals(media.getCanonicalFile()) && inside(media, target)) return true;
        // No preview of a receipt, draft marker, database, or non-payload outbox entry.
        File folder = target.getParentFile();
        if (folder == null || !outbox.equals(folder.getParentFile())) return false;
        try { return account(folder.getName()).equals(folder.getName()); }
        catch (IllegalArgumentException e) { return false; }
    }
    static long copy(InputStream in, OutputStream out, long limit, Tick tick) throws IOException {
        byte[] block = new byte[32768];
        long n = 0;
        for (int count; (count = in.read(block)) != -1; ) {
            if (count == 0) continue;
            if (count > limit - n) throw new IOException("File exceeds the local size limit.");
            n += count;
            tick.progress(n);
            out.write(block, 0, count);
        }
        if (n == 0) throw new IOException("File is empty.");
        return n;
    }
    static int sample(int w, int h) {
        int s = 1;
        while (w / s > MAX_EDGE || h / s > MAX_EDGE) s *= 2;
        return s;
    }
    static String displayName(String s) {
        String out = s == null ? "" : s.replaceAll("[\\p{Cntrl}\\p{Cf}/\\\\]", "_").trim();
        if (out.isEmpty() || out.equals(".") || out.equals("..")) return "attachment";
        return out.substring(0, Math.min(out.length(),100));
    }
    private MediaBounds() {}
}
