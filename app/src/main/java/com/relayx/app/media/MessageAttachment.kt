package com.relayx.app.media

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.relayx.app.auth.AccountSessionPort
import org.drinkless.tdlib.TdApi
import java.io.File

/** Private viewer only: no URI is exported, and a tapped row is rechecked before a download/open. */
@Composable
internal fun MessageAttachment(port: AccountSessionPort, message: TdApi.Message, content: TdApi.MessageContent = message.content) {
    val ref = attachment(message, content) ?: return
    if (!message.canBeSaved && !message.isOutgoing) return
    key(port, message.chatId, message.id, ref.file.id) {
        val context = LocalContext.current
        val files = remember { AttachmentFiles(context.applicationContext, port.accountId) }
        var file by remember(ref.file) { mutableStateOf(ref.file) }
        var viewing by remember { mutableStateOf<File?>(null) }
        var note by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var alive by remember { mutableStateOf(true) }
        DisposableEffect(port) {
            val sub = port.observe { update ->
                if (update is TdApi.UpdateFile && update.file.id == ref.file.id) file = update.file
                if (update is TdApi.UpdateDeleteMessages && update.chatId == message.chatId && message.id in update.messageIds)
                    viewing = null
                if (update is TdApi.UpdateMessageContent && update.chatId == message.chatId && update.messageId == message.id)
                    viewing = null
            }
            onDispose { alive = false; sub.close() }
        }
        fun handleFile(result: TdApi.Object) {
            if (!alive) return
            busy = false
            if (result is TdApi.File) file = result else if (result is TdApi.Error) note = "Transfer failed (${result.code}). Try again."
        }
        fun authorize(then: (MediaRef) -> Unit) {
            busy = true; note = ""
            port.send(TdApi.GetMessage(message.chatId, message.id)) get@{ latest ->
                if (!alive) return@get
                val authorized = (latest as? TdApi.Message)?.let { attachment(it) }
                if (latest !is TdApi.Message || !latest.canBeSaved || authorized == null || authorized.file.id != ref.file.id) {
                    busy = false; note = "This attachment is unavailable or protected."; return@get
                }
                port.send(TdApi.GetMessageProperties(message.chatId, message.id)) { rights ->
                    if (alive) {
                        busy = false
                        if (rights is TdApi.MessageProperties && rights.canBeSaved &&
                            !rights.hasProtectedContentByOtherUser && !rights.hasProtectedContentByCurrentUser) then(authorized)
                        else note = "This attachment is unavailable or protected."
                    }
                }
            }
        }

        Column {
            val size = maxOf(file.expectedSize, file.size)
            val uploading = file.remote.isUploadingActive
            if (uploading || file.local.isDownloadingActive) {
                val completed = if (uploading) file.remote.uploadedSize else file.local.downloadedSize
                val unit = if (size > 0) "${(completed.coerceIn(0L, size) * 100 / size)}%" else "${completed / 1024} KiB"
                Text("${if (uploading) "Uploading" else "Downloading"} · $unit")
            }
            if (message.isOutgoing && message.sendingState is TdApi.MessageSendingStatePending) {
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    port.send(TdApi.GetMessage(message.chatId, message.id)) { current ->
                        if (alive && current is TdApi.Message && current.isOutgoing && current.sendingState is TdApi.MessageSendingStatePending) {
                            // Only this pending, locally selected outgoing message. Never revoke a delivered message.
                            port.send(TdApi.DeleteMessages(message.chatId, longArrayOf(message.id), false)) { result ->
                                if (alive) { busy = false; if (result is TdApi.Error) note = "Cancel failed (${result.code})." }
                            }
                        } else if (alive) { busy = false; note = "This message is no longer pending." }
                    }
                }) { Text("Cancel pending attachment") }
            }
            when {
                file.local.isDownloadingActive -> TextButton(enabled = !busy, onClick = {
                    busy = true
                    port.send(TdApi.CancelDownloadFile(file.id, false)) { result ->
                        if (alive) {
                            if (result is TdApi.Error) handleFile(result)
                            else port.send(TdApi.GetFile(file.id), ::handleFile)
                        }
                    }
                }) { Text("Cancel download") }
                file.local.isDownloadingCompleted -> TextButton(enabled = !busy, onClick = {
                    authorize { a ->
                        val local = files.verified(a.file.local.path)
                        if (local != null && a.file.local.isDownloadingCompleted && local.length() in 1..MediaBounds.MAX_FILE) {
                            viewing = local
                        } else note = "The cached file is missing or too large to open here."
                    }
                }) { Text("Open ${ref.name}") }
                size > MediaBounds.MAX_FILE || size <= 0 -> Text("Preview unavailable: file has no known size or exceeds 64 MiB.")
                file.local.canBeDownloaded -> TextButton(enabled = !busy, onClick = {
                    authorize { a ->
                        val expected = maxOf(a.file.expectedSize, a.file.size)
                        if (expected !in 1..MediaBounds.MAX_FILE) note = "File exceeds the local preview limit or has no known size."
                        else {
                            busy = true
                            port.send(TdApi.DownloadFile(a.file.id, 8, 0, MediaBounds.MAX_FILE, false), ::handleFile)
                        }
                    }
                }) { Text("Download ${ref.name} · ${size / 1024} KiB") }
                !uploading -> Text("Media not available.")
            }
            if (note.isNotEmpty()) Text(note)
        }
        viewing?.let { local ->
            AttachmentViewer(local, ref, { viewing = null }, {
                port.send(TdApi.OpenMessageContent(message.chatId, message.id)) {}
            })
        }
    }
}
