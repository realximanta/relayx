package com.relayx.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

internal data class FilePreview(val pixels: Bitmap? = null, val text: String? = null, val pages: Int = 0)

@Composable
internal fun AttachmentViewer(file: File, ref: MediaRef, close: () -> Unit, opened: () -> Unit) {
    Dialog(onDismissRequest = close) {
        Surface {
            Column(Modifier.padding(16.dp)) {
                Text(ref.name, style = MaterialTheme.typography.titleLarge)
                var status by remember { mutableStateOf("") }
                var reported by remember { mutableStateOf(false) }
                val report = { if (!reported) { reported = true; opened() } }
                when (ref.kind) {
                    MediaKind.VIDEO -> {
                        var player by remember { mutableStateOf<VideoView?>(null) }
                        AndroidView(factory = { context ->
                            VideoView(context).also { video ->
                                player = video
                                val controls = MediaController(context)
                                controls.setAnchorView(video); video.setMediaController(controls)
                                video.setOnPreparedListener { video.start(); report() }
                                video.setOnErrorListener { _, _, _ -> status = "Video cannot be played on this device."; true }
                                video.setVideoPath(file.absolutePath)
                            }
                        }, modifier = Modifier.fillMaxWidth().height(240.dp))
                        DisposableEffect(Unit) { onDispose { player?.stopPlayback() } }
                    }
                    MediaKind.VOICE -> {
                        var audio by remember { mutableStateOf<MediaPlayer?>(null) }
                        var ready by remember { mutableStateOf(false) }
                        var playing by remember { mutableStateOf(false) }
                        DisposableEffect(file) {
                            val m = MediaPlayer()
                            audio = m
                            try {
                                m.setOnPreparedListener { ready = true }
                                m.setOnCompletionListener { playing = false }
                                m.setOnErrorListener { _, _, _ -> ready = false; playing = false; status = "Audio could not be played."; true }
                                file.inputStream().use { m.setDataSource(it.fd) }
                                m.prepareAsync()
                            } catch (_: Exception) { status = "Audio could not be opened." }
                            onDispose {
                                m.setOnPreparedListener(null); m.setOnCompletionListener(null); m.setOnErrorListener(null)
                                m.release()
                            }
                        }
                        TextButton(enabled = ready, onClick = {
                            try {
                                if (playing) { audio?.pause(); playing = false }
                                else { audio?.start(); playing = true; report() }
                            } catch (_: IllegalStateException) { ready = false; status = "Audio is unavailable." }
                        }) { Text(if (playing) "Pause voice note" else "Play voice note") }
                    }
                    MediaKind.PHOTO, MediaKind.DOCUMENT -> {
                        var page by remember { mutableIntStateOf(0) }
                        var preview by remember(file,page) { mutableStateOf<FilePreview?>(null) }
                        LaunchedEffect(file, page) {
                            try {
                                preview = withContext(Dispatchers.IO) { readPreview(file, ref, page) }
                                if (preview?.pixels != null || preview?.text != null) report()
                                else status = "Downloaded privately. This document type has no built-in preview."
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { status = "This file could not be opened." }
                        }
                        preview?.let { p ->
                            p.pixels?.let { Image(it.asImageBitmap(), ref.name, Modifier.fillMaxWidth().heightIn(max = 420.dp)) }
                            p.text?.let { Text(it, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) }
                            if (p.pages > 1) Row {
                                TextButton(enabled = page > 0, onClick = { page-- }) { Text("Previous") }
                                Text("${page+1} / ${p.pages}")
                                TextButton(enabled = page < p.pages-1, onClick = { page++ }) { Text("Next") }
                            }
                        }
                    }
                }
                if (status.isNotBlank()) Text(status)
                TextButton(onClick = close) { Text("Close preview") }
            }
        }
    }
}

private fun readPreview(file: File, ref: MediaRef, page: Int): FilePreview {
    require(file.length() in 1..MediaBounds.MAX_FILE)
    if (ref.kind == MediaKind.PHOTO || ref.mime.startsWith("image/")) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0)
        val opts = BitmapFactory.Options().apply { inSampleSize = MediaBounds.sample(bounds.outWidth, bounds.outHeight) }
        return FilePreview(pixels = requireNotNull(BitmapFactory.decodeFile(file.absolutePath, opts)))
    }
    if (ref.mime == "application/pdf") {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { doc ->
                doc.openPage(page).use { pdf ->
                    val scale = minOf(2.0, MediaBounds.MAX_EDGE.toDouble()/maxOf(pdf.width,pdf.height,1))
                    val bmp = Bitmap.createBitmap(maxOf(1,(pdf.width*scale).roundToInt()),
                        maxOf(1,(pdf.height*scale).roundToInt()), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    pdf.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return FilePreview(pixels = bmp, pages = doc.pageCount)
                }
            }
        }
    }
    if (ref.mime.startsWith("text/") || ref.mime == "application/json") {
        // Plain text only, never render remote markup or follow links. Limit preview memory.
        val chars = CharArray(32_768)
        val text = file.bufferedReader().use { r ->
            var n = 0
            while (n < chars.size) {
                val count = r.read(chars, n, chars.size-n)
                if (count <= 0) break
                n += count
            }
            String(chars, 0, n) + if (r.read() != -1) "\n[Preview truncated]" else ""
        }
        return FilePreview(text = text)
    }
    return FilePreview()
}
