package com.relayx.app.media

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

internal class AttachmentFiles(private val context: Context, accountId: String) {
    val account = File(File(context.noBackupFilesDir.canonicalFile, "telegram-accounts"), MediaBounds.account(accountId))
    private val outbox = File(account, "outbox")
    private val receipts = OutboxReceipts(outbox)
    fun trackQueued(port: AccountSessionPort, file: File, chatId: Long, tempId: Long) {
        runCatching { receipts.queued(file, chatId, tempId) }
        // Do not attach sender cleanup to an individual row/screen: uploads continue after navigation.
        var watch: AutoCloseable? = null
        watch = port.observe { event ->
            when (event) {
                is TdApi.UpdateMessageSendSucceeded -> if (event.message.chatId == chatId && event.oldMessageId == tempId) {
                    receipts.delivered(chatId, tempId); watch?.close()
                }
                is TdApi.UpdateDeleteMessages -> if (event.chatId == chatId && tempId in event.messageIds && event.isPermanent) {
                    receipts.delivered(chatId, tempId); watch?.close()
                }
                is TdApi.UpdateMessageSendFailed -> if (event.message.chatId == chatId && event.oldMessageId == tempId) {
                    // Keep the source for Retry; do not evict an undelivered transfer.
                    watch?.close()
                }
            }
        }
    }
    private fun createFolder(): File = DraftReservations.PROCESS.allocate(account, MediaBounds.MAX_FILE, MediaBounds.MAX_STAGING)
    fun voiceFile(): File = File(createFolder(), "Voice note.m4a")
    fun handOff(file: File): Boolean = runCatching { DraftReservations.PROCESS.handOff(account, file) }.isSuccess
    fun reclaimRejected(file: File): Boolean = runCatching {
        DraftReservations.PROCESS.reclaimRejected(account, file)
    }.getOrDefault(false)
    fun discard(file: File) { runCatching { DraftReservations.PROCESS.discard(account, file) } }
    suspend fun recoverAbandoned() = withContext(Dispatchers.IO) {
        runCatching { DraftReservations.PROCESS.recover(account) }
        Unit
    }
    fun verified(path: String): File? = if (path.isBlank()) null else runCatching {
        File(path).takeIf { MediaBounds.readable(account, it) }
    }.getOrNull()

    suspend fun stage(uri: Uri, progress: (Long) -> Unit): Pair<File,String> {
        // withContext may discard an already-produced result if the UI cancellation wins
        // during the return dispatch. Carry ownership across that boundary for cleanup.
        val owned = AtomicReference<File?>(null)
        try {
            return withContext(Dispatchers.IO) {
                require(uri.scheme == "content" && !uri.authority.isNullOrBlank()) { "Choose a file in Android’s picker." }
                val cr = context.contentResolver
                var name = "attachment"
                cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameCol = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeCol = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameCol >= 0) name = MediaBounds.displayName(cursor.getString(nameCol))
                        if (sizeCol >= 0 && !cursor.isNull(sizeCol))
                            require(cursor.getLong(sizeCol) <= MediaBounds.MAX_FILE) { "Choose a file no larger than 64 MiB." }
                    }
                }
                val mime = cr.getType(uri).orEmpty()
                val file = File(createFolder(), name).also(owned::set)
                val task = coroutineContext
                cr.openInputStream(uri)?.use { input ->
                    file.outputStream().use { out ->
                        var last = -1L
                        MediaBounds.copy(input, out, MediaBounds.MAX_FILE) { n ->
                            task.ensureActive()
                            if (n / 262144 != last) { last = n / 262144; progress(n) }
                        }
                    }
                } ?: throw IOException("The selected file could not be read.")
                task.ensureActive()
                file to mime
            }
        } catch (t: Throwable) {
            owned.get()?.let(::discard)
            throw t
        }
    }
}

internal fun uploadContent(file: File, mime: String, voice: Boolean): TdApi.InputMessageContent {
    require(file.isFile && file.length() in 1..MediaBounds.MAX_FILE)
    val input = TdApi.InputFileLocal(file.absolutePath)
    val empty = TdApi.FormattedText("", emptyArray())
    if (voice || mime == "video/mp4") {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val tracks = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            fun duration(f: MediaFormat) = if (f.containsKey(MediaFormat.KEY_DURATION))
                (f.getLong(MediaFormat.KEY_DURATION) / 1_000_000).toInt().coerceAtLeast(0) else 0
            if (voice) {
                val a = tracks.singleOrNull()
                val codec = a?.getString(MediaFormat.KEY_MIME)
                require(a != null && (codec == "audio/mp4a-latm" || codec == "audio/mpeg" ||
                    (codec == "audio/opus" && a.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1))) {
                    "Choose a mono Ogg Opus, MP3, or M4A voice file."
                }
                return TdApi.InputMessageVoiceNote(TdApi.InputVoiceNote(input, duration(a), byteArrayOf()), empty, null)
            }
            val v = tracks.firstOrNull { it.getString(MediaFormat.KEY_MIME) == "video/avc" }
            if (v != null) return TdApi.InputMessageVideo(TdApi.InputVideo(input, null, null, 0, intArrayOf(), duration(v),
                v.getInteger(MediaFormat.KEY_WIDTH), v.getInteger(MediaFormat.KEY_HEIGHT), false), empty, false, null, false)
        } catch (e: Exception) { if (voice) throw e }
        finally { extractor.release() }
    }
    if (mime in setOf("image/jpeg", "image/png", "image/webp") && file.length() <= MediaBounds.MAX_PHOTO) {
        val dims = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, dims)
        val w = dims.outWidth; val h = dims.outHeight
        if (w > 0 && h > 0 && w.toLong() + h <= 10000 && maxOf(w,h).toLong() <= minOf(w,h) * 20L)
            return TdApi.InputMessagePhoto(TdApi.InputPhoto(input, null, null, intArrayOf(), w, h), empty, false, null, false)
    }
    // Preserve originals that are not compatible native photos/H.264 videos. No silent transcoding.
    return TdApi.InputMessageDocument(TdApi.InputDocument(input, null, true), empty)
}
