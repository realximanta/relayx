package com.relayx.app.media;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** A draft marker means the source has NEVER been handed to TDLib. Clearing the
 * marker precedes submission: after a crash an ambiguous upload is preserved for retry.
 * RelayX uses one Android process; this guard is shared by all chats/accounts in it. */
final class DraftReservations {
    static final DraftReservations PROCESS = new DraftReservations();
    private final Set<File> live = new HashSet<>();
    private static final int MAX_FOLDERS = 256;

    private static File out(File account, boolean create) throws IOException {
        if (!account.isDirectory() || !account.getAbsoluteFile().equals(account.getCanonicalFile()))
            throw new IOException("Account is unavailable.");
        File dir = new File(account, "outbox");
        if (!dir.getCanonicalFile().equals(dir.getAbsoluteFile())) throw new IOException("Invalid outbox.");
        if (create && !dir.isDirectory() && !dir.mkdir() && !dir.isDirectory()) throw new IOException("Private outbox unavailable.");
        return dir;
    }
    private static File marks(File dir, boolean create) throws IOException {
        File m = new File(dir, ".receipts");
        if (!m.getAbsoluteFile().equals(m.getCanonicalFile())) throw new IOException("Invalid receipt folder.");
        if (create && !m.isDirectory() && !m.mkdir() && !m.isDirectory()) throw new IOException("Receipt storage unavailable.");
        return m;
    }
    private static boolean uuid(String value) {
        try { return UUID.fromString(value).toString().equals(value); }
        catch (IllegalArgumentException e) { return false; }
    }
    private static boolean plain(File f) throws IOException { return f.getAbsoluteFile().equals(f.getCanonicalFile()); }
    private static File[] children(File d) throws IOException {
        File[] list = d.listFiles();
        if (list == null) throw new IOException("Private outbox unreadable.");
        return list;
    }
    private static File folderFor(File account, File file) throws IOException {
        File d = out(account, false), folder = file.getAbsoluteFile().getParentFile();
        if (folder == null || !d.equals(folder.getParentFile()) || !uuid(folder.getName())
                || !plain(folder) || !plain(file) || !folder.isDirectory())
            throw new IOException("Invalid draft path.");
        return folder;
    }
    private static File marker(File f) throws IOException { return new File(marks(f.getParentFile(),false),f.getName()+".draft"); }

    synchronized void recover(File account) throws IOException {
        File d = out(account,false);
        if (!d.isDirectory()) return;
        File m = marks(d,false);
        if (!m.isDirectory()) return;
        for (File mark: children(m)) {
            String n = mark.getName();
            if (!n.endsWith(".draft") || n.length()!=42 || !uuid(n.substring(0,36)) || !plain(mark) || !mark.isFile()) continue;
            File folder = new File(d, n.substring(0,36));
            if (live.contains(folder) || !plain(folder)) continue;
            if (folder.isDirectory()) {
                for (File f : children(folder)) if (plain(f) && f.isFile()) f.delete();
                if (!folder.delete()) continue;
            }
            if (!folder.exists()) mark.delete();
        }
    }

    synchronized File allocate(File account, long perFile, long budget) throws IOException {
        if (perFile < 1 || budget < perFile) throw new IOException("Invalid reservation.");
        live.removeIf(f -> !f.isDirectory());
        File d = out(account,true), m = marks(d,true);
        recover(account);
        new OutboxReceipts(d).prune(budget - perFile, System.currentTimeMillis());
        long remaining = budget - perFile;
        int count = 0;
        for (File folder : children(d)) {
            if (m.equals(folder)) continue;
            if (++count >= MAX_FOLDERS || !plain(folder) || !folder.isDirectory()) throw new IOException("Private outbox full.");
            if (live.contains(folder)) remaining -= perFile;
            else for (File f : children(folder)) {
                if (!plain(f) || !f.isFile()) throw new IOException("Invalid outbox source.");
                // Subtract before accepting a new draft; no size based on an untrusted provider.
                if (f.length()>remaining) throw new IOException("Private outbox full.");
                remaining -= f.length();
            }
            if (remaining < 0) throw new IOException("Private outbox full.");
        }
        File folder = new File(d,UUID.randomUUID().toString()), mark = marker(folder);
        // Write marker first; interrupted mkdir leaves only a recoverable empty marker.
        if (!mark.createNewFile()) throw new IOException("Could not reserve draft.");
        if (!folder.mkdir()) { mark.delete(); throw new IOException("Could not create draft."); }
        live.add(folder);
        return folder;
    }

    synchronized void handOff(File account, File file) throws IOException {
        File folder = folderFor(account,file);
        if (!live.contains(folder) || !file.isFile() || !marker(folder).delete()) throw new IOException("Draft is no longer available.");
        live.remove(folder);
    }

    synchronized boolean reclaimRejected(File account, File file) throws IOException {
        File folder = folderFor(account,file);
        if (live.contains(folder) || !file.isFile() || !marker(folder).createNewFile()) return false;
        live.add(folder);
        return true;
    }

    synchronized void discard(File account, File file) throws IOException {
        File folder = folderFor(account,file);
        if (!live.contains(folder)) return; // never discard a source that may be queued
        if ((!file.exists() || file.delete()) && folder.delete()) marker(folder).delete();
        live.remove(folder); // recover() retries incomplete deletion
    }
}
