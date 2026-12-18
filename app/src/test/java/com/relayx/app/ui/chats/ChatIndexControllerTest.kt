package com.relayx.app.ui.chats

import com.relayx.app.auth.ActiveAccountPort
import com.relayx.app.auth.FocusedDirectory
import com.relayx.app.chats.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class ChatIndexControllerTest {
    private val base = ChatIndexState(accountId = "a")
    private fun row(id: Long, name: String, kind: InboxKind = InboxKind.BOT, order: Long = 10) =
        ChatRow(id, name, kind = kind, mainOrder = order)
    private fun ids(s: ChatIndexState) = s.rows.map { it.id }
    private class Source(initial: DirectoryState = DirectoryState()) : ChatDirectorySource {
        override val state = MutableStateFlow(initial)
        val loads = mutableListOf<Boolean>()
        val queries = mutableListOf<String>()
        override fun loadMore(archived: Boolean) { loads += archived }
        override fun search(query: String) { queries += query }
    }
    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test fun threeTabsUseTelegramClassificationAndNativeOrdering() {
        val data = DirectoryState(rows = listOf(row(1,"Bot 1"), row(3,"Bot 3"),
            row(-5,"Pinned",order=Long.MAX_VALUE).copy(mainPinned=true),
            row(-6,"Channel",InboxKind.CHANNEL), row(4,"Stranger",InboxKind.PRIVATE),
            row(7,"Contact",InboxKind.PRIVATE).copy(isContact=true), row(-8,"Group",InboxKind.GROUP),
            row(9,"Pending",InboxKind.UNKNOWN), row(10,"Off list",order=0)))
        assertEquals(listOf(-5L,3L,1L), ids(projectChatIndex(base,data)))
        assertEquals(listOf(-6L), ids(projectChatIndex(base.copy(tab=ChatTab.CHANNELS),data)))
        assertEquals(listOf(7L,4L), ids(projectChatIndex(base.copy(tab=ChatTab.CONTACTS),data)))
    }

    @Test fun archiveAndUnreadUseOwnListPositionAndMarkedUnread() {
        val a = row(1,"Unread here").copy(unread=2)
        val b = row(2,"Manually unread",order=0).copy(archiveOrder=15, markedUnread=true)
        val c = row(3,"Read",order=0).copy(archiveOrder=20)
        val data = DirectoryState(rows=listOf(a,b,c),archive=DirectoryPage(exhausted=true))
        val v = projectChatIndex(base.copy(archived=true,unreadOnly=true),data)
        assertEquals(listOf(2L),ids(v))
        assertFalse(v.canLoadMore)
        assertEquals(listOf(1L),ids(projectChatIndex(base.copy(unreadOnly=true),data)))
    }

    @Test fun searchCrossesTabsArchivesAndGroupsAndPreservesResultOrder() {
        val g = row(-3,"Physics Study",InboxKind.GROUP,order=0)
        val c = row(9,"Campus bot",order=0).copy(username="phyBot")
        val data = DirectoryState(rows=listOf(c,g),searchIds=listOf(-3,9,-3),
            query="physics",searching=false)
        val found = projectChatIndex(base.copy(query="physics",archived=true),data)
        assertEquals(listOf(-3L,9L),ids(found))
        assertFalse(found.canLoadMore)
        assertFalse(found.searching)
    }

    @Test fun newQueryNeverShowsStaleRemoteResultsAndCanFindCachedUsernames() {
        val a=row(7,"Camera",InboxKind.GROUP).copy(username="LENSclub")
        val b=row(8,"Old")
        val data=DirectoryState(rows=listOf(a,b),query="old",searchIds=listOf(8),searchError="old error")
        val fresh=projectChatIndex(base.copy(query="@lens",offline=true),data)
        assertEquals(listOf(7L),ids(fresh))
        assertFalse(fresh.searching)
        assertNull(fresh.error)
        assertEquals(emptyList<Long>(),ids(projectChatIndex(base.copy(query="@Camera"),data)))
        assertEquals(emptyList<Long>(),ids(projectChatIndex(base.copy(query="@"),data)))
    }

    @Test fun accountSwitchClearsControlsAndDropsLateSourceEmissions() {
        val scope=scope()
        try {
            val controller=ChatIndexController(scope,searchDelayMillis=0)
            val a=Source(DirectoryState(rows=listOf(row(1,"Account A"))))
            val b=Source(DirectoryState(rows=listOf(row(1,"Account B"))))
            controller.bind("A",a)
            controller.setQuery("account A")
            assertTrue(a.queries.contains("account A"))
            controller.setArchived(true)
            controller.setUnreadOnly(true)
            controller.bind("B",b)
            assertEquals("",a.queries.last())
            assertEquals("B",controller.state.value.accountId)
            assertEquals("",controller.state.value.query)
            assertFalse(controller.state.value.archived)
            assertFalse(controller.state.value.unreadOnly)
            assertEquals("Account B",controller.state.value.rows.single().title)
            a.state.value=DirectoryState(rows=listOf(row(2,"Never expose")))
            assertEquals("Account B",controller.state.value.rows.single().title)
            controller.close()
            assertEquals(ChatIndexState(),controller.state.value)
            b.state.value=DirectoryState(rows=listOf(row(3,"Post logout")))
            assertEquals(ChatIndexState(),controller.state.value)
        } finally { scope.cancel() }
    }

    @Test fun pagingRespectsListLoadingEndAndExplicitRetry() {
        val scope=scope()
        try {
            val source=Source()
            val c=ChatIndexController(scope,searchDelayMillis=0)
            c.bind("a",source)
            assertEquals(listOf(false),source.loads)
            source.state.value=DirectoryState(main=DirectoryPage(loading=true))
            c.loadMore()
            source.state.value=DirectoryState(main=DirectoryPage(exhausted=true))
            c.loadMore()
            c.setArchived(true)
            assertEquals(listOf(false,true),source.loads)
            source.state.value=DirectoryState(archive=DirectoryPage(error="Offline"))
            c.loadMore()
            assertEquals("Offline",c.state.value.error)
            c.retry()
            assertEquals(listOf(false,true,true),source.loads)
            c.setQuery("hello")
            source.state.value=DirectoryState(query="hello",searchError="Rate limited")
            c.retry()
            assertEquals(listOf("hello","hello"),source.queries)
            c.close()
        } finally { scope.cancel() }
    }

    @Test fun changeSelectionRevokesPendingOperationsAndObserversExactlyOnce() {
        var isCurrent=true
        val native=mutableListOf<(TdApi.Object)->Unit>()
        val port=ActiveAccountPort("a",{ isCurrent }) { _,response -> native += response }
        var updates=0
        val sub=port.observe { updates++ }
        val replies=mutableListOf<TdApi.Object>()
        port.send(TdApi.GetMe(),replies::add)
        port.onUpdate(TdApi.Ok())
        sub.close()
        port.observe { updates++ }
        isCurrent=false
        port.close()
        isCurrent=true // Even if the same account is selected again later, this port stays revoked.
        native.single()(TdApi.Ok())
        port.onUpdate(TdApi.Ok())
        port.send(TdApi.GetMe(),replies::add)
        assertEquals(1,updates)
        assertEquals(listOf(499,499),replies.map { (it as TdApi.Error).code })
        assertEquals(1,native.size)
    }

    @Test fun switchingBeforeOpenReplyClosesChatOnOriginalTransport() {
        var active = true
        val requests = mutableListOf<TdApi.Function<*>>()
        val port = ActiveAccountPort("a", { active }) { q, _ -> requests += q }
        port.send(TdApi.OpenChat(12)) {}
        port.send(TdApi.OpenChat(14)) {}
        port.send(TdApi.CloseChat(14)) {}
        active = false
        port.close()
        port.close()
        assertEquals(listOf(14L, 12L), requests.filterIsInstance<TdApi.CloseChat>().map { it.chatId })
    }

    @Test fun retainedDirectoryReferenceCannotReadNewRowsOrActAfterSwitch() {
        val a=Source(DirectoryState(rows=listOf(row(4,"Private A")),query="one"))
        var active=true
        val view=FocusedDirectory(a,{ active },scope())
        assertEquals("Private A",view.state.value.rows.single().title)
        active=false
        view.close()
        a.state.value=DirectoryState(rows=listOf(row(5,"Later A")))
        view.search("wrong")
        view.loadMore(false)
        assertTrue(view.state.value.rows.isEmpty())
        assertEquals(listOf(""),a.queries)
        assertTrue(a.loads.isEmpty())
    }
}
