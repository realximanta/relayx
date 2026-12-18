package com.relayx.app.chats.data

import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class ChatDirectoryTest {
    private class Transport {
        data class Call(val f: TdApi.Function<*>, val respond: (TdApi.Object) -> Unit)
        val calls = mutableListOf<Call>()
        val directory = ChatDirectory { f, cb -> calls += Call(f, cb) }
        fun row(id: Long) = directory.state.value.rows.single { it.id == id }
        fun chat(id: Long = 11, peer: Long = 23, positions: Array<TdApi.ChatPosition> = emptyArray()) =
            TdApi.Chat().apply {
                this.id = id; title = "Synthetic"; type = TdApi.ChatTypePrivate(peer)
                this.positions = positions
            }
        fun update(e: TdApi.Object) = directory.onUpdate(e)
    }
    private fun pos(list: TdApi.ChatList, order: Long, pinned: Boolean = false) =
        TdApi.ChatPosition().apply { this.list = list; this.order = order; isPinned = pinned }
    private fun user(id: Long, bot: Boolean, contact: Boolean, name: String) =
        TdApi.User().apply {
            this.id = id; type = if (bot) TdApi.UserTypeBot() else TdApi.UserTypeRegular()
            isContact = contact; usernames = TdApi.Usernames().apply { activeUsernames = arrayOf(name) }
        }

    @Test fun identityUpdatesReclassifyAnExistingChatWithoutGuessing() {
        val t = Transport()
        t.update(TdApi.UpdateNewChat(t.chat()))
        assertEquals(InboxKind.UNKNOWN, t.row(11).kind)
        t.update(TdApi.UpdateUser(user(23, true, false, "robot")))
        assertEquals(InboxKind.BOT, t.row(11).kind); assertEquals("robot", t.row(11).username)
        t.update(TdApi.UpdateUser(user(23, false, true, "person")))
        assertEquals(InboxKind.PRIVATE, t.row(11).kind); assertTrue(t.row(11).isContact)
    }

    @Test fun groupIsNotAChannelAndMayAppearInSearchWithoutAListPosition() {
        val t = Transport()
        t.update(TdApi.UpdateSupergroup(TdApi.Supergroup().apply {
            id = 42; usernames = TdApi.Usernames().apply { activeUsernames = arrayOf("group_name") }
        }))
        t.update(TdApi.UpdateNewChat(t.chat().apply { type = TdApi.ChatTypeSupergroup(42, false) }))
        assertEquals(InboxKind.GROUP, t.row(11).kind); assertEquals("group_name", t.row(11).username)
        assertEquals(0L, t.row(11).mainOrder)
        t.update(TdApi.UpdateNewChat(t.chat(12).apply { type = TdApi.ChatTypeSupergroup(99, true) }))
        assertEquals(InboxKind.CHANNEL, t.row(12).kind)
    }

    @Test fun fullPositionUpdatesReplaceMembershipButSingleUpdatesTouchOnlyOneList() {
        val t = Transport()
        t.update(TdApi.UpdateNewChat(t.chat(positions = arrayOf(pos(TdApi.ChatListMain(),100,true)))))
        t.update(TdApi.UpdateChatPosition(11,pos(TdApi.ChatListArchive(), 10)))
        assertTrue(t.row(11).mainPinned)
        t.update(TdApi.UpdateChatLastMessage(11,null,arrayOf(pos(TdApi.ChatListArchive(),30,true))))
        assertEquals(0L,t.row(11).mainOrder); assertFalse(t.row(11).mainPinned)
        assertEquals(30L,t.row(11).archiveOrder); assertTrue(t.row(11).archivePinned)
        t.update(TdApi.UpdateChatDraftMessage(11,null, emptyArray()))
        assertEquals(0L,t.row(11).archiveOrder); assertFalse(t.row(11).archivePinned)
    }

    @Test fun readCountersAndAnEditToLastMessageUpdateWithoutInsertingDuplicates() {
        val t = Transport()
        val text = { value: String -> TdApi.MessageText().apply { text = TdApi.FormattedText(value,emptyArray()) } }
        t.update(TdApi.UpdateNewChat(t.chat()))
        t.update(TdApi.UpdateChatLastMessage(11, TdApi.Message().apply { id = 54; content = text("old") },emptyArray()))
        t.update(TdApi.UpdateMessageContent(11,53,text("different message")))
        assertEquals("old",t.row(11).preview)
        t.update(TdApi.UpdateMessageContent(11,54,text("revised")))
        t.update(TdApi.UpdateChatReadInbox(11,54,2)); t.update(TdApi.UpdateChatIsMarkedAsUnread(11,true))
        assertEquals("revised", t.row(11).preview); assertEquals(2,t.row(11).unread); assertTrue(t.row(11).markedUnread)
        t.update(TdApi.UpdateDeleteMessages(11,longArrayOf(54),true,false))
        assertEquals("", t.row(11).preview); assertEquals(1,t.directory.state.value.rows.size)
    }

    @Test fun authoritativePagingIsIndependentForEachListAndOnly404MeansEnd() {
        val t = Transport()
        t.directory.loadMore(false); t.directory.loadMore(false); t.directory.loadMore(true)
        val native = t.calls.filter { it.f is TdApi.LoadChats }
        assertEquals(2,native.size)
        native[0].respond(TdApi.Ok())
        assertFalse(t.directory.state.value.main.exhausted)
        native[1].respond(TdApi.Error(404,""))
        assertTrue(t.directory.state.value.archive.exhausted)
        t.directory.loadMore(false)
        t.calls.last().respond(TdApi.Error(429,"sensitive detail never shown"))
        assertFalse(t.directory.state.value.main.exhausted)
        assertFalse(t.directory.state.value.main.error.orEmpty().contains("sensitive"))
    }

    @Test fun staleSearchAndSessionCloseCannotResurrectChatResults() {
        val t = Transport()
        t.directory.search("old")
        val old = t.calls.toList()
        t.directory.search("@new")
        val current = t.calls.drop(old.size)
        assertEquals("new", (current.first().f as TdApi.SearchChats).query)
        old.forEach { it.respond(TdApi.Chats(1,longArrayOf(951))) }
        assertTrue(t.directory.state.value.searchIds.isEmpty())
        current[0].respond(TdApi.Chats(1,longArrayOf(12)))
        current[1].respond(TdApi.Chats(2,longArrayOf(12,14)))
        assertEquals(listOf(12L,14L), t.directory.state.value.searchIds)
        val lookups = t.calls.filter { it.f is TdApi.GetChat }
        assertEquals(2,lookups.size)
        t.directory.clear()
        lookups.forEach { it.respond(t.chat()) }; t.update(TdApi.UpdateNewChat(t.chat()))
        assertEquals(DirectoryState(),t.directory.state.value)
    }

    @Test fun accountIsolationIncludesPeerMetadataAndInheritedMuteSettings() {
        val first = Transport(); val other = Transport()
        first.update(TdApi.UpdateUser(user(23,true,false,"robot")))
        first.update(TdApi.UpdateScopeNotificationSettings(TdApi.NotificationSettingsScopePrivateChats(),
            TdApi.ScopeNotificationSettings().apply { muteFor = 100 }))
        for (t in listOf(first,other)) t.update(TdApi.UpdateNewChat(t.chat().apply {
            notificationSettings = TdApi.ChatNotificationSettings().apply { useDefaultMuteFor = true }
        }))
        assertTrue(first.row(11).muted); assertEquals("robot",first.row(11).username)
        assertFalse(other.row(11).muted); assertNull(other.row(11).username)
        first.update(TdApi.UpdateChatNotificationSettings(11,TdApi.ChatNotificationSettings().apply { muteFor = 0 }))
        assertFalse(first.row(11).muted)
    }

    @Test fun searchOrderDoesNotDependOnCallbackOrderAndLookupRemainsPending() {
        val t = Transport()
        t.directory.search("relay")
        val local = t.calls.first { it.f is TdApi.SearchChats }
        val remote = t.calls.first { it.f is TdApi.SearchChatsOnServer }
        remote.respond(TdApi.Chats(2,longArrayOf(30,20)))
        local.respond(TdApi.Chats(2,longArrayOf(10,20)))
        assertEquals(listOf(10L,20L,30L),t.directory.state.value.searchIds)
        assertTrue(t.directory.state.value.searching)
        val lookups = t.calls.filter { it.f is TdApi.GetChat }
        assertEquals(3,lookups.size)
        lookups.forEach { it.respond(t.chat((it.f as TdApi.GetChat).chatId)) }
        assertFalse(t.directory.state.value.searching)
    }

    @Test fun burstUpdatesCoalesceAndQueuedSnapshotsAreSafeAfterDisposal() {
        val tasks = mutableListOf<() -> Unit>()
        val d = ChatDirectory(enqueueSnapshot = { tasks.add(it) }) { _, _ -> }
        val t = Transport()
        for (id in 1L..100L) d.onUpdate(TdApi.UpdateNewChat(t.chat(id)))
        assertEquals(1,tasks.size)
        tasks.removeAt(0)()
        assertEquals(100,d.state.value.rows.size)
        d.onUpdate(TdApi.UpdateChatTitle(1,"Changed"))
        d.clear()
        tasks.removeAt(0)()
        assertEquals(DirectoryState(),d.state.value)
    }
}
