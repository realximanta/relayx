package com.relayx.app.ui.chats

import com.relayx.app.chats.data.ChatDirectorySource
import com.relayx.app.chats.data.ChatRow
import com.relayx.app.chats.data.DirectoryState
import com.relayx.app.chats.data.InboxKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

internal enum class ChatTab { BOTS, CHANNELS, CONTACTS }

internal data class ChatIndexState(
    val accountId: String? = null,
    val tab: ChatTab = ChatTab.BOTS,
    val query: String = "",
    val archived: Boolean = false,
    val unreadOnly: Boolean = false,
    val rows: List<ChatRow> = emptyList(),
    val loading: Boolean = false,
    val canLoadMore: Boolean = false,
    val error: String? = null,
    val searching: Boolean = false,
    val offline: Boolean = false
)

/** TDLib's order is authoritative, including pinned ordering. Search also provides a route to
 * groups outside our three inbox tabs, and falls back to already-known titles/usernames offline. */
internal fun projectChatIndex(
    controls: ChatIndexState,
    data: DirectoryState,
): ChatIndexState {
    if (controls.accountId == null) return ChatIndexState()
    val query = controls.query.trim()
    val term = query.removePrefix("@")
    val page = if (controls.archived) data.archive else data.main
    fun unread(row: ChatRow) = !controls.unreadOnly || row.unread > 0 || row.markedUnread
    fun order(row: ChatRow) = if (controls.archived) row.archiveOrder else row.mainOrder
    val sorted = compareByDescending<ChatRow> { order(it) }.thenByDescending { it.id }
    if (query.isEmpty()) {
        val kind = when (controls.tab) {
            ChatTab.BOTS -> InboxKind.BOT
            ChatTab.CHANNELS -> InboxKind.CHANNEL
            ChatTab.CONTACTS -> InboxKind.PRIVATE // Includes non-contacts, never groups or bots.
        }
        return controls.copy(
            rows = data.rows.filter { it.kind == kind && order(it) > 0 && unread(it) }.sortedWith(sorted),
            loading = page.loading, canLoadMore = !page.loading && !page.exhausted && page.error == null,
            error = page.error, searching = false,
        )
    }
    // Never display stale server results when the user types the next character.
    val matchesRequest = data.query.trim().removePrefix("@").equals(term, ignoreCase = true)
    val indexed = data.rows.associateBy { it.id }
    val rows = linkedMapOf<Long, ChatRow>()
    if (matchesRequest && term.isNotEmpty()) for (id in data.searchIds) {
        indexed[id]?.takeIf(::unread)?.let { rows[id] = it }
    }
    if (term.isNotEmpty()) data.rows.asSequence().filter { row ->
        unread(row) && (row.username?.contains(term, ignoreCase = true) == true ||
            (!query.startsWith("@") && row.title.contains(term, ignoreCase = true)))
    }.sortedWith(sorted).forEach { rows.putIfAbsent(it.id, it) }
    val searching = !controls.offline && term.isNotEmpty() && (!matchesRequest || data.searching)
    return controls.copy(rows = rows.values.toList(), loading = searching, canLoadMore = false,
        error = if (matchesRequest) data.searchError else null, searching = searching)
}

/** Owned by the Compose route, confined to the main thread, and not persisted across accounts. */
internal class ChatIndexController(
    private val scope: CoroutineScope,
    private val searchDelayMillis: Long = 220,
) {
    private val current = MutableStateFlow(ChatIndexState())
    val state = current.asStateFlow()
    private var source: ChatDirectorySource? = null
    private var collection: Job? = null
    private var pendingSearch: Job? = null
    private var generation = 0L

    fun bind(accountId: String?, newSource: ChatDirectorySource?) {
        val id = accountId.takeIf { newSource != null }
        val next = newSource.takeIf { id != null }
        if (current.value.accountId == id && source === next) return
        ++generation
        collection?.cancel()
        pendingSearch?.cancel()
        val previous = source
        source = next
        current.value = ChatIndexState(accountId = id)
        previous?.search("")
        if (next == null) return
        if (next.state.value.query.isNotEmpty()) next.search("")
        val token = generation
        collection = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            next.state.collect { snapshot ->
                if (token == generation) current.value = projectChatIndex(current.value, snapshot)
            }
        }
        loadInitialPage()
    }

    fun close() = bind(null, null)
    fun selectTab(tab: ChatTab) = update { copy(tab = tab) }
    fun setUnreadOnly(value: Boolean) = update { copy(unreadOnly = value) }
    fun setArchived(value: Boolean) {
        if (current.value.archived == value) return
        update { copy(archived = value) }
        loadInitialPage()
    }

    fun setOffline(value: Boolean) {
        if (current.value.offline == value) return
        update { copy(offline = value) }
        if (!value && current.value.query.isNotBlank()) scheduleSearch()
    }

    fun setQuery(value: String) {
        if (value == current.value.query) return
        update { copy(query = value) }
        scheduleSearch()
        if (value.isBlank()) loadInitialPage()
    }

    private fun scheduleSearch() {
        pendingSearch?.cancel()
        val bound = source ?: return
        val query = current.value.query.trim()
        if (query.isEmpty() || query == "@") {
            bound.search("")
            return
        }
        val token = generation
        pendingSearch = scope.launch {
            delay(searchDelayMillis)
            if (token == generation && source === bound) bound.search(query)
        }
    }

    private fun loadInitialPage() {
        val bound = source ?: return
        val view = state.value
        if (view.query.isNotBlank()) return
        if (bound.state.value.rows.none { (if (view.archived) it.archiveOrder else it.mainOrder) > 0L }) loadMore()
    }

    fun loadMore() {
        val bound = source ?: return
        val view = current.value
        val page = if (view.archived) bound.state.value.archive else bound.state.value.main
        if (view.query.isBlank() && !page.loading && !page.exhausted && page.error == null) bound.loadMore(view.archived)
    }

    fun retry() {
        val bound = source ?: return
        val view = current.value
        if (view.error == null) return
        if (view.query.isNotBlank()) {
            pendingSearch?.cancel()
            bound.search(view.query.trim())
        } else bound.loadMore(view.archived)
    }

    private inline fun update(transform: ChatIndexState.() -> ChatIndexState) {
        val data = source?.state?.value ?: return
        current.value = projectChatIndex(current.value.transform(), data)
    }
}
