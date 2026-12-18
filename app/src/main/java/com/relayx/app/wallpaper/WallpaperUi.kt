package com.relayx.app.wallpaper

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Invalidates a visible backdrop after edits, without retaining any account ID, URI or image.
private val changes = MutableStateFlow(0L)
private class DisplayPaper(val tint: Long? = null, val image: ImageBitmap? = null)

@Composable
internal fun WallpaperBackdrop(accountId: String, chatId: Long, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val version by changes.collectAsState()
    // The key also clears any previous photo *before* a replacement loads on a chat/account switch.
    key(accountId, chatId) {
        val display by produceState(DisplayPaper(), version) {
            value = withContext(Dispatchers.IO) {
                try {
                    when (val paper = WallpaperFiles.forAccount(context.noBackupFilesDir, accountId).effective(chatId)) {
                        is Paper.Tint -> DisplayPaper(tint = paper.preset.rgb)
                        is Paper.Photo -> DisplayPaper(image = WallpaperImage.decode(paper.jpeg)?.asImageBitmap())
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { DisplayPaper() }
            }
        }
        Box(modifier) {
            display.tint?.let { Box(Modifier.matchParentSize().background(Color(it).copy(alpha = .22f))) }
            display.image?.let { Image(it, contentDescription = null, Modifier.matchParentSize(), alpha = .20f, contentScale = ContentScale.Crop) }
        }
    }
}

@Composable
internal fun WallpaperChooser(accountId: String, chatId: Long? = null) = key(accountId, chatId) {
    val context = LocalContext.current.applicationContext
    val files = remember(accountId) { WallpaperFiles.forAccount(context.noBackupFilesDir, accountId) }
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    fun choose(work: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { work() }
                changes.update { it + 1 }
                status = "Wallpaper updated."
                open = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Couldn't change wallpaper. Try a smaller JPEG, PNG or WebP. Up to 48 chat overrides are supported." }
            finally { busy = false }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) choose { WallpaperImage.import(context.contentResolver, uri, files, chatId) }
    }
    Column {
        TextButton(onClick = { status = null; open = true }) { Text(if (chatId == null) "Account wallpaper" else "Chat wallpaper") }
        if (!open) status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelSmall) }
    }
    if (open) AlertDialog(
        onDismissRequest = { if (!busy) open = false },
        title = { Text(if (chatId == null) "Default chat wallpaper" else "Wallpaper for this chat") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (chatId == null) "Applies to this account's chats unless a chat has its own wallpaper."
                    else "This only changes how the chat looks on this device.")
                OutlinedButton(onClick = {
                    try { pick.launch(arrayOf("image/jpeg", "image/png", "image/webp")) }
                    catch (_: android.content.ActivityNotFoundException) { status = "No document picker is available." }
                }, enabled = !busy) { Text("Choose a photo") }
                Text("JPEG, PNG or WebP up to 12 MiB. The app saves a smaller private copy.", style = MaterialTheme.typography.bodySmall)
                for (preset in PaperPreset.entries.filter { it != PaperPreset.NONE }) {
                    TextButton(onClick = { choose { files.set(chatId, Paper.Tint(preset)) } }, enabled = !busy) {
                        Text(when (preset) {
                            PaperPreset.HARBOR -> "Harbor blue"; PaperPreset.GROVE -> "Grove green"
                            PaperPreset.CLAY -> "Warm clay"; PaperPreset.IRIS -> "Iris purple"; PaperPreset.NONE -> ""
                        })
                    }
                }
                if (chatId != null) TextButton(enabled = !busy, onClick = { choose { files.set(chatId, Paper.Tint(PaperPreset.NONE)) } }) { Text("No wallpaper in this chat") }
                TextButton(enabled = !busy, onClick = { choose { files.set(chatId, null) } }) {
                    Text(if (chatId == null) "Restore theme background" else "Use account default")
                }
                if (busy) { LinearProgressIndicator(); Text("Saving wallpaper…") }
                status?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { open = false }) { Text("Close") } }
    )
}
