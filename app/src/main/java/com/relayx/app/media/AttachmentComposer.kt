package com.relayx.app.media

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import android.view.View
import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.*
import org.drinkless.tdlib.TdApi
import java.io.File

/** Each instance belongs to one current READY account, one open chat, and the user's selection. */
@Composable
internal fun AttachmentComposer(port: AccountSessionPort, chatId: Long, replyTo: Long? = null) = key(port, chatId) {
    val context = LocalContext.current
    val files = remember { AttachmentFiles(context.applicationContext, port.accountId) }
    LaunchedEffect(files) { files.recoverAbandoned() }
    val scope = rememberCoroutineScope()
    var alive by remember { mutableStateOf(true) }
    var rights by remember { mutableStateOf<AttachmentRights?>(null) }
    var note by remember { mutableStateOf("") }
    var prepared by remember { mutableStateOf<File?>(null) }
    var content by remember { mutableStateOf<TdApi.InputMessageContent?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recording by remember { mutableStateOf<File?>(null) }

    fun discard() {
        job?.cancel(); job = null
        prepared?.let(files::discard); prepared = null; content = null
        note = ""
    }
    fun inspect(file: File, mime: String, voice: Boolean): Job = scope.launch {
        try {
            content = withContext(Dispatchers.IO) { uploadContent(file, mime, voice) }
            note = "Ready: ${file.name}"
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { discard(); note = "Unsupported or unreadable attachment." }
    }
    fun stopRecording(keep: Boolean) {
        val r = recorder ?: return
        recorder = null
        val recorded = recording
        recording = null
        val stopped = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        if (recorded == null) return
        if (keep && stopped && recorded.length() > 0 && alive) {
            prepared = recorded
            job = inspect(recorded, "audio/mp4", true)
        } else {
            files.discard(recorded)
            note = if (keep) "No audio was captured." else ""
        }
    }
    @Suppress("DEPRECATION")
    fun startRecording() {
        if (!alive || rights?.voice != true || submitting || recorder != null || prepared != null || job?.isActive == true) return
        try {
            val f = files.voiceFile()
            recording = f
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(64000)
            r.setMaxDuration(300_000)
            r.setMaxFileSize(10L * 1024 * 1024)
            r.setOutputFile(f.absolutePath)
            r.setOnInfoListener { _, what, _ ->
                if (recorder === r && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) stopRecording(true)
            }
            r.setOnErrorListener { _, _, _ -> if (recorder === r) { stopRecording(false); note = "Recording stopped." } }
            r.prepare(); r.start()
            note = "Recording · up to 5 minutes. Stop to review before sending."
        } catch (_: Exception) {
            stopRecording(false); recording?.let(files::discard); recording = null
            note = "Microphone unavailable. You can still attach a file."
        }
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startRecording() else note = "Microphone permission was declined."
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null && alive && !submitting) {
            discard()
            note = "Preparing attachment…"
            job = scope.launch {
                var staged: File? = null
                try {
                    val (file,mime) = files.stage(uri) { n ->
                        scope.launch { if (alive) note = "Preparing: ${n / 1024} KiB" }
                    }
                    staged = file; prepared = file
                    content = withContext(Dispatchers.IO) { uploadContent(file, mime, false) }
                    note = "Ready: ${file.name}"
                } catch (cancel: CancellationException) { staged?.let(files::discard); throw cancel }
                catch (_: Exception) {
                    staged?.let(files::discard); prepared = null; content = null
                    note = "Could not attach that file. Choose a readable file up to 64 MiB; the private outbox may be full."
                }
            }
        }
    }
    val view = LocalView.current
    DisposableEffect(view) {
        val listener = ViewTreeVisibility(view) { if (recorder != null) stopRecording(false) }
        listener.start()
        fun refresh() { attachmentRights(port, chatId) { if (alive) rights = it } }
        refresh()
        val permissions = port.observe { event ->
            if (event is TdApi.UpdateChatPermissions && event.chatId == chatId) refresh()
        }
        onDispose {
            alive = false
            listener.close(); permissions.close()
            stopRecording(false)
            job?.cancel()
            // Once queued, TDLib needs the source for upload/retry even after leaving the chat.
            if (!submitting) prepared?.let(files::discard)
        }
    }
    Column {
        if (note.isNotEmpty()) Text(note)
        if (rights == null) Text("Checking attachment permissions…")
        else if (rights?.any == false) Text("You can’t send attachments in this chat.")
        else if (content != null && rights?.permits(content) == false) Text("This attachment type is not permitted here.")
        Row {
            if (recorder != null) {
                TextButton(onClick = { stopRecording(true) }) { Text("Stop recording") }
                TextButton(onClick = { stopRecording(false) }) { Text("Discard") }
            } else if (content != null && !submitting) {
                TextButton(enabled = rights?.permits(content) == true, onClick = {
                    val outgoing = content ?: return@TextButton
                    val source = prepared ?: return@TextButton
                    submitting = true; note = "Queuing attachment…"
                    val reply = replyTo?.let { TdApi.InputMessageReplyToMessage(it, null, 0, "") }
                    attachmentRights(port, chatId) allow@{ verified ->
                        if (!alive) { files.discard(source); return@allow }
                        rights = verified
                        if (!verified.permits(outgoing)) { submitting = false; note = "Telegram does not allow that attachment type here."; return@allow }
                        if (!files.handOff(source)) {
                            submitting = false; note = "Could not reserve this upload. Discard and choose the file again."
                            return@allow
                        }
                        port.send(TdApi.SendMessage(chatId, null, reply, null, null, outgoing)) { result ->
                        when (result) {
                            is TdApi.Message -> {
                                files.trackQueued(port, source, result.chatId, result.id)
                                // An accepted local message is not proof of server delivery.
                                if (alive) {
                                    prepared = null; content = null
                                    note = "Queued. Delivery and transfer status appear in the thread."
                                }
                            }
                            else -> {
                                // A local selection loss or transport failure does not prove the
                                // native client rejected the send. Preserve the source in that case.
                                val definitelyRejected = result is TdApi.Error && result.code != 499 &&
                                    result.message != "LOCAL_CLIENT_UNAVAILABLE"
                                val reclaimed = definitelyRejected && files.reclaimRejected(source)
                                if (!alive && reclaimed) files.discard(source)
                                if (alive && reclaimed) note = "Telegram did not accept this attachment. Retry or discard."
                                else if (alive) {
                                    prepared = null; content = null
                                    note = "Could not confirm delivery. Check the conversation before resending."
                                }
                            }
                        }
                        if (alive) submitting = false
                        }
                    }
                }) { Text("Send attachment") }
                TextButton(onClick = { discard() }) { Text("Discard") }
            } else if (!submitting && job?.isActive == true && content == null) {
                TextButton(onClick = { discard() }) { Text("Cancel preparation") }
            } else if (!submitting) {
                TextButton(enabled = rights?.let { it.docs || it.photos || it.videos } == true, onClick = {
                    val accepted = buildList {
                        val r = rights
                        if (r?.docs == true) add("*/*")
                        else { if (r?.photos == true) add("image/*"); if (r?.videos == true) add("video/*") }
                    }
                    if (accepted.isNotEmpty()) picker.launch(accepted.toTypedArray())
                }) { Text("Attach file") }
                TextButton(enabled = rights?.voice == true, onClick = {
                    if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        startRecording() else mic.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text("Record voice") }
            }
        }
    }
}

/** Stop microphone capture when the app window loses focus (including Home/recents/lock). */
private class ViewTreeVisibility(private val view: View, private val hide: () -> Unit) {
    private val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { focused -> if (!focused) hide() }
    fun start() { view.viewTreeObserver.addOnWindowFocusChangeListener(listener) }
    fun close() { if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(listener) }
}
