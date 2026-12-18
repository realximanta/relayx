package com.relayx.app.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.relayx.app.links.safebrowser.SafeLinks
import com.relayx.app.links.safebrowser.messageLinks
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.relayx.app.messaging.*
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

private fun rich(row: ThreadMessage): TdApi.FormattedText? = when (val content = row.content) {
    is TdApi.MessageText -> content.text
    is TdApi.MessagePhoto -> content.caption
    is TdApi.MessageVideo -> content.caption
    is TdApi.MessageDocument -> content.caption
    is TdApi.MessageVoiceNote -> content.caption
    is TdApi.MessageAudio -> content.caption
    else -> null
}

internal fun neutralExcerpt(row: ThreadMessage): String {
    if (row.source.selfDestructType != null || row.source.restrictionInfo != null) return "Restricted message"
    val text = rich(row)
    if (text?.entities.orEmpty().any { it.type is TdApi.TextEntityTypeSpoiler }) return "Message contains a spoiler"
    return row.text.take(120).ifBlank { row.kind.name.lowercase().replaceFirstChar { it.uppercase() } }
}

/** TDLib offsets and Kotlin strings both count UTF-16 code units. Spoilers stay out of the
 * semantics tree too; not simply drawn in the background color. Unicode stays untouched. */
@Composable
internal fun FormattedBody(row: ThreadMessage) {
    if (row.source.selfDestructType != null || row.source.restrictionInfo != null) {
        Text("This message is unavailable."); return
    }
    val value = rich(row)
    if (value == null) { if (row.text.isNotBlank()) Text(row.text); return }
    var revealed by remember(row.id, value.text) { mutableStateOf(false) }
    val spoiler = value.entities.orEmpty().any { it.type is TdApi.TextEntityTypeSpoiler }
    if (spoiler && !revealed) {
        OutlinedButton(onClick = { revealed = true }) { Text("Reveal spoiler text") }
        return
    }
    if (value.text.isNotEmpty()) Text(remember(value) {
        buildAnnotatedString {
            append(value.text)
            value.entities.orEmpty().forEach { ent ->
                val start = ent.offset
                val end = start.toLong() + ent.length
                if (start >= 0 && end in (start.toLong() + 1)..value.text.length.toLong()) {
                    val style = when (ent.type) {
                        is TdApi.TextEntityTypeBold -> SpanStyle(fontWeight = FontWeight.Bold)
                        is TdApi.TextEntityTypeItalic -> SpanStyle(fontStyle = FontStyle.Italic)
                        is TdApi.TextEntityTypeCode, is TdApi.TextEntityTypePre, is TdApi.TextEntityTypePreCode -> SpanStyle(fontFamily = FontFamily.Monospace)
                        is TdApi.TextEntityTypeUnderline -> SpanStyle(textDecoration = TextDecoration.Underline)
                        is TdApi.TextEntityTypeStrikethrough -> SpanStyle(textDecoration = TextDecoration.LineThrough)
                        else -> null
                    }
                    style?.let { addStyle(it, start, end.toInt()) }
                }
            }
        }
    })
    val context = LocalContext.current
    remember(value) { messageLinks(value).mapNotNull { raw -> SafeLinks.label(raw)?.let { raw to it } }.take(8) }
        .forEach { (raw, label) -> TextButton(onClick = { SafeLinks.show(context, raw) }) { Text("Open: $label") } }
}

@Composable
internal fun ThreadSearch(thread: MessageThread, onError: (String) -> Unit) {
    // Explicit search avoids transmitting transient keystrokes to Telegram.
    var query by remember { mutableStateOf("") }
    var submitted by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<ThreadMessage>>(emptyList()) }
    var next by remember { mutableLongStateOf(0L) }
    var loading by remember { mutableStateOf(false) }
    var finished by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun load(more: Boolean) {
        if (loading) return
        val term = if (more) submitted else query.trim()
        if (term.isEmpty()) return
        if (!more) { hits = emptyList(); next = 0; submitted = term; finished = false }
        val from = if (more) next else 0
        loading = true
        scope.launch {
            try {
                safelyThread(onError) {
                    val page = thread.search(term, from)
                    hits = (hits + page.messages).distinctBy { it.id }
                    next = if (page.next != from) page.next else 0
                    finished = true
                }
            } finally { loading = false }
        }
    }
    OutlinedTextField(query, { query = it }, enabled = !loading, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text("Search messages in this chat") })
    Button(onClick = { load(false) }, enabled = !loading && query.isNotBlank()) { Text("Find messages") }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (finished && !loading) Text(if (hits.isEmpty()) "No matches for “$submitted”." else "${hits.size} results loaded for “$submitted”.")
    LazyColumn(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 16.dp)) {
        items(hits, key = { it.id }) { row -> ListItem(headlineContent = { Text(neutralExcerpt(row)) },
            supportingContent = { Text(if (row.outgoing) "You" else "Sender ${row.sender}") }) }
        if (next != 0L) item { TextButton(onClick = { load(true) }, enabled = !loading) { Text("More matches") } }
    }
}

@Composable
internal fun ThreadActions(
    thread: MessageThread, row: ThreadMessage, canSend: Boolean, allowReactions: Boolean,
    onReply: () -> Unit, onEdit: () -> Unit, onDismiss: () -> Unit, onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var rights by remember(row.id) { mutableStateOf<MessageRights?>(null) }
    var reactions by remember(row.id) { mutableStateOf<List<String>>(emptyList()) }
    var disclosure by remember(row.id) { mutableStateOf("") }
    var destination by remember(row.id) { mutableStateOf("") }
    var working by remember(row.id) { mutableStateOf(false) }
    var error by remember(row.id) { mutableStateOf<String?>(null) }
    var attempt by remember(row.id) { mutableIntStateOf(0) }
    LaunchedEffect(thread, row.id, attempt) {
        error = null
        safelyThread({ error = it }) { rights = thread.permissions(row.id) }
    }
    fun action(work: suspend () -> Unit) {
        if (working) return
        working = true
        scope.launch { try { if (safelyThread({ error = it }, work)) onDismiss() } finally { working = false } }
    }
    AlertDialog(onDismissRequest = { if (!working) onDismiss() }, title = { Text("Message actions") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 410.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error); TextButton(onClick = { attempt++ }) { Text("Check again") } }
                if (rights == null && error == null) Text("Checking what Telegram allows…")
                val p = rights
                if (p != null) {
                    if (canSend && p.reply) TextButton(enabled = !working, onClick = onReply) { Text("Reply") }
                    if (p.edit && row.kind == MessageKind.TEXT && row.sending == Delivery.SENT) TextButton(enabled = !working, onClick = onEdit) { Text("Edit text") }
                    if (p.forward && row.sending == Delivery.SENT) TextButton(enabled = !working, onClick = { disclosure = "forward" }) { Text("Forward") }
                    if (p.deleteForSelf) TextButton(enabled = !working, onClick = { disclosure = "self" }) { Text("Delete for me") }
                    if (p.deleteForAll) TextButton(enabled = !working, onClick = { disclosure = "all" }) { Text("Delete for everyone") }
                    if (row.canRetry && row.sending == Delivery.FAILED) TextButton(enabled = !working, onClick = { action { thread.retry(row.id) } }) { Text("Retry failed send") }
                    if (allowReactions && row.sending == Delivery.SENT) TextButton(enabled = !working, onClick = {
                        disclosure = "reactions"; working = true
                        scope.launch { try { safelyThread({ error = it }) { reactions = thread.availableReactions(row.id) } } finally { working = false } }
                    }) { Text("Reactions") }
                    if (disclosure == "reactions" && !working) {
                        val choices = (row.reactions.filter { it.chosen }.map { it.emoji } + reactions).distinct()
                        if (choices.isEmpty()) Text("No available emoji reactions.")
                        choices.forEach { emoji ->
                            val chosen = row.reactions.any { it.emoji == emoji && it.chosen }
                            TextButton(onClick = { action { thread.react(row.id, emoji, !chosen) } }) {
                                Text((if (chosen) "Remove " else "React ") + emoji)
                            }
                        }
                    }
                    if (disclosure == "forward") {
                        OutlinedTextField(destination, { destination = it }, label = { Text("Destination chat ID") },
                            supportingText = { Text("Use the numeric ID from a chat in this account.") }, singleLine = true)
                        Button(enabled = destination.toLongOrNull()?.let { it != 0L && it != row.chatId } == true && !working,
                            onClick = { destination.toLongOrNull()?.let { id -> action { thread.forward(row.id, id) } } }) { Text("Confirm forward") }
                    }
                    if (disclosure == "self" || disclosure == "all") {
                        val everyone = disclosure == "all"
                        Text(if (everyone) "Permanently delete this message for everyone?" else "Permanently delete this message for you?")
                        Button(enabled = !working, onClick = { action { thread.delete(row.id, everyone) } }) { Text("Confirm deletion") }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = onDismiss, enabled = !working) { Text("Close") } })
}
