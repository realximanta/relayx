package com.relayx.app.messaging

import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * One instance for one selected account and one visible chat. Invoke on the main dispatcher, just
 * like AccountSessionPort. No chat content is logged, persisted here or shared between accounts.
 */
internal class MessageThread(
    private val session: AccountSessionPort,
    private val chatId: Long,
    private val scope: CoroutineScope,
    initiallyOffline: Boolean = false
) {
    private val mutable = MutableStateFlow(ThreadState())
    val state = mutable.asStateFlow()
    private val rows = sortedMapOf<Long, ThreadMessage>()
    private var observer: AutoCloseable? = null
    private var openRequested = false
    private var disposed = false
    private var historyCursor = 0L
    private val typists = mutableMapOf<Long,Job>()
    private var lastTypingNanos: Long? = null
    private var permissionOverride: TdApi.ChatPermissions? = null
    private val superseded = LinkedHashSet<Long>()
    private val localSnapshotIds = mutableSetOf<Long>()
    private val pending = mutableSetOf<CancellableContinuation<*>>()
    private val historical = MutableStateFlow(false)
    val awayFromLatest = historical.asStateFlow()
    private var snapshotInvalid = false
    private var cacheOnly = initiallyOffline
    private var stopRemoteHistory: (() -> Unit)? = null

    private companion object {
        const val MAX_ROWS = 300
        const val MAX_REPLAY = 128
        const val MAX_TYPISTS = 32
    }
    private val historyUpdates = mutableListOf<TdApi.Object>()
    private var fetchingHistory = false

    private fun reject(reason: String): Nothing = throw MessageActionException(reason)
    private fun requireLive() {
        if (disposed) throw CancellationException("Conversation was closed.")
    }

    private suspend inline fun <reified T : TdApi.Object> call(request: TdApi.Function<T>): T {
        requireLive()
        var waiter: CancellableContinuation<T>? = null
        val remoteHistory = request is TdApi.GetChatHistory && !request.onlyLocal
        val result: T = try {
            suspendCancellableCoroutine { continuation ->
                waiter = continuation
                pending.add(continuation)
                if (remoteHistory) stopRemoteHistory = {
                    if (continuation.isActive) continuation.resumeWithException(
                        MessageActionException("Offline; showing cached messages."))
                }
                session.send(request) { response ->
                    if (!continuation.isActive) return@send
                    when {
                        disposed -> continuation.cancel(CancellationException("Conversation was closed."))
                        response is T -> continuation.resume(response)
                        response is TdApi.Error -> continuation.resumeWithException(
                            MessageActionException(when (response.code) {
                                400 -> "Telegram rejected that action for this message or chat."
                                401 -> "Sign in to this account again."
                                403 -> "Telegram does not allow this action here."
                                404 -> "The chat or message is no longer available."
                                429 -> "Telegram is limiting requests. Please wait before trying again."
                                else -> "Telegram could not complete this request (code ${response.code})."
                            }))
                        else -> continuation.resumeWithException(MessageActionException("Unexpected Telegram response."))
                    }
                }
            }
        } finally {
            waiter?.let(pending::remove)
            if (remoteHistory) stopRemoteHistory = null
        }
        // Resumption can be queued when the user switches accounts or leaves the screen.
        requireLive()
        return result
    }

    suspend fun open() {
        requireLive()
        if (observer == null) observer = session.observe(::onUpdate)
        if (!openRequested) {
            // TDLib processes requests in order. A close during this suspension must still send CloseChat.
            openRequested = true
            try { call(TdApi.OpenChat(chatId)) }
            catch (failure: Exception) { if (!disposed && failure !is CancellationException) openRequested = false; throw failure }
        }
        val chat = call(TdApi.GetChat(chatId))
        mutable.value = state.value.copy(chat = chat,
            readOutboxThrough = maxOf(state.value.readOutboxThrough, chat.lastReadOutboxMessageId),
            canSendText = (permissionOverride ?: chat.permissions)?.canSendBasicMessages == true)
        if (rows.isEmpty() && !fetchingHistory) page(0, true)
        if (!fetchingHistory && !cacheOnly) page(0, false)
    }

    /** Call even if opening failed or the active account is changing. No network work on disposal except CloseChat. */
    fun close() {
        if (disposed) return
        disposed = true
        pending.toList().forEach { it.cancel(CancellationException("Conversation was closed.")) }
        pending.clear()
        observer?.close()
        observer = null
        if (openRequested) session.send(TdApi.CloseChat(chatId)) {}
        typists.values.forEach { it.cancel() }
        typists.clear()
        rows.clear()
        historyUpdates.clear()
        superseded.clear()
        localSnapshotIds.clear()
        historical.value = false
        permissionOverride = null
        mutable.value = ThreadState()
    }

    suspend fun older() {
        if (!state.value.hasOlder || fetchingHistory) return
        val cursor = historyCursor
        page(cursor, true)
        if (!cacheOnly) page(cursor, false)
    }

    /** Read around the latest messages again instead of retaining everything scrolled past. */
    suspend fun latest() {
        requireLive()
        if (fetchingHistory || !historical.value) return
        historical.value = false
        rows.clear()
        localSnapshotIds.clear()
        historyCursor = 0
        mutable.value = state.value.copy(messages = emptyList(), hasOlder = true)
        page(0, true)
        if (!cacheOnly) page(0, false)
    }

    private suspend fun page(cursor: Long, local: Boolean) {
        requireLive()
        fetchingHistory = true
        snapshotInvalid = false
        historyUpdates.clear()
        mutable.value = state.value.copy(loading = true)
        try {
            val found = call(TdApi.GetChatHistory(chatId, cursor, 0, 50, local)).messages.orEmpty()
            // If an exceptional burst would exceed the replay budget, discard the entire
            // stale page (never resurrect a deleted message). The user can retry normally.
            if (snapshotInvalid) reject("This conversation changed quickly. Retry loading history.")
            val valid = found.filterNotNull().filter { it.chatId == chatId && it.id != 0L }
            for (message in valid) {
                val item = message.toThreadMessage()
                if (item == null) {
                    rows.remove(message.id)
                    localSnapshotIds.remove(message.id)
                } else if (item.id !in superseded) {
                    if (local) {
                        if (rows.putIfAbsent(item.id, item) == null) localSnapshotIds.add(item.id)
                    } else if (localSnapshotIds.remove(item.id) || item.id !in rows) {
                        rows[item.id] = item
                    }
                }
            }
            // A native update may precede a response containing older data. Replay ordered changes
            // over the snapshot (including edits/deletes for a row that wasn't loaded at the time).
            historyUpdates.forEach(::applyRowUpdate)
            val next = valid.asSequence().map { it.id }.filter { cursor == 0L || it < cursor }.minOrNull()
            // Preserve a usable cache cursor if the subsequent network lookup fails.
            if (next != null) historyCursor = next
            if (!local || cacheOnly) mutable.value = state.value.copy(hasOlder = next != null)
            trimRows(keepOlder = cursor != 0L || historical.value)
            publishRows()
        } finally {
            historyUpdates.clear()
            fetchingHistory = false
            if (!disposed) mutable.value = state.value.copy(loading = false)
        }
    }

    private fun trimRows(keepOlder: Boolean) {
        var trimmed = false
        while (rows.size > MAX_ROWS) {
            val id = if (keepOlder) rows.lastKey() else rows.firstKey()
            rows.remove(id)
            localSnapshotIds.remove(id)
            trimmed = true
        }
        if (!trimmed) return
        if (keepOlder) historical.value = true
        else {
            historyCursor = rows.firstKey()
            mutable.value = state.value.copy(hasOlder = true)
        }
    }
    private fun publishRows() {
        trimRows(keepOlder = historical.value)
        mutable.value = state.value.copy(messages = rows.values.toList())
    }
    private fun holdOld(id: Long) {
        superseded.add(id)
        if (superseded.size > 2048) superseded.iterator().run { next(); remove() }
        rows.remove(id)
        localSnapshotIds.remove(id)
    }
    private fun replace(m: TdApi.Message) {
        if (m.id in superseded || m.chatId != chatId) return
        val row = m.toThreadMessage()
        if (row == null) rows.remove(m.id) else rows[m.id] = row
    }

    /** Returns true only for row updates for this chat. */
    private fun applyRowUpdate(e: TdApi.Object): Boolean {
        when (e) {
            is TdApi.UpdateNewMessage -> if (e.message.chatId == chatId) replace(e.message) else return false
            is TdApi.UpdateMessageSendSucceeded -> {
                if (e.message.chatId != chatId) return false
                if (e.oldMessageId != e.message.id) holdOld(e.oldMessageId)
                replace(e.message)
            }
            is TdApi.UpdateMessageSendFailed -> {
                if (e.message.chatId != chatId) return false
                if (e.oldMessageId != e.message.id) holdOld(e.oldMessageId)
                replace(e.message)
            }
            is TdApi.UpdateDeleteMessages -> {
                if (e.chatId != chatId) return false
                e.messageIds.forEach { if (e.fromCache) rows.remove(it) else holdOld(it) }
            }
            is TdApi.UpdateMessageContent -> {
                if (e.chatId != chatId) return false
                rows[e.messageId]?.let { old ->
                    val (kind,text) = e.newContent.description()
                    rows[e.messageId] = old.copy(content=e.newContent, kind=kind, text=text)
                }
            }
            is TdApi.UpdateMessageEdited -> {
                if (e.chatId != chatId) return false
                rows[e.messageId]?.let { rows[e.messageId] = it.copy(edited = e.editDate > 0) }
            }
            is TdApi.UpdateMessageInteractionInfo -> {
                if (e.chatId != chatId) return false
                rows[e.messageId]?.let { rows[e.messageId] = it.copy(reactions = e.interactionInfo.reactionCounts()) }
            }
            else -> return false
        }
        return true
    }
    private fun onUpdate(e: TdApi.Object) {
        if (disposed) return
        if (e is TdApi.UpdateConnectionState) {
            when (e.state) {
                is TdApi.ConnectionStateWaitingForNetwork -> {
                    cacheOnly = true
                    stopRemoteHistory?.invoke()
                }
                is TdApi.ConnectionStateReady -> if (cacheOnly) {
                    cacheOnly = false
                    // Offline cache exhaustion is not the end of the server history.
                    mutable.value = state.value.copy(hasOlder = true)
                }
            }
            return
        }
        if (applyRowUpdate(e)) {
            // A live event has stronger freshness than the cache/network snapshot.
            when (e) {
                is TdApi.UpdateNewMessage -> localSnapshotIds.remove(e.message.id)
                is TdApi.UpdateMessageSendSucceeded -> { localSnapshotIds.remove(e.oldMessageId); localSnapshotIds.remove(e.message.id) }
                is TdApi.UpdateMessageSendFailed -> { localSnapshotIds.remove(e.oldMessageId); localSnapshotIds.remove(e.message.id) }
                is TdApi.UpdateDeleteMessages -> e.messageIds.forEach(localSnapshotIds::remove)
                is TdApi.UpdateMessageContent -> localSnapshotIds.remove(e.messageId)
                is TdApi.UpdateMessageEdited -> localSnapshotIds.remove(e.messageId)
                is TdApi.UpdateMessageInteractionInfo -> localSnapshotIds.remove(e.messageId)
            }
            if (fetchingHistory && !snapshotInvalid) {
                if (historyUpdates.size >= MAX_REPLAY) {
                    snapshotInvalid = true
                    historyUpdates.clear()
                } else historyUpdates.add(e)
            }
            publishRows()
            return
        }
        when (e) {
            is TdApi.UpdateChatReadOutbox -> if (e.chatId == chatId)
                mutable.value = state.value.copy(readOutboxThrough = e.lastReadOutboxMessageId)
            is TdApi.UpdateChatPermissions -> if (e.chatId == chatId) {
                permissionOverride = e.permissions
                mutable.value = state.value.copy(canSendText = e.permissions.canSendBasicMessages)
            }
            is TdApi.UpdateChatAction -> if (e.chatId == chatId && e.topicId == null) {
                val id = e.senderId.key()
                typists.remove(id)?.cancel()
                if (e.action is TdApi.ChatActionTyping && typists.size >= MAX_TYPISTS) {
                    typists.remove(typists.keys.first())?.cancel()
                }
                if (e.action is TdApi.ChatActionTyping) typists[id] = scope.launch {
                    delay(6_000)
                    typists.remove(id)
                    if (!disposed) mutable.value = state.value.copy(typing = typists.isNotEmpty())
                }
                mutable.value = state.value.copy(typing = typists.isNotEmpty())
            }
        }
    }

    suspend fun search(query: String, from: Long = 0): SearchPage {
        if (query.isBlank()) return SearchPage(emptyList(), 0)
        val r = call(TdApi.SearchChatMessages(chatId, null, query, null, from, 0, 50, null))
        return SearchPage(r.messages.orEmpty().filterNotNull().filter { it.chatId == chatId }
            .mapNotNull { it.toThreadMessage() }, r.nextFromMessageId)
    }

    private suspend fun input(text: String, markdown: Boolean): TdApi.InputMessageText {
        if (text.isBlank()) reject("Write a message first.")
        val body = if (markdown) call(TdApi.ParseTextEntities(text, TdApi.TextParseModeMarkdown(2)))
            else TdApi.FormattedText(text, emptyArray())
        return TdApi.InputMessageText(body, null, true)
    }
    private suspend fun canSendTextHere() {
        val dest = call(TdApi.GetChat(chatId))
        if (!dest.permissions.canSendBasicMessages) reject("You cannot send text in this chat.")
    }
    suspend fun send(text: String, replyTo: Long? = null, markdown: Boolean = false) {
        val content = input(text, markdown)
        canSendTextHere()
        val reply = replyTo?.let {
            if (!permissions(it).reply) reject("This message cannot be replied to.")
            TdApi.InputMessageReplyToMessage(it, null, 0, "")
        }
        val m = call(TdApi.SendMessage(chatId, null, reply, null, null, content))
        if (m.id !in rows) { replace(m); publishRows() }
    }

    suspend fun permissions(id: Long): MessageRights {
        val p = call(TdApi.GetMessageProperties(chatId, id))
        return MessageRights(p.canBeEdited, p.canBeReplied, p.canBeForwarded &&
            !p.hasProtectedContentByCurrentUser && !p.hasProtectedContentByOtherUser,
            p.canBeDeletedOnlyForSelf, p.canBeDeletedForAllUsers)
    }
    suspend fun edit(id: Long, text: String, markdown: Boolean = false) {
        val content = input(text, markdown)
        if (!permissions(id).edit) reject("This message cannot be edited.")
        if (call(TdApi.GetMessage(chatId, id)).content !is TdApi.MessageText)
            reject("Only text messages can be edited here.")
        call(TdApi.EditMessageText(chatId, id, null, content))
    }
    suspend fun delete(id: Long, forAll: Boolean) {
        val rights = permissions(id)
        if (if (forAll) !rights.deleteForAll else !rights.deleteForSelf)
            reject("You cannot delete this message with that option.")
        call(TdApi.DeleteMessages(chatId, longArrayOf(id), forAll))
    }
    suspend fun forward(id: Long, destination: Long) {
        if (!permissions(id).forward || call(TdApi.GetChat(chatId)).hasProtectedContent)
            reject("Forwarding is not allowed for this message.")
        val dest = call(TdApi.GetChat(destination))
        if (dest.type is TdApi.ChatTypeSecret) reject("Forwarding to secret chats is not supported.")
        val p = dest.permissions ?: reject("Cannot verify permissions for the destination.")
        val allowed = when (call(TdApi.GetMessage(chatId, id)).content) {
            is TdApi.MessageText -> p.canSendBasicMessages
            is TdApi.MessagePhoto -> p.canSendPhotos
            is TdApi.MessageVideo -> p.canSendVideos
            is TdApi.MessageVoiceNote -> p.canSendVoiceNotes
            is TdApi.MessageDocument -> p.canSendDocuments
            is TdApi.MessageAudio -> p.canSendAudios
            is TdApi.MessageSticker, is TdApi.MessageAnimation, is TdApi.MessageAnimatedEmoji -> p.canSendOtherMessages
            else -> false
        }
        if (!allowed) reject("This message cannot be forwarded to that destination.")
        val result = call(TdApi.ForwardMessages(destination, null, chatId, longArrayOf(id), null, false, false))
        if (result.messages.orEmpty().none { it != null }) reject("Telegram did not forward this message.")
    }
    suspend fun availableReactions(id: Long): List<String> {
        val result = call(TdApi.GetMessageAvailableReactions(chatId, id, 8))
        if (result.unavailabilityReason != null) return emptyList()
        return sequenceOf(result.topReactions, result.recentReactions, result.popularReactions)
            .flatMap { it.orEmpty().asSequence() }.filterNot { it.needsPremium }
            .mapNotNull { (it.type as? TdApi.ReactionTypeEmoji)?.emoji }.distinct().toList()
    }
    suspend fun react(id: Long, emoji: String, add: Boolean) {
        val reaction = TdApi.ReactionTypeEmoji(emoji)
        if (add) {
            if (emoji !in availableReactions(id)) reject("This reaction is not available for this message.")
            call(TdApi.AddMessageReaction(chatId,id,reaction,false,true))
        } else call(TdApi.RemoveMessageReaction(chatId,id,reaction))
    }
    suspend fun retry(id: Long) {
        val current = call(TdApi.GetMessage(chatId,id))
        val failed = current.sendingState as? TdApi.MessageSendingStateFailed ?: reject("This message has not failed.")
        if (current.toThreadMessage()?.canRetry != true) reject("This message cannot be resent unchanged.")
        if (failed.retryAfter > 0) reject("Telegram requested a delay before retrying.")
        val result = call(TdApi.ResendMessages(chatId,longArrayOf(id),null,0))
        if (result.messages.orEmpty().none { it != null }) reject("Telegram could not resend this message.")
    }
    suspend fun read(ids: LongArray) {
        // Call only for visible normal rows in a foreground screen. TDLib handles read receipts.
        val visible = ids.distinct().filter { rows.containsKey(it) }
        if (visible.isNotEmpty()) call(TdApi.ViewMessages(chatId,visible.toLongArray(),TdApi.MessageSourceChatHistory(),false))
    }
    suspend fun typing(isTyping: Boolean) {
        val now = System.nanoTime()
        if (isTyping) {
            if (!state.value.canSendText || lastTypingNanos?.let { now - it in 0L until 4_000_000_000L } == true) return
            lastTypingNanos = now
        } else {
            if (lastTypingNanos == null) return
            lastTypingNanos = null
        }
        call(TdApi.SendChatAction(chatId,null,"",if (isTyping) TdApi.ChatActionTyping() else null))
    }
}
