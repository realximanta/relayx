package com.relayx.app.wallpaper

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

internal enum class PaperPreset(val wire: Int, val rgb: Long?) {
    NONE(0, null), HARBOR(1, 0xFF477B93), GROVE(2, 0xFF44795C), CLAY(3, 0xFFA65E4A), IRIS(4, 0xFF715A9D);
}

internal sealed interface Paper {
    data class Tint(val preset: PaperPreset) : Paper
    data class Photo(val jpeg: ByteArray) : Paper
}

/** Exactly one small atomic record per setting. AccountVault already deletes this tree on logout.
 * Never create the parent account directory: a delayed picker result must not resurrect an account. */
internal class WallpaperFiles(private val account: File) {
    companion object {
        const val SOURCE_LIMIT = 12 * 1024 * 1024
        const val PHOTO_LIMIT = 640 * 1024
        const val MAX_CHATS = 48
        const val MAX_EDGE = 1024
        private const val PHOTO = 32
        private val lock = Any()

        fun forAccount(noBackup: File, id: String): WallpaperFiles {
            require(UUID.fromString(id).toString() == id) { "Invalid account." }
            return WallpaperFiles(File(File(noBackup, "telegram-accounts"), id))
        }

        fun sample(w: Int, h: Int): Int {
            require(w in 1..32768 && h in 1..32768 && w.toLong() * h <= 120_000_000L) { "Unsupported dimensions." }
            var n = 1
            while ((maxOf(w, h) + n - 1) / n > MAX_EDGE) n *= 2
            return n
        }

        fun copyBounded(input: InputStream, output: OutputStream, limit: Int): Int {
            var used = 0
            val bytes = ByteArray(32_768)
            while (true) {
                val n = input.read(bytes)
                if (n < 0) break
                require(n > 0 && n <= limit - used) { "Invalid or oversized image." }
                output.write(bytes, 0, n)
                used += n
            }
            require(used > 0) { "Empty image." }
            return used
        }
    }
    private val home = File(account, "wallpapers")
    private fun directory(): File {
        check(account.isDirectory) { "Account no longer available." }
        check(home.isDirectory || home.mkdir() || home.isDirectory)
        return home
    }
    private fun record(chat: Long?): File {
        require(chat == null || chat != 0L)
        return File(home, if (chat == null) "global.wall" else "chat_${chat}.wall")
    }

    /** Unlink the private source before copying any bytes. Process death cannot leave the
     * provider's original image / embedded GPS metadata sitting in a scratch file. */
    fun <T> withSource(block: (RandomAccessFile) -> T): T {
        val dir = synchronized(lock) { directory() }
        val scratch = File.createTempFile(".import-", ".tmp", dir)
        try {
            return RandomAccessFile(scratch, "rw").use { file ->
                check(scratch.delete())
                block(file)
            }
        } finally { scratch.delete() }
    }

    fun set(chat: Long?, choice: Paper?) = synchronized(lock) {
        val dest = record(chat)
        if (choice == null) {
            check(!dest.exists() || dest.delete())
            return@synchronized
        }
        val dir = directory()
        if (chat != null && !dest.exists()) {
            check((dir.list { _, n -> n.startsWith("chat_") && n.endsWith(".wall") } ?: error("Storage unavailable")).size < MAX_CHATS) {
                "Wallpaper limit reached."
            }
        }
        val tmp = File(dir, ".write")
        try {
            FileOutputStream(tmp).use { out ->
                when (choice) {
                    is Paper.Tint -> out.write(choice.preset.wire)
                    is Paper.Photo -> {
                        require(choice.jpeg.size in 1..PHOTO_LIMIT)
                        out.write(PHOTO)
                        out.write(choice.jpeg)
                    }
                }
                out.fd.sync()
            }
            Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { tmp.delete() }
        Unit
    }

    private fun read(chat: Long?): Paper? {
        val f = record(chat)
        if (!f.isFile || f.length() !in 1L..(PHOTO_LIMIT + 1L)) return null
        return FileInputStream(f).use { input ->
            val type = input.read()
            if (type == PHOTO) {
                if (f.length() <= 1) null else Paper.Photo(input.readBytes())
            } else PaperPreset.entries.find { it.wire == type && f.length() == 1L }?.let(Paper::Tint)
        }
    }
    fun effective(chat: Long?): Paper = synchronized(lock) {
        (if (chat != null) read(chat) else null) ?: read(null) ?: Paper.Tint(PaperPreset.NONE)
    }
}
