package com.relayx.app.ui

import com.relayx.app.auth.AccountSessionPort
import com.relayx.app.messaging.toThreadMessage
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class SponsorGateTest {
    private class TestPort(vararg val replies: TdApi.Object) : AccountSessionPort {
        override val accountId = "synthetic-account"
        var calls = 0
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) { receive(replies[calls++]) }
        override fun observe(observer: (TdApi.Object) -> Unit): AutoCloseable = AutoCloseable {}
    }
    private fun msg(id: Long) = TdApi.Message().apply {
        this.id = id
        chatId = 7
        content = TdApi.MessageText().apply { text = TdApi.FormattedText("synthetic", emptyArray()) }
    }.toThreadMessage()!!
    private fun ad(id: Long) = TdApi.SponsoredMessage().apply {
        messageId = id
        content = TdApi.MessageText().apply { text = TdApi.FormattedText("Test sponsor", emptyArray()) }
        sponsor = TdApi.AdvertisementSponsor().apply { url = "https://example.org" }
    }
    private fun channel() = TdApi.Chat().apply { id = 7; type = TdApi.ChatTypeSupergroup(1L, true) }
    @Test fun channelsAndBotsFailClosedWhenSponsoredDataUnavailable() = runBlocking {
        assertTrue(loadSponsorGate(TestPort(TdApi.Error(500, "Test error")), channel()) is SponsorGate.Blocked)
        val bot = TdApi.User().apply { type = TdApi.UserTypeBot() }
        val privateChat = TdApi.Chat().apply { id = 9; type = TdApi.ChatTypePrivate(8) }
        assertTrue(loadSponsorGate(TestPort(bot, TdApi.Error(500, "Test error")), privateChat) is SponsorGate.Blocked)
    }
    @Test fun ordinaryPrivateChatNeedsNoAdRequest() = runBlocking {
        val port = TestPort(TdApi.User().apply { type = TdApi.UserTypeRegular() })
        val chat = TdApi.Chat().apply { id = 9; type = TdApi.ChatTypePrivate(8) }
        assertEquals(SponsorGate.Ready(), loadSponsorGate(port, chat))
        assertEquals(1, port.calls)
    }
    @Test fun mediaAdBlocksInsteadOfSilentlyDisappearing() = runBlocking {
        val ad = ad(24).apply { content = TdApi.MessageVideo() }
        assertTrue(loadSponsorGate(TestPort(TdApi.SponsoredMessages(arrayOf(ad), 0)), channel()) is SponsorGate.Blocked)
    }
    @Test fun positiveSpacingAndZeroSpacingRespectServerContract() {
        val rows = (1L..5L).map(::msg)
        val ads = listOf(ad(11), ad(12), ad(13))
        assertEquals(listOf("s:11","m:5","m:4","s:12","m:3","m:2","s:13","m:1"),
            rowsForTimeline(rows, SponsorGate.Ready(ads, 2)).map { it.key })
        assertEquals(listOf("s:11","m:5","m:4","m:3","m:2","m:1"),
            rowsForTimeline(rows, SponsorGate.Ready(ads, 0)).map { it.key })
    }
    @Test fun dangerousLinksDoNotCreateAndroidIntents() {
        listOf("intent://example.org", "file:///etc/passwd", "https://host@example.org", "tg://proxy?secret=1", "javascript:alert(1)").forEach {
            assertFalse(it, isAllowedSponsorLink(it))
        }
        assertTrue(isAllowedSponsorLink("https://t.me/example"))
        assertTrue(isAllowedSponsorLink("tg://resolve?domain=example"))
    }
}
