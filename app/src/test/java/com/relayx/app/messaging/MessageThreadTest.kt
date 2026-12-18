package com.relayx.app.messaging

import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class MessageThreadTest {
    private class Port : AccountSessionPort {
        override val accountId = "test"
        var listen: ((TdApi.Object)->Unit)? = null
        val requests = mutableListOf<TdApi.Function<*>>()
        var hold: ((TdApi.Function<*>) -> Boolean)? = null
        var held: ((TdApi.Object) -> Unit)? = null
        var respond: (TdApi.Function<*>)->TdApi.Object = { TdApi.Ok() }
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object)->Unit) {
            requests += request
            if (hold?.invoke(request) == true) held = receive else receive(respond(request))
        }
        override fun observe(observer: (TdApi.Object)->Unit): AutoCloseable {
            listen = observer
            return AutoCloseable { listen = null }
        }
    }
    private fun msg(id: Long, chat: Long = 123, body: String = "sample"): TdApi.Message = TdApi.Message().apply {
        this.id = id; chatId = chat; senderId = TdApi.MessageSenderUser(28)
        content = TdApi.MessageText().apply { text = TdApi.FormattedText(body, emptyArray()) }
    }
    private fun chat() = TdApi.Chat().apply {
        id = 123; permissions = TdApi.ChatPermissions().apply { canSendBasicMessages = true }
    }
    @Test fun liveDeleteAndEditBeatAnOlderHistorySnapshot() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> if (req.onlyLocal) TdApi.Messages(0, emptyArray()) else {
                port.listen!!(TdApi.UpdateDeleteMessages(123,longArrayOf(11),true,false))
                port.listen!!(TdApi.UpdateMessageContent(123,10,msg(10,body="updated").content))
                TdApi.Messages(2,arrayOf(msg(11),msg(10)))
            }
            else -> TdApi.Ok()
        } }
        thread.open()
        assertEquals(listOf(10L), thread.state.value.messages.map { it.id })
        assertEquals("updated", thread.state.value.messages.single().text)
        assertFalse(port.requests.any { it is TdApi.ViewMessages })
        thread.close()
    }
    @Test fun networkRefreshReplacesOlderLocalContentWithoutDuplicatingRows() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> TdApi.Messages(1, arrayOf(msg(10, body=if (req.onlyLocal) "old" else "new")))
            else -> TdApi.Ok()
        } }
        thread.open()
        assertEquals("new",thread.state.value.messages.single().text)
        thread.close()
    }
    @Test fun paginationDoesNotMistakeShortPagesForEndAndSkipsAnchor() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when(req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> when {
                req.onlyLocal -> TdApi.Messages(0, emptyArray())
                req.fromMessageId == 0L -> TdApi.Messages(1,arrayOf(msg(20)))
                req.fromMessageId == 20L -> TdApi.Messages(2,arrayOf(msg(20),msg(10)))
                else -> TdApi.Messages(1,arrayOf(msg(10)))
            }
            else -> TdApi.Ok()
        } }
        thread.open()
        assertTrue(thread.state.value.hasOlder)
        thread.older()
        assertEquals(listOf(10L,20L), thread.state.value.messages.map { it.id })
        thread.older()
        assertFalse(thread.state.value.hasOlder)
        thread.close()
    }
    @Test fun acknowledgeBeforeSendResponseDoesNotRestoreTemporaryId() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> TdApi.Messages(0, emptyArray())
            is TdApi.SendMessage -> {
                port.listen!!(TdApi.UpdateMessageSendSucceeded(msg(54),27))
                msg(27).also { it.sendingState = TdApi.MessageSendingStatePending(91) }
            }
            else -> TdApi.Ok()
        } }
        thread.open(); thread.send("hi 😊")
        assertEquals(listOf(54L),thread.state.value.messages.map { it.id })
        val sent = port.requests.filterIsInstance<TdApi.SendMessage>().single()
        assertEquals("hi 😊",(sent.inputMessageContent as TdApi.InputMessageText).text.text)
        thread.close()
    }
    @Test fun onlyVisibleIdsAreReportedAndOtherChatsNeverMix() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> TdApi.Messages(1,arrayOf(msg(1)))
            else -> TdApi.Ok()
        } }
        thread.open(); port.listen!!(TdApi.UpdateNewMessage(msg(2,chat=555)))
        thread.read(longArrayOf(2,1,1,-1))
        val view = port.requests.filterIsInstance<TdApi.ViewMessages>().single()
        assertArrayEquals(longArrayOf(1), view.messageIds)
        assertFalse(view.forceRead)
        thread.close()
        assertTrue(thread.state.value.messages.isEmpty())
        assertNull(port.listen)
    }
    @Test fun protectedForwardAndReadOnlyEditsDoNotSend() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when(req) {
            is TdApi.GetMessageProperties -> TdApi.MessageProperties().apply {
                canBeForwarded = true; hasProtectedContentByOtherUser = true
            }
            else -> error("unexpected call: " + req.javaClass.simpleName)
        } }
        try { thread.forward(1,555); fail("protected forward must fail") } catch (_: MessageActionException) {}
        try { thread.edit(1,"test"); fail("cannot edit") } catch (_: MessageActionException) {}
        try { thread.delete(1,true); fail("cannot delete") } catch (_: MessageActionException) {}
        assertTrue(port.requests.all { it is TdApi.GetMessageProperties })
        thread.close()
    }
    @Test fun failedPaidMessageWillNeverRetryOrAuthorizeStars() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { msg(1).apply {
            sendingState = TdApi.MessageSendingStateFailed().apply {
                canRetry = true; requiredPaidMessageStarCount = 1
            }
        } }
        try { thread.retry(1); fail("charged retry must be refused") } catch (_: MessageActionException) {}
        assertFalse(port.requests.any { it is TdApi.ResendMessages })
    }

    @Test fun liveWindowIsBoundedAndCanPageBackThenReturnToLatest() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> when {
                req.onlyLocal -> TdApi.Messages(0, emptyArray())
                req.fromMessageId == 0L -> TdApi.Messages(1, arrayOf(msg(601)))
                else -> TdApi.Messages(50, Array(50) { msg(req.fromMessageId - it) })
            }
            else -> TdApi.Ok()
        } }
        thread.open()
        (1L..600L).forEach { port.listen!!(TdApi.UpdateNewMessage(msg(it))) }
        assertEquals(300, thread.state.value.messages.size)
        assertEquals(302L, thread.state.value.messages.first().id)
        assertFalse(thread.awayFromLatest.value)
        thread.older()
        assertTrue(thread.awayFromLatest.value)
        assertEquals(253L, thread.state.value.messages.first().id)
        assertEquals(300, thread.state.value.messages.size)
        port.listen!!(TdApi.UpdateNewMessage(msg(700)))
        assertEquals(253L, thread.state.value.messages.first().id)
        thread.latest()
        assertFalse(thread.awayFromLatest.value)
        assertEquals(listOf(601L), thread.state.value.messages.map { it.id })
        thread.close()
    }

    @Test fun offlineCanContinueBrowsingEarlierCachedMessages() = runBlocking {
        val port = Port()
        val thread = MessageThread(port,123,this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> when {
                !req.onlyLocal -> TdApi.Error(503, "unavailable")
                req.fromMessageId == 0L -> TdApi.Messages(1, arrayOf(msg(50)))
                else -> TdApi.Messages(1, arrayOf(msg(40)))
            }
            else -> TdApi.Ok()
        } }
        try { thread.open(); fail("expected network failure") } catch (_: MessageActionException) {}
        try { thread.older(); fail("expected network failure") } catch (_: MessageActionException) {}
        assertEquals(listOf(40L,50L), thread.state.value.messages.map { it.id })
        assertEquals(listOf(0L,50L), port.requests.filterIsInstance<TdApi.GetChatHistory>().filter { it.onlyLocal }.map { it.fromMessageId })
        assertFalse(thread.state.value.loading)
        thread.close()
    }

    @Test fun closeCancelsStalledHistoryAndRejectsLateCallback() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this)
        port.hold = { it is TdApi.GetChatHistory && !it.onlyLocal }
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> TdApi.Messages(1, arrayOf(msg(10)))
            else -> TdApi.Ok()
        } }
        val job = async(start = CoroutineStart.UNDISPATCHED) { thread.open() }
        assertNotNull(port.held)
        val oldCallback = port.listen!!
        thread.close()
        job.join()
        assertTrue(job.isCancelled)
        port.held!!(TdApi.Messages(1, arrayOf(msg(17))))
        oldCallback(TdApi.UpdateNewMessage(msg(18)))
        assertTrue(thread.state.value.messages.isEmpty())
        assertFalse(thread.state.value.loading)
        assertEquals(1, port.requests.filterIsInstance<TdApi.CloseChat>().size)
    }

    @Test fun overflowDiscardsStaleHistoryInsteadOfResurrectingDeletedRows() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> if (req.onlyLocal) TdApi.Messages(0, emptyArray()) else {
                port.listen!!(TdApi.UpdateDeleteMessages(123,longArrayOf(7),true,false))
                (100L..250L).forEach { port.listen!!(TdApi.UpdateNewMessage(msg(it))) }
                TdApi.Messages(1, arrayOf(msg(7)))
            }
            else -> TdApi.Ok()
        } }
        try { thread.open(); fail("expected safe retry") } catch (_: MessageActionException) {}
        assertEquals((100L..250L).toList(), thread.state.value.messages.map { it.id })
        assertFalse(thread.state.value.loading)
        thread.close()
    }

    @Test fun knownOfflinePagesNeverSubmitNetworkHistoryAndReconnectUnblocksPaging() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this, initiallyOffline = true)
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> if (req.fromMessageId == 0L) TdApi.Messages(1, arrayOf(msg(11)))
                else TdApi.Messages(0, emptyArray())
            else -> TdApi.Ok()
        } }
        thread.open(); thread.older()
        assertTrue(port.requests.filterIsInstance<TdApi.GetChatHistory>().all { it.onlyLocal })
        assertFalse(thread.state.value.hasOlder)
        port.listen!!(TdApi.UpdateConnectionState(TdApi.ConnectionStateReady()))
        assertTrue(thread.state.value.hasOlder)
        thread.older()
        assertTrue(port.requests.filterIsInstance<TdApi.GetChatHistory>().any { !it.onlyLocal })
        thread.close()
    }

    @Test fun lossOfConnectionReleasesInFlightSyncForOfflinePaging() = runBlocking {
        val port = Port()
        val thread = MessageThread(port, 123, this)
        port.hold = { it is TdApi.GetChatHistory && !it.onlyLocal }
        port.respond = { req -> when (req) {
            is TdApi.GetChat -> chat()
            is TdApi.GetChatHistory -> TdApi.Messages(1, arrayOf(msg(if (req.fromMessageId == 0L) 12 else 8)))
            else -> TdApi.Ok()
        } }
        val task = async(start = CoroutineStart.UNDISPATCHED) {
            try { thread.open(); false } catch (_: MessageActionException) { true }
        }
        assertNotNull(port.held)
        port.listen!!(TdApi.UpdateConnectionState(TdApi.ConnectionStateWaitingForNetwork()))
        assertTrue(task.await())
        thread.older()
        port.held!!(TdApi.Messages(1, arrayOf(msg(993))))
        assertEquals(listOf(8L,12L), thread.state.value.messages.map { it.id })
        thread.close()
    }

    @Test fun sameChatIdAcrossPortsDoesNotShareOrRestoreAccountContent() = runBlocking {
        val one = Port()
        val two = Port()
        listOf(one to "one", two to "two").forEach { (port, marker) ->
            port.respond = { req -> when (req) {
                is TdApi.GetChat -> chat()
                is TdApi.GetChatHistory -> TdApi.Messages(1, arrayOf(msg(3, body = marker)))
                else -> TdApi.Ok()
            } }
        }
        val first = MessageThread(one,123,this); val second = MessageThread(two,123,this)
        first.open(); second.open()
        val stale = one.listen!!
        first.close()
        stale(TdApi.UpdateNewMessage(msg(4, body="stale")))
        assertTrue(first.state.value.messages.isEmpty())
        assertEquals("two", second.state.value.messages.single().text)
        second.close()
    }
}
