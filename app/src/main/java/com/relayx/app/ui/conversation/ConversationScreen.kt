package com.relayx.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.relayx.app.auth.AccountSessionPort
import com.relayx.app.media.AttachmentComposer
import com.relayx.app.media.MessageAttachment
import com.relayx.app.messaging.*
import com.relayx.app.wallpaper.WallpaperBackdrop
import com.relayx.app.wallpaper.WallpaperChooser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import org.drinkless.tdlib.TdApi
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Never use rememberSaveable for message bodies, drafts, search terms or account data. */
@Composable
internal fun ConversationScreen(accountId: String, port: AccountSessionPort, chatId: Long, title: String, initiallyOffline: Boolean = false, onProfile: (() -> Unit)? = null, onBack: () -> Unit) {
    if (accountId != port.accountId) return
    key(accountId, port, chatId) { ThreadBody(port, chatId, title, initiallyOffline, onProfile, onBack) }
}

internal suspend fun safelyThread(onError: (String) -> Unit, work: suspend () -> Unit): Boolean =
    try { work(); true } catch (e: CancellationException) { throw e }
    catch (e: MessageActionException) { onError(e.message ?: "Telegram could not complete the request."); false }
    catch (_: Exception) { onError("The request could not be completed. Check your connection and try again."); false }

@Composable
private fun ThreadBody(port: AccountSessionPort, chatId: Long, title: String, initiallyOffline: Boolean, onProfile: (() -> Unit)?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    val thread = remember(attempt) { MessageThread(port, chatId, scope, initiallyOffline = initiallyOffline) }
    val away by thread.awayFromLatest.collectAsState()
    val state by thread.state.collectAsState()
    val visible = privateConversationIsVisible()
    var notice by remember { mutableStateOf<String?>(null) }
    var startFailed by remember { mutableStateOf(false) }
    var syncFailed by remember { mutableStateOf(false) }
    var sponsorVersion by remember { mutableIntStateOf(0) }
    val onError: (String) -> Unit = { notice = it }
    DisposableEffect(thread) { onDispose { thread.close() } }
    LaunchedEffect(thread) {
        val opened = safelyThread(onError) { thread.open() }
        startFailed = !opened && thread.state.value.chat == null
        syncFailed = !opened && !startFailed
    }
    val chat = state.chat
    val sponsor by produceState<SponsorGate>(SponsorGate.Loading, chat?.id, sponsorVersion) {
        value = SponsorGate.Loading
        if (chat != null) value = try { loadSponsorGate(port, chat) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { SponsorGate.Blocked("Couldn’t verify sponsored content for this chat.") }
    }
    var search by remember { mutableStateOf(false) }
    var wallpaper by remember { mutableStateOf(false) }
    var action by remember { mutableStateOf<ThreadMessage?>(null) }
    val knownSenders = remember { mutableStateMapOf<Long, String>() }
    var reply by remember { mutableStateOf<ThreadMessage?>(null) }
    var editing by remember { mutableStateOf<ThreadMessage?>(null) }
    var composer by remember { mutableStateOf("") }
    var savedUnsent by remember { mutableStateOf("") }
    var attaching by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var stickers by remember { mutableStateOf(false) }
    var extras by remember { mutableStateOf(false) }
    var typingEpoch by remember { mutableIntStateOf(0) }
    var markdown by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    val timeline = remember(state.messages, sponsor) {
        (sponsor as? SponsorGate.Ready)?.let { rowsForTimeline(state.messages, it) }.orEmpty()
    }
    // Only actual on-screen ordinary messages count as read. Ads must be FULLY visible.
    val currentTimeline by rememberUpdatedState(timeline)
    LaunchedEffect(thread, sponsor, visible, search, action, startFailed) {
        if (!visible || search || action != null || startFailed || sponsor !is SponsorGate.Ready) return@LaunchedEffect
        snapshotFlow {
            val layout = list.layoutInfo
            layout.visibleItemsInfo.mapNotNull { item ->
                val row = currentTimeline.getOrNull(item.index)?.takeIf { it.key == item.key } ?: return@mapNotNull null
                when (row) {
                    is TimelineItem.Message -> if (row.message.sending == Delivery.SENT) false to row.message.id else null
                    is TimelineItem.Ad -> if (item.offset >= layout.viewportStartOffset &&
                        item.offset + item.size <= layout.viewportEndOffset) true to row.ad.messageId else null
                }
            }.distinct()
        }.distinctUntilChanged().collect { rows ->
            val ordinary = rows.filterNot { it.first }.map { it.second }
            if (ordinary.isNotEmpty()) safelyThread(onError) { thread.read(ordinary.toLongArray()) }
            val sponsoredIds = rows.filter { it.first }.map { it.second }
            if (sponsoredIds.isNotEmpty()) {
                val ack = port.answer(TdApi.ViewMessages(chatId, sponsoredIds.toLongArray(), TdApi.MessageSourceChatHistory(), false))
                if (ack !is TdApi.Ok) onError("Telegram could not record the sponsored message view.")
            }
        }
    }
    var lastTyping by remember { mutableLongStateOf(0L) }
    LaunchedEffect(typingEpoch, visible) {
        if (typingEpoch == 0 || !visible || !state.canSendText) return@LaunchedEffect
        if (composer.isBlank()) {
            if (lastTyping != 0L) safelyThread({}) { thread.typing(false) }
            lastTyping = 0
        } else {
            val now = android.os.SystemClock.elapsedRealtime()
            if (lastTyping == 0L || now - lastTyping >= 3500) {
                lastTyping = now
                safelyThread({}) { thread.typing(true) }
            }
            delay(4200)
            safelyThread({}) { thread.typing(false) }
            lastTyping = 0
        }
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("Back") }
            if (onProfile == null) {
                Text(title.ifBlank { "Conversation" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleLarge)
            } else TextButton(onClick = onProfile, modifier = Modifier.weight(1f)) {
                Text(title.ifBlank { "Conversation" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = { wallpaper = true }) { Text("Wallpaper") }
            if (sponsor is SponsorGate.Ready) TextButton(onClick = { search = !search }) {
                Text(if (search) "Close search" else "Search")
            }
        }
        notice?.let { text ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { notice = null }) { Text("Dismiss") }
            }
        }
        if (startFailed) {
            Text("Couldn’t open this conversation.")
            OutlinedButton(onClick = { startFailed = false; notice = null; attempt++ }) { Text("Retry") }
            return@Column
        }
        when (val gate = sponsor) {
            SponsorGate.Loading -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text("Opening conversation…"); return@Column }
            is SponsorGate.Blocked -> { Text(gate.reason); OutlinedButton(onClick = { sponsorVersion++ }) { Text("Retry") }; return@Column }
            is SponsorGate.Ready -> Unit
        }
        if (search) {
            ThreadSearch(thread, onError)
            return@Column
        }
        if (syncFailed) {
            Text("Showing available messages. Synchronization didn’t finish.", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { scope.launch { syncFailed = !safelyThread(onError) { thread.open() } } }) { Text("Retry synchronization") }
        }
        if (away) TextButton(onClick = { scope.launch { safelyThread(onError) { thread.latest(); list.scrollToItem(0) } } }) { Text("Back to latest") }
        if (state.messages.isEmpty() && state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.messages.isEmpty() && !state.loading && !state.hasOlder) Text("No messages in this chat yet.")
        Box(Modifier.weight(1f).fillMaxWidth()) {
            WallpaperBackdrop(port.accountId, chatId, Modifier.matchParentSize())
            LazyColumn(Modifier.fillMaxSize(), state = list, reverseLayout = true, verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(timeline, key = { it.key }) { row ->
                when (row) {
                    is TimelineItem.Ad -> SponsoredCard(port, chatId, row.ad) { sponsorVersion++ }
                    is TimelineItem.Message -> ThreadBubble(port, knownSenders, row.message, state.readOutboxThrough) { action = row.message }
                }
            }
            if (state.hasOlder) item(key = "older") {
                TextButton(onClick = { scope.launch { safelyThread(onError) { thread.older() } } }, enabled = !state.loading) {
                    Text(if (state.loading) "Loading messages…" else "Load earlier messages")
                }
            }
        }
        }
        Text("Chat ID: $chatId", style = MaterialTheme.typography.labelSmall)
        if (state.typing) Text("Typing…", style = MaterialTheme.typography.labelMedium)
        reply?.let { Text("Replying to: " + neutralExcerpt(it), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (editing != null || reply != null) Row(verticalAlignment = Alignment.CenterVertically) {
            if (editing != null) Text("Editing message")
            TextButton(enabled = !publishing, onClick = {
                if (editing != null) composer = savedUnsent
                editing = null; reply = null
            }) { Text("Cancel") }
        }
        if (state.canSendText || editing != null) {
            OutlinedTextField(composer, { composer = it; typingEpoch++ }, enabled = !publishing,
                label = { Text(if (editing != null) "Edit message" else "Message") },
                modifier = Modifier.fillMaxWidth(), maxLines = 4)
        } else Text("You can’t send text in this conversation.", style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            if (chat != null && editing == null) TextButton(onClick = { attaching = !attaching }) { Text(if (attaching) "Close attachments" else "Attach") }
            if (state.canSendText || editing != null) {
                TextButton(onClick = { extras = !extras }) { Text("Tools") }
                Button(enabled = composer.isNotBlank() && !publishing, onClick = {
                    val text = composer
                    val edit = editing
                    publishing = true
                    scope.launch {
                        try {
                            val accepted = safelyThread(onError) {
                                if (edit == null) thread.send(text, reply?.id, markdown) else thread.edit(edit.id, text, markdown)
                            }
                            if (accepted) {
                                if (edit != null) composer = savedUnsent else composer = ""
                                reply = null; editing = null; extras = false; markdown = false; typingEpoch++
                                if (edit == null) list.scrollToItem(0)
                            }
                        } finally { publishing = false }
                    }
                }) { Text(if (publishing) "Working…" else if (editing != null) "Save edit" else "Send") }
            }
        }
        if (extras) {
            if (editing == null && chat?.permissions?.canSendOtherMessages == true)
                TextButton(onClick = { stickers = true }) { Text("Installed stickers & custom emoji") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = markdown, onCheckedChange = { markdown = it })
                Text("Markdown formatting")
            }
            if (markdown) Text("Use *bold*, _italic_ or `code`. Telegram checks the formatting.", style = MaterialTheme.typography.bodySmall)
            com.relayx.app.ui.settings.QuickEmojiBar(enabled = !publishing) { emoji ->
                composer += emoji
                typingEpoch++
            }
        }
        if (attaching && chat != null) AttachmentComposer(port, chatId, reply?.id)
    }
    if (wallpaper) AlertDialog(onDismissRequest = { wallpaper = false }, title = { Text("Chat wallpaper") },
        text = { WallpaperChooser(port.accountId, chatId) },
        confirmButton = { TextButton(onClick = { wallpaper = false }) { Text("Done") } })
    if (stickers) ThreadStickers(port, chatId, reply?.id) { stickers = false }
    action?.let { msg ->
        ThreadActions(thread, msg, canSend = state.canSendText, allowReactions = chat?.permissions?.canReactToMessages == true,
            onReply = { if (editing != null) composer = savedUnsent; reply = msg; editing = null; action = null },
            onEdit = { if (editing == null) savedUnsent = composer; composer = msg.text; editing = msg; markdown = false; reply = null; action = null },
            onDismiss = { action = null }, onError = onError)
    }
}

@Composable
private fun ThreadBubble(port: AccountSessionPort, names: MutableMap<Long, String>, row: ThreadMessage, read: Long, onActions: () -> Unit) {
    LaunchedEffect(port, row.sender) {
        if (!row.outgoing && row.sender !in names && row.sender != 0L) {
            names[row.sender] = "Sender " + row.sender
            val sender = row.source.senderId
            val label = when (sender) {
                is TdApi.MessageSenderUser -> (port.answer(TdApi.GetUser(sender.userId)) as? TdApi.User)?.let { listOfNotNull(it.firstName, it.lastName).filter(String::isNotBlank).joinToString(" ") }
                is TdApi.MessageSenderChat -> (port.answer(TdApi.GetChat(sender.chatId)) as? TdApi.Chat)?.title
                else -> null
            }
            if (!label.isNullOrBlank()) names[row.sender] = label
        }
    }
    val dateFormat = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault()) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (row.outgoing) Arrangement.End else Arrangement.Start) {
        Surface(modifier = Modifier.fillMaxWidth(.9f), shape = MaterialTheme.shapes.large, color = if (row.outgoing)
            MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(if (row.outgoing) "You" else row.source.authorSignature.orEmpty().ifBlank { names[row.sender] ?: "Sender " + row.sender },
                    style = MaterialTheme.typography.labelMedium)
                if (row.replyTo != null) Text("Reply to message " + row.replyTo, style = MaterialTheme.typography.labelSmall)
                if (row.source.selfDestructType != null || row.source.restrictionInfo != null) {
                    Text("This content isn’t available in this client.")
                } else {
                    FormattedBody(row)
                    MessageAttachment(port, row.source, row.content)
                    if (row.reactions.isNotEmpty()) Text(
                        row.reactions.joinToString("   ") { "${it.emoji} ${it.count}" + if (it.chosen) " (you)" else "" },
                        style = MaterialTheme.typography.labelMedium)
                    TextButton(onClick = onActions) { Text("Message actions") }
                }
                val delivery = when {
                    !row.outgoing -> ""
                    row.sending == Delivery.FAILED -> " · Failed"
                    row.sending == Delivery.PENDING -> " · Pending"
                    read >= row.id -> " · Read"
                    else -> " · Sent"
                }
                Text(dateFormat.format(Instant.ofEpochSecond(row.timestamp.toLong())) + (if (row.edited) " · Edited" else "") + delivery,
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
