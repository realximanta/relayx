package com.relayx.app.chats.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.TdApi

internal enum class InboxKind { BOT, CHANNEL, PRIVATE, GROUP, UNKNOWN }

internal data class ChatRow(
    val id: Long, val title: String, val username: String? = null,
    val kind: InboxKind = InboxKind.UNKNOWN, val preview: String = "", val unread: Int = 0,
    val markedUnread: Boolean = false, val muted: Boolean = false,
    val mainOrder: Long = 0, val archiveOrder: Long = 0,
    val mainPinned: Boolean = false, val archivePinned: Boolean = false, val isContact: Boolean = false,
)
internal data class DirectoryPage(val loading: Boolean = false, val exhausted: Boolean = false, val error: String? = null)
internal data class DirectoryState(
    val rows: List<ChatRow> = emptyList(), val searchIds: List<Long> = emptyList(),
    val query: String = "", val searching: Boolean = false, val searchError: String? = null,
    val main: DirectoryPage = DirectoryPage(), val archive: DirectoryPage = DirectoryPage(),
)
internal interface ChatDirectorySource {
    val state: StateFlow<DirectoryState>
    fun loadMore(archived: Boolean = false)
    fun search(query: String)
}

/**
 * One instance per native session, attached before the first update. All calls and send
 * callbacks are serialized on the same looper. We never write chat data outside TDLib's
 * per-account encrypted store. Rows are projections, not independent sources of truth.
 */
internal class ChatDirectory(
    private val enqueueSnapshot: (() -> Unit) -> Unit = { it() },
    private val send: (TdApi.Function<*>, (TdApi.Object) -> Unit) -> Unit,
) : ChatDirectorySource {
    private val output = MutableStateFlow(DirectoryState())
    override val state = output.asStateFlow()
    private val records = linkedMapOf<Long, ChatRow>()
    private val peers = mutableMapOf<Long, Peer>()
    private val userChats = mutableMapOf<Long, MutableSet<Long>>()
    private val groupChats = mutableMapOf<Long, MutableSet<Long>>()
    private data class Person(val kind: InboxKind, val username: String?, val isContact: Boolean)
    private data class Peer(val userId: Long? = null, val supergroupId: Long? = null, val kind: InboxKind)
    private val users = mutableMapOf<Long, Person>()
    private val groupNames = mutableMapOf<Long, String?>()
    private val lastIds = mutableMapOf<Long, Long>()
    private val inheritedMute = mutableSetOf<Long>()
    private val scopeMute = mutableMapOf<Int, Boolean>()
    private var requestedScopes = false
    private var generation = 0L
    private var closed = false

    private fun change(fn: (DirectoryState) -> DirectoryState) { if (!closed) output.value = fn(output.value) }
    private var snapshotQueued = false
    private fun publish() {
        if (closed || snapshotQueued) return
        snapshotQueued = true
        enqueueSnapshot {
            snapshotQueued = false
            if (!closed) change { it.copy(rows = records.values.toList()) }
        }
    }
    private fun patch(id: Long, fn: (ChatRow) -> ChatRow) {
        val old = records[id] ?: return
        val next = fn(old)
        if (next != old) { records[id] = next; publish() }
    }
    private fun scopeCode(scope: TdApi.NotificationSettingsScope?): Int? = when (scope) {
        is TdApi.NotificationSettingsScopePrivateChats -> 1
        is TdApi.NotificationSettingsScopeGroupChats -> 2
        is TdApi.NotificationSettingsScopeChannelChats -> 3
        else -> null
    }
    private fun scopeFor(kind: InboxKind): Int = when (kind) {
        InboxKind.GROUP -> 2
        InboxKind.CHANNEL -> 3
        else -> 1
    }
    private fun applyScope(scope: Int, muted: Boolean) {
        if (scopeMute.put(scope, muted) == muted) return
        var changed = false
        inheritedMute.forEach { id -> records[id]?.let { row ->
            if (scopeFor(row.kind) == scope && row.muted != muted) { records[id] = row.copy(muted = muted); changed = true }
        } }
        if (changed) publish()
    }
    private fun updateSettings(id: Long, settings: TdApi.ChatNotificationSettings?, kind: InboxKind): Boolean {
        if (settings == null || settings.useDefaultMuteFor) {
            inheritedMute.add(id)
            return scopeMute[scopeFor(kind)] ?: false
        }
        inheritedMute.remove(id)
        return settings.muteFor > 0
    }

    private fun enrich(id: Long, row: ChatRow): ChatRow {
        val p = peers[id] ?: return row
        val person = p.userId?.let(users::get)
        val kind = person?.kind ?: p.kind
        return row.copy(kind = kind, username = person?.username ?: p.supergroupId?.let(groupNames::get),
            isContact = person?.isContact == true, muted = if (id in inheritedMute) scopeMute[scopeFor(kind)] ?: false else row.muted)
    }
    private fun replaceIdentity(id: Long, peer: Peer) {
        val old = peers.put(id, peer)
        if (old == peer) return
        old?.userId?.let { userChats[it]?.remove(id) }
        old?.supergroupId?.let { groupChats[it]?.remove(id) }
        peer.userId?.let { userChats.getOrPut(it) { mutableSetOf() }.add(id) }
        peer.supergroupId?.let { groupChats.getOrPut(it) { mutableSetOf() }.add(id) }
    }
    private fun put(chat: TdApi.Chat) {
        val peer = when (val t = chat.type) {
            is TdApi.ChatTypePrivate -> Peer(userId = t.userId, kind = InboxKind.UNKNOWN)
            is TdApi.ChatTypeSecret -> Peer(userId = t.userId, kind = InboxKind.PRIVATE)
            is TdApi.ChatTypeSupergroup -> Peer(supergroupId = t.supergroupId, kind = if (t.isChannel) InboxKind.CHANNEL else InboxKind.GROUP)
            is TdApi.ChatTypeBasicGroup -> Peer(kind = InboxKind.GROUP)
            else -> Peer(kind = InboxKind.UNKNOWN)
        }
        replaceIdentity(chat.id, peer)
        lastIds[chat.id] = chat.lastMessage?.id ?: 0L
        var row = enrich(chat.id, ChatRow(id = chat.id, title = chat.title.orEmpty(), preview = preview(chat.lastMessage?.content),
            unread = chat.unreadCount, markedUnread = chat.isMarkedAsUnread))
        row = row.copy(muted = updateSettings(chat.id, chat.notificationSettings, row.kind))
        records[chat.id] = replacePositions(row, chat.positions)
        publish()
    }

    private fun position(row: ChatRow, p: TdApi.ChatPosition): ChatRow = when (p.list) {
        is TdApi.ChatListMain -> row.copy(mainOrder = p.order, mainPinned = p.order != 0L && p.isPinned)
        is TdApi.ChatListArchive -> row.copy(archiveOrder = p.order, archivePinned = p.order != 0L && p.isPinned)
        else -> row // A custom Telegram folder is not one of the two native backing lists.
    }
    private fun replacePositions(row: ChatRow, positions: Array<TdApi.ChatPosition>?): ChatRow =
        positions.orEmpty().fold(row.copy(mainOrder = 0, archiveOrder = 0, mainPinned = false, archivePinned = false), ::position)

    /** TDLib emits peer metadata before referencing it; do not classify an unresolved private peer as a human. */
    fun onUpdate(event: TdApi.Object) {
        if (closed) return
        when (event) {
            is TdApi.UpdateNewChat -> put(event.chat)
            is TdApi.UpdateUser -> {
                val u = event.user
                val person = Person(when (u.type) {
                    is TdApi.UserTypeBot -> InboxKind.BOT
                    is TdApi.UserTypeRegular, is TdApi.UserTypeDeleted -> InboxKind.PRIVATE
                    else -> InboxKind.UNKNOWN
                }, u.usernames?.activeUsernames?.firstOrNull(), u.isContact)
                if (users.put(u.id, person) != person) userChats[u.id]?.forEach { id -> patch(id) { enrich(id, it) } }
            }
            is TdApi.UpdateSupergroup -> {
                val g = event.supergroup
                val value = g.usernames?.activeUsernames?.firstOrNull()
                if (groupNames.put(g.id, value) != value) groupChats[g.id]?.forEach { id -> patch(id) { enrich(id, it) } }
            }
            is TdApi.UpdateChatPosition -> patch(event.chatId) { position(it, event.position) }
            is TdApi.UpdateChatDraftMessage -> patch(event.chatId) { replacePositions(it, event.positions) }
            is TdApi.UpdateChatLastMessage -> {
                lastIds[event.chatId] = event.lastMessage?.id ?: 0L
                patch(event.chatId) { replacePositions(it.copy(preview = preview(event.lastMessage?.content)), event.positions) }
            }
            is TdApi.UpdateMessageContent -> if (lastIds[event.chatId] == event.messageId) {
                patch(event.chatId) { it.copy(preview = preview(event.newContent)) }
            }
            is TdApi.UpdateDeleteMessages -> if (event.isPermanent && event.messageIds.any { it == lastIds[event.chatId] }) {
                patch(event.chatId) { it.copy(preview = "") }
            }
            is TdApi.UpdateChatReadInbox -> patch(event.chatId) { it.copy(unread = event.unreadCount) }
            is TdApi.UpdateChatTitle -> patch(event.chatId) { it.copy(title = event.title.orEmpty()) }
            is TdApi.UpdateChatIsMarkedAsUnread -> patch(event.chatId) { it.copy(markedUnread = event.isMarkedAsUnread) }
            is TdApi.UpdateChatNotificationSettings -> patch(event.chatId) {
                it.copy(muted = updateSettings(event.chatId, event.notificationSettings, it.kind))
            }
            is TdApi.UpdateScopeNotificationSettings -> scopeCode(event.scope)?.let { applyScope(it, event.notificationSettings.muteFor > 0) }
        }
    }

    private fun request(f: TdApi.Function<*>, callback: (TdApi.Object) -> Unit) {
        if (closed) return
        try { send(f) { result -> if (!closed) callback(result) } }
        catch (_: Exception) { if (!closed) callback(TdApi.Error(500, "")) }
    }

    override fun loadMore(archived: Boolean) {
        if (closed) return
        fun page(): DirectoryPage = if (archived) output.value.archive else output.value.main
        fun set(value: DirectoryPage) = change { if (archived) it.copy(archive = value) else it.copy(main = value) }
        if (page().loading || page().exhausted) return
        set(DirectoryPage(loading = true))
        if (!requestedScopes) {
            requestedScopes = true
            listOf(TdApi.NotificationSettingsScopePrivateChats(), TdApi.NotificationSettingsScopeGroupChats(),
                TdApi.NotificationSettingsScopeChannelChats()).forEach { scope ->
                val key = scopeCode(scope)!!
                request(TdApi.GetScopeNotificationSettings(scope)) { result ->
                    if (result is TdApi.ScopeNotificationSettings && key !in scopeMute) applyScope(key, result.muteFor > 0)
                }
            }
        }
        val list = if (archived) TdApi.ChatListArchive() else TdApi.ChatListMain()
        request(TdApi.LoadChats(list, 50)) { result -> set(when {
            result is TdApi.Ok -> DirectoryPage() // All chat rows come from updates, not this response.
            result is TdApi.Error && result.code == 404 -> DirectoryPage(exhausted = true)
            else -> DirectoryPage(error = failure(result))
        }) }
    }

    override fun search(query: String) {
        if (closed) return
        val key = ++generation
        val term = query.trim().removePrefix("@").take(256)
        change { it.copy(query = query.trim(), searching = term.isNotBlank(), searchIds = emptyList(), searchError = null) }
        if (term.isBlank()) return
        var localIds = emptyList<Long>()
        var remoteIds = emptyList<Long>()
        val requestedChat = mutableSetOf<Long>()
        var pending = 2
        var issue: String? = null
        fun refresh() {
            if (generation == key) change { it.copy(
                searchIds = (localIds + remoteIds).distinct(), searching = pending != 0, searchError = issue
            ) }
        }
        fun receive(local: Boolean, result: TdApi.Object) {
            if (generation != key) return
            if (result is TdApi.Chats) {
                val ids = result.chatIds.toList()
                if (local) localIds = ids else remoteIds = ids
                for (id in ids) if (id !in records && requestedChat.add(id)) {
                    pending++
                    request(TdApi.GetChat(id)) { value ->
                        if (generation == key) {
                            if (value is TdApi.Chat) {
                                if (value.id !in records) put(value)
                            } else issue = failure(value)
                            pending--
                            refresh()
                        }
                    }
                }
            } else issue = failure(result)
            pending--
            refresh()
        }
        // Return local results immediately even if the network is slow. Stable, local-first
        // ranking does not depend on which request returns first. Neither call joins chats.
        request(TdApi.SearchChats(term, null, 100)) { receive(true, it) }
        request(TdApi.SearchChatsOnServer(term, null, 100)) { receive(false, it) }
    }

    /** Session disposal is terminal. Queued native replies cannot repopulate the directory afterward. */
    fun clear() {
        closed = true; generation++
        records.clear(); users.clear(); groupNames.clear(); peers.clear(); userChats.clear(); groupChats.clear()
        lastIds.clear(); inheritedMute.clear(); scopeMute.clear()
        output.value = DirectoryState()
    }

    private fun failure(result: TdApi.Object): String = when ((result as? TdApi.Error)?.code) {
        401 -> "Sign in again to load chats."
        429 -> "Telegram is rate-limiting requests. Try again later."
        else -> "Could not refresh chats. Check your connection and retry."
    }

    private fun preview(content: TdApi.MessageContent?): String {
        val raw = when (content) {
            null -> ""
            is TdApi.MessageText -> content.text?.text.orEmpty()
            is TdApi.MessagePhoto -> content.caption?.text?.ifBlank { "Photo" } ?: "Photo"
            is TdApi.MessageVideo -> content.caption?.text?.ifBlank { "Video" } ?: "Video"
            is TdApi.MessageAudio -> content.caption?.text?.ifBlank { "Audio" } ?: "Audio"
            is TdApi.MessageDocument -> content.caption?.text?.ifBlank { "File" } ?: "File"
            is TdApi.MessageVoiceNote -> "Voice message"
            is TdApi.MessageSticker -> "Sticker"
            is TdApi.MessageAnimation -> "Animation"
            is TdApi.MessageAnimatedEmoji -> content.emoji.orEmpty()
            is TdApi.MessagePoll -> "Poll"
            is TdApi.MessageCall -> "Call"
            else -> "Message"
        }
        // Do not split an emoji surrogate pair at the preview boundary.
        val end = if (raw.length > 160 && raw[159].isHighSurrogate() && raw[160].isLowSurrogate()) 159
            else minOf(160, raw.length)
        return raw.substring(0, end).replace('\n', ' ').replace('\r', ' ')
    }
}
