package com.relayx.app.messaging

import com.relayx.app.auth.AccountSessionPort
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class MessageThreadTest {
    private class Port : AccountSessionPort {
        override val accountId = "test"
        var listen: ((TdApi.Object)->Unit)? = null
        val requests = mutableListOf<TdApi.Function<*>>()
        var respond: (TdApi.Function<*>)->TdApi.Object = { TdApi.Ok() }
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object)->Unit) {
            requests += request
            receive(respond(request))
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
}
