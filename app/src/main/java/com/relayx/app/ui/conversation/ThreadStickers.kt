package com.relayx.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.AccountSessionPort
import com.relayx.app.media.AttachmentFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

/** Telegram supplies installed options for this account and chat. No forwarding, re-uploading,
 * or re-encoding restricted stickers into "free" images. An ordinary keyboard emoji stays Unicode. */
@Composable
internal fun ThreadStickers(port: AccountSessionPort, chatId: Long, replyId: Long?, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val fs = remember(port) { AttachmentFiles(context.applicationContext, port.accountId) }
    var query by remember { mutableStateOf("") }
    var custom by remember { mutableStateOf(false) }
    var premium by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<TdApi.Sticker>>(emptyList()) }
    var choice by remember { mutableStateOf<TdApi.Sticker?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(port) { premium = (port.answer(TdApi.GetMe()) as? TdApi.User)?.isPremium == true }
    fun eligible(sticker: TdApi.Sticker, paid: Boolean): Boolean = when (val k = sticker.fullType) {
        is TdApi.StickerFullTypeCustomEmoji -> custom && paid && k.customEmojiId != 0L && sticker.emoji.isNotBlank()
        is TdApi.StickerFullTypeRegular -> !custom && (paid || k.premiumAnimation == null)
        else -> false
    }
    suspend fun choices(paid: Boolean): List<TdApi.Sticker>? {
        val type = if (custom) TdApi.StickerTypeCustomEmoji() else TdApi.StickerTypeRegular()
        return (port.answer(TdApi.GetStickers(type, query.trim(), 24, chatId)) as? TdApi.Stickers)
            ?.stickers?.filter { eligible(it, paid) }
    }
    fun select(sticker: TdApi.Sticker) { choice = sticker; preview = null; message = null }
    LaunchedEffect(choice) {
        val sticker = choice ?: return@LaunchedEffect
        val tiny = sticker.thumbnail?.file ?: return@LaunchedEffect
        if (maxOf(tiny.size, tiny.expectedSize) !in 1L..524288L) return@LaunchedEffect
        val f = if (tiny.local.isDownloadingCompleted) tiny else
            port.answer(TdApi.DownloadFile(tiny.id, 8, 0, 524288, true)) as? TdApi.File ?: return@LaunchedEffect
        if (!f.local.isDownloadingCompleted) return@LaunchedEffect
        preview = withContext(Dispatchers.IO) {
            val image = fs.verified(f.local.path)?.takeIf { it.length() in 1L..524288L } ?: return@withContext null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(image.path, opts)
            if (opts.outWidth !in 1..768 || opts.outHeight !in 1..768) null else BitmapFactory.decodeFile(image.path)
        }
    }
    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true; message = null
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Couldn’t complete the request." } finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = { if (!busy) close() }, title = { Text("Telegram stickers") }, text = {
        Column(Modifier.fillMaxWidth()) {
            OutlinedTextField(query, { query = it; loaded = false; found = emptyList(); choice = null }, enabled = !busy, singleLine = true,
                label = { Text("Emoji or keyword (optional)") })
            if (premium) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Checkbox(custom, { custom = it; loaded = false; found = emptyList(); choice = null }, enabled = !busy)
                Text("Custom emoji")
            }
            TextButton(enabled = !busy, onClick = { work {
                choice = null
                val options = choices(premium)
                loaded = options != null; found = options.orEmpty()
                if (options == null) message = "Telegram could not load stickers."
            } }) { Text("Find installed stickers") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (loaded && found.isEmpty()) Text("No eligible stickers found.")
            LazyColumn(Modifier.heightIn(max = 160.dp)) {
                items(found, key = { it.id }) { sticker ->
                    TextButton(enabled = !busy, onClick = { select(sticker) }) {
                        Text(sticker.emoji.ifBlank { "Sticker" } + "  ·  " + sticker.width + " × " + sticker.height + "  ·  " + sticker.id)
                    }
                }
            }
            choice?.let { chosen ->
                preview?.let { Image(it.asImageBitmap(), "Preview of " + chosen.emoji, Modifier.size(72.dp)) }
                    ?: Text("Selected: " + chosen.emoji + ". No thumbnail available yet.")
                Button(enabled = !busy, onClick = { work {
                    val account = port.answer(TdApi.GetMe()) as? TdApi.User
                    val latest = account?.let { choices(it.isPremium) }?.firstOrNull { it.id == chosen.id }
                    if (latest == null) { message = "This sticker is no longer available to this account."; return@work }
                    val full = latest.fullType
                    val content: TdApi.InputMessageContent = if (full is TdApi.StickerFullTypeCustomEmoji) {
                        val body = latest.emoji
                        val entity = TdApi.TextEntity(0, body.length, TdApi.TextEntityTypeCustomEmoji(full.customEmojiId))
                        TdApi.InputMessageText(TdApi.FormattedText(body, arrayOf(entity)), null, true)
                    } else {
                        TdApi.InputMessageSticker(TdApi.InputSticker(TdApi.InputFileId(latest.sticker.id), null, latest.width, latest.height), latest.emoji)
                    }
                    val reply = replyId?.let { TdApi.InputMessageReplyToMessage(it, null, 0, "") }
                    if (port.answer(TdApi.SendMessage(chatId, null, reply, null, null, content)) is TdApi.Message) close()
                    else message = "Telegram did not accept this message."
                } }) { Text(if (custom) "Send custom emoji" else "Send sticker") }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = { TextButton(onClick = close, enabled = !busy) { Text("Close") } })
}
