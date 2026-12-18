package com.relayx.app.auth

import com.relayx.app.chats.data.ChatDirectorySource
import com.relayx.app.chats.data.DirectoryState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.drinkless.tdlib.TdApi

/** Main-thread port. It belongs to one active selection, not just an account ID. */
internal interface AccountSessionPort {
    val accountId: String
    fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit)
    fun observe(observer: (TdApi.Object) -> Unit): AutoCloseable
}

internal class ActiveAccountPort(
    override val accountId: String,
    private val isCurrent: () -> Boolean,
    private val dispatch: (TdApi.Function<*>, (TdApi.Object) -> Unit) -> Unit,
) : AccountSessionPort {
    private var closed = false
    private var nextId = 0L
    private val openChats = mutableSetOf<Long>()
    private val pending = mutableMapOf<Long, (TdApi.Object) -> Unit>()
    private val observers = mutableMapOf<Long, (TdApi.Object) -> Unit>()
    private fun active() = !closed && isCurrent()

    override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) {
        if (!active()) { receive(expired()); return }
        // Paired open/close signals belong to the original native client. Track submissions
        // rather than replies because a user can leave while the OpenChat reply is in flight.
        when (request) {
            is TdApi.OpenChat -> openChats.add(request.chatId)
            is TdApi.CloseChat -> openChats.remove(request.chatId)
        }
        val id = ++nextId
        pending[id] = receive
        try {
            dispatch(request) { result ->
                pending.remove(id)?.invoke(if (active()) result else expired())
            }
        } catch (_: RuntimeException) {
            pending.remove(id)?.invoke(TdApi.Error(500, "LOCAL_CLIENT_UNAVAILABLE"))
        }
    }

    override fun observe(observer: (TdApi.Object) -> Unit): AutoCloseable {
        if (!active()) return AutoCloseable {}
        val key = ++nextId
        observers[key] = observer
        return AutoCloseable { observers.remove(key) }
    }

    fun onUpdate(event: TdApi.Object) {
        if (!active()) return
        for (key in observers.keys.toList()) {
            if (!active()) return
            observers[key]?.invoke(event)
        }
    }

    fun close() {
        if (closed) return
        closed = true
        observers.clear()
        // This cleanup is allowed on the *old* READY client after switching, but dispatch
        // never sends it to the newly selected client. A logging-out client is already closing.
        val opened = openChats.toList()
        openChats.clear()
        for (chatId in opened) try {
            dispatch(TdApi.CloseChat(chatId)) {}
        } catch (_: RuntimeException) { /* Session shutdown is best effort. */ }

        val callbacks = pending.values.toList()
        pending.clear()
        callbacks.forEach { it(expired()) }
    }

    private fun expired() = TdApi.Error(499, "LOCAL_ACCOUNT_SELECTION_ENDED")
}

/** Mirror only the selected account. A retained UI reference is blank and cannot issue
 * commands after selection changes; the underlying account cache remains ready for reselect. */
internal class FocusedDirectory(
    private val delegate: ChatDirectorySource,
    private val current: () -> Boolean,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : ChatDirectorySource {
    private var closed = false
    private val output = MutableStateFlow(DirectoryState())
    override val state = output.asStateFlow()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            delegate.state.collect { if (!closed && current()) output.value = it }
        }
    }

    override fun loadMore(archived: Boolean) { if (!closed && current()) delegate.loadMore(archived) }
    override fun search(query: String) { if (!closed && current()) delegate.search(query) }
    fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        output.value = DirectoryState()
        if (delegate.state.value.query.isNotEmpty()) delegate.search("")
    }
}
