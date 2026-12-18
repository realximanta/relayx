package com.relayx.app.profiles

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.AccountSessionPort
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.drinkless.tdlib.TdApi

@Composable
internal fun ProfileScreen(port: AccountSessionPort, chatId: Long?, onOpenChat: (Long, String) -> Unit, onBack: () -> Unit) {
    key(port, chatId) { ProfileBody(port, chatId, onOpenChat, onBack) }
}

@Composable
private fun ProfileBody(port: AccountSessionPort, chatId: Long?, open: (Long, String) -> Unit, back: () -> Unit) {
    val api = remember(port) { TelegramProfiles(port) }
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<ProfileInfo?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var editor by remember { mutableStateOf<Editor?>(null) }
    LaunchedEffect(revision) {
        data = null
        try { data = api.load(chatId) } catch (e: ProfileFailure) { status = e.explanation }
    }
    fun runAction(task: suspend () -> Unit) {
        if (busy) return
        busy = true; status = null
        scope.launch { try { task() } catch (e: ProfileFailure) { status = e.explanation } finally { busy = false } }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = back) { Text("Back") }
        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        val p = data
        if (p == null) {
            if (status == null) { Text("Loading profile…") } else {
                OutlinedButton(onClick = { status = null; revision++ }) { Text("Retry") }
            }
            return@Column
        }
        Text(p.kind, style = MaterialTheme.typography.labelLarge)
        Text(p.title, style = MaterialTheme.typography.headlineMedium)
        if (p.userId != null) Text("User ID: ${p.userId}")
        else if (p.chatId != null && p.kind in listOf("Group","Channel")) Text("Chat ID: ${p.chatId}")
        if (p.handles.isNotEmpty()) Text(p.handles.joinToString("  ") { "@$it" })
        p.about?.takeIf(String::isNotBlank)?.let { Text(it) }
        if (p.restrictedDetails) Text("Full details aren't available to this session.", style = MaterialTheme.typography.bodySmall)
        val avatar = p.avatar
        if (avatar != null) PhotoViewer(api, port.accountId, avatar, "Profile picture")
        if (p.canListPhotos && p.userId != null) UserGallery(api, port.accountId, p.userId)
        if (p.commands.isNotEmpty()) {
            Text("Bot commands", style = MaterialTheme.typography.titleMedium)
            p.commands.forEach { Text(it) }
        }
        if (p.own) {
            Button(onClick = { runAction { val (id,title) = api.saved(); open(id,title) } }, enabled = !busy) { Text("Open Saved Messages") }
            OutlinedButton(onClick = { editor = Editor.Name(p.firstName, p.lastName) }, enabled = !busy) { Text("Edit my name") }
            if (!p.restrictedDetails) OutlinedButton(onClick = { editor = Editor.Bio(p.about.orEmpty()) }, enabled = !busy) { Text("Edit my bio") }
            PrivacyPanel(api)
            DevicesPanel(api)
        }
        if (p.canEditDescription && p.chatId != null) OutlinedButton(onClick = { editor = Editor.Description(p.chatId, p.about.orEmpty()) }, enabled = !busy) {
            Text("Edit ${p.kind.lowercase()} description")
        }
        if (p.editableBot && p.userId != null) OutlinedButton(onClick = {
            runAction { editor = Editor.Bot(p.userId, api.botDefaultDescription(p.userId)) }
        }, enabled = !busy) { Text("Edit default bot description") }
        TextButton(onClick = { status = null; revision++ }, enabled = !busy) { Text("Refresh profile") }
    }
    editor?.let { target ->
        key(target) {
            var first by remember { mutableStateOf(target.text) }
            var last by remember { mutableStateOf((target as? Editor.Name)?.last.orEmpty()) }
            AlertDialog(onDismissRequest = { if (!busy) editor = null }, title = { Text(target.heading) }, text = {
                Column {
                    OutlinedTextField(first, { first = it }, label = { Text(if (target is Editor.Name) "First name" else target.heading) }, singleLine = target is Editor.Name || target is Editor.Bio)
                    if (target is Editor.Name) OutlinedTextField(last, { last = it }, label = { Text("Last name") }, singleLine = true)
                    status?.let { Text(it) }
                }
            }, dismissButton = { TextButton({ editor = null }, enabled = !busy) { Text("Cancel") } },
                confirmButton = { Button({
                    runAction {
                        when (target) {
                            is Editor.Name -> api.rename(first, last)
                            is Editor.Bio -> api.bio(first)
                            is Editor.Description -> api.description(target.id, first)
                            is Editor.Bot -> api.editBot(target.id, target.text, first)
                        }
                        editor = null; status = "Saved on Telegram."; revision++
                    }
                }, enabled = !busy) { Text("Save on Telegram") } })
        }
    }
}
private sealed class Editor(val text: String, val heading: String) {
    class Name(first: String, val last: String) : Editor(first,"Edit name")
    class Bio(bio: String) : Editor(bio,"Edit bio")
    class Description(val id: Long, value: String) : Editor(value,"Edit chat description")
    class Bot(val id: Long, value: String) : Editor(value,"Default bot description")
}

@Composable
private fun UserGallery(api: TelegramProfiles, account: String, userId: Long) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf<PhotoPage?>(null) }
    var index by remember { mutableIntStateOf(0) }
    var offsets by remember { mutableStateOf(listOf(0)) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun request(offset: Int, trail: List<Int>, selectLast: Boolean = false) {
        if (busy) return
        busy = true; error = null
        scope.launch { try {
            val result = api.photos(userId, offset)
            page = result; offsets = trail; index = if (selectLast) maxOf(0, result.files.lastIndex) else 0
        } catch (e: ProfileFailure) { error = e.explanation } finally { busy = false } }
    }
    error?.let { Text(it) }
    val p = page
    if (p == null) {
        OutlinedButton({ request(0,listOf(0)) }, enabled = !busy) { Text("Browse visible profile photos") }
    } else {
        val f = p.files.getOrNull(index)
        if (f == null) Text("No visible gallery photo on this page.")
        else key(f.id) { PhotoViewer(api, account, f, "Gallery photo ${index+1}") }
        Row {
            TextButton({ if (index > 0) index-- else { val previous = offsets.dropLast(1); request(previous.last(), previous, true) } },
                enabled = !busy && (index > 0 || offsets.size > 1)) { Text("Previous") }
            TextButton({ if (index < p.files.lastIndex) index++ else p.nextOffset?.let { request(it, offsets + it) } },
                enabled = !busy && (index < p.files.lastIndex || p.nextOffset != null)) { Text("Next") }
        }
    }
}

@Composable
private fun PhotoViewer(api: TelegramProfiles, account: String, image: TdApi.File, label: String) {
    val context = LocalContext.current
    var attempt by remember(image.id) { mutableIntStateOf(if (image.local?.isDownloadingCompleted == true) 1 else 0) }
    var error by remember(image.id) { mutableStateOf<String?>(null) }
    var loading by remember(image.id) { mutableStateOf(false) }
    var bitmap by remember(image.id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(image.id, attempt) {
        if (attempt == 0) return@LaunchedEffect
        loading = true; error = null
        try {
            val downloaded = api.image(image)
            bitmap = withContext(Dispatchers.IO) {
                val base = File(context.noBackupFilesDir, "telegram-accounts/$account/media")
                safePhoto(base, downloaded.local?.path.orEmpty())?.let {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(it.path, options)
                    var sample = 1
                    while (maxOf(options.outWidth, options.outHeight) / sample > 768) sample *= 2
                    BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                }
            }
            if (bitmap == null) error = "Photo unavailable."
        } catch (e: ProfileFailure) { error = e.explanation } catch (_: IOException) { error = "Photo unavailable." }
        finally { loading = false }
    }
    bitmap?.let { Image(it, label, Modifier.fillMaxWidth().heightIn(max = 240.dp), contentScale = ContentScale.Fit) }
    if (bitmap == null) {
        error?.let { Text(it) }
        TextButton({ attempt++ }, enabled = !loading) { Text(if (loading) "Loading photo…" else "Show $label") }
    }
}

@Composable
private fun PrivacyPanel(api: TelegramProfiles) {
    var selected by remember { mutableStateOf<PrivacyKey?>(null) }
    var previous by remember { mutableStateOf<Audience?>(null) }
    var chosen by remember { mutableStateOf<Audience?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Text("Who can see my…", style = MaterialTheme.typography.titleMedium)
    PrivacyKey.entries.forEach { field ->
        TextButton({
            selected = field; chosen = null; previous = null; error = null
            busy = true
            scope.launch { try { previous = api.privacy(field) } catch(e: ProfileFailure) { error = e.explanation } finally { busy = false } }
        }, enabled = !busy) { Text(field.label) }
    }
    val field = selected ?: return
    AlertDialog(onDismissRequest = { if (!busy) selected = null }, title = { Text(field.label) }, text = {
        Column {
            error?.let { Text(it) }
            val current = previous
            if (current == null && busy) Text("Reading Telegram settings…")
            if (current != null) Text("Current audience: ${current.label}")
            if (current == Audience.CUSTOM) Text("These rules include exceptions. This editor leaves them unchanged.")
            if (current != null && current != Audience.CUSTOM) {
                Audience.entries.filter { it != Audience.CUSTOM }.forEach { a ->
                    TextButton({ chosen = a }, enabled = !busy && a != current) {
                        Text(if (chosen == a) "Selected: ${a.label}" else a.label)
                    }
                }
            }
        }
    }, dismissButton = { TextButton({ selected = null }, enabled = !busy) { Text("Close") } },
    confirmButton = { val from = previous; val to = chosen
        if (from != null && to != null) Button({
            busy = true; error = null
            scope.launch { try { api.setPrivacy(field,from,to); selected = null } catch(e: ProfileFailure) { error = e.explanation; chosen = null; previous = null } finally { busy = false } }
        }, enabled = !busy) { Text("Set to ${to.label}") }
    })
}

@Composable
private fun DevicesPanel(api: TelegramProfiles) {
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<DeviceSession>?>(null) }
    var selected by remember { mutableStateOf<DeviceSession?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun launch(task: suspend () -> Unit) {
        if (busy) return
        busy = true; error = null
        scope.launch { try { task() } catch (e: ProfileFailure) { error = e.explanation } finally { busy = false } }
    }
    OutlinedButton({ launch { sessions = api.devices() } }, enabled = !busy) { Text("View active Telegram sessions") }
    error?.let { Text(it) }
    sessions?.forEach { s ->
        if (s.current) Text("${s.title} (this session)")
        else TextButton({ selected = s }, enabled = !busy) { Text("End session: ${s.title}") }
    }
    selected?.let { s ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("End this Telegram session?") },
            text = { Text("This signs out ${s.title}. It will need to sign in again.") },
            dismissButton = { TextButton({ selected = null }) { Text("Cancel") } },
            confirmButton = { Button({ selected = null; launch { api.terminate(s.id); sessions = api.devices() } }) { Text("End session") } })
    }
}
