package com.relayx.app.media;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/** An upload source must survive retries. Only terminal sender acknowledgments make it evictable. */
final class OutboxReceipts {
    private final File root;
    private final File receipts;
    OutboxReceipts(File root) { this.root = root; this.receipts = new File(root, ".receipts"); }
    private File ticket(File source, String state) throws IOException {
        if (!source.isFile() || !MediaBounds.inside(root, source)) throw new IOException();
        File folder = source.getCanonicalFile().getParentFile();
        if (!root.getCanonicalFile().equals(folder.getParentFile())) throw new IOException();
        String uuid = folder.getName();
        if (!UUID.fromString(uuid).toString().equals(uuid)) throw new IOException();
        if (!receipts.isDirectory() && !receipts.mkdir() && !receipts.isDirectory()) throw new IOException();
        return new File(receipts, uuid + "." + state);
    }
    void queued(File source, long chat, long tempId) throws IOException {
        if (!ticket(source, chat+"_"+tempId).createNewFile()) return;
    }
    void delivered(long chat, long tempId) {
        String suffix = "." + chat + "_" + tempId;
        File[] marks = receipts.listFiles((dir,name)->name.endsWith(suffix));
        if (marks == null) return;
        for (File m: marks) {
            String folder = m.getName().substring(0,m.getName().length()-suffix.length());
            if (!folder.matches("[0-9a-f-]{36}")) continue;
            File complete = new File(receipts, folder + ".sent");
            if (m.renameTo(complete)) complete.setLastModified(System.currentTimeMillis());
        }
    }
    void prune(long budget, long now) {
        File[] marks = receipts.listFiles((dir,name)->name.matches("[0-9a-f-]{36}\\.sent"));
        if (marks == null) return;
        java.util.Arrays.sort(marks,java.util.Comparator.comparingLong(File::lastModified));
        long used = 0;
        File[] folders = root.listFiles();
        if (folders != null) for (File d : folders) {
            File[] list = d.listFiles(); if (list != null) for (File f : list) used += f.length();
        }
        for (File m: marks) {
            if (used < budget && now-m.lastModified() < 24L*3600*1000) break;
            try {
                File folder = new File(root,m.getName().substring(0,36));
                if (!MediaBounds.inside(root,folder)) continue;
                File[] sources = folder.listFiles(); if (sources != null) for(File f:sources) {
                    if (!f.isFile() || !MediaBounds.inside(folder,f)) continue;
                    long n=f.length(); if(f.delete()) used-=n;
                }
                if (!folder.exists() || folder.delete()) m.delete();
            } catch (IOException ignored) { /* Keep the retry source on ambiguity. */ }
        }
    }
}
