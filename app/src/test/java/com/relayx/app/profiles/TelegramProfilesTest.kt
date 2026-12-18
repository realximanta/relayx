package com.relayx.app.profiles

import com.relayx.app.auth.AccountSessionPort
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class TelegramProfilesTest {
    private class Port(val respond: (TdApi.Function<*>) -> TdApi.Object) : AccountSessionPort {
        override val accountId = "one"
        val sent = mutableListOf<TdApi.Function<*>>()
        override fun send(request: TdApi.Function<*>, receive: (TdApi.Object) -> Unit) { sent += request; receive(respond(request)) }
        override fun observe(observer: (TdApi.Object) -> Unit) = AutoCloseable {}
    }
    private fun privateChat(id: Long,user: Long) = TdApi.Chat().also { it.id=id; it.type=TdApi.ChatTypePrivate(user); it.title="Peer" }
    private fun peer(id: Long=2, access: Boolean=true) = TdApi.User().also { it.id=id; it.firstName="First"; it.lastName="Last"; it.haveAccess=access }
    private fun rules(vararg r: TdApi.UserPrivacySettingRule) = TdApi.UserPrivacySettingRules(arrayOf(*r))
    private suspend fun refused(block: suspend () -> Unit) = try { block(); throw AssertionError("Expected safe refusal") } catch(e: ProfileFailure) { e }
    @Test fun savedMessagesResolvesTheActiveAccountsOwnChatWithoutSendingAMessage() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetMe -> peer(8)
            is TdApi.CreatePrivateChat -> { assertEquals(8L,it.userId); assertFalse(it.force); privateChat(18,8) }
            else -> error("Unexpected action")
        } }
        assertEquals(18L to "Saved Messages", TelegramProfiles(p).saved())
    }
    @Test fun savedMessagesRejectsOtherUserEvenIfTdlibReturnsAChat() = runBlocking {
        val p=Port { if (it is TdApi.GetMe) peer(8) else privateChat(9,9) }
        refused { TelegramProfiles(p).saved() }; Unit
    }
    @Test fun restrictedProxyDoesNotRequestFullInfoOrExposeNumericId() = runBlocking {
        val p=Port { when(it) { is TdApi.GetChat -> privateChat(33,2); is TdApi.GetUser -> peer(access=false); else -> error("Full data requested") } }
        val result=TelegramProfiles(p).load(33); assertNull(result.userId); assertFalse(result.canListPhotos); assertTrue(result.restrictedDetails)
    }
    @Test fun readsOnlyActiveHandlesAndPermittedBio() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetChat -> privateChat(9,2)
            is TdApi.GetUser -> peer().also { user -> user.usernames=TdApi.Usernames().also { names -> names.activeUsernames=arrayOf("live"); names.disabledUsernames=arrayOf("old") } }
            is TdApi.GetUserFullInfo -> TdApi.UserFullInfo().also { info -> info.bio=TdApi.FormattedText("Bio", emptyArray()) }
            else -> error("unexpected")
        } }
        val r=TelegramProfiles(p).load(9); assertEquals(listOf("live"),r.handles); assertEquals("Bio",r.about); assertEquals("First Last",r.title)
    }
    @Test fun privateCustomExceptionsAreNeverOverwritten() = runBlocking {
        val p=Port { check(it is TdApi.GetUserPrivacySettingRules); rules(TdApi.UserPrivacySettingRuleRestrictUsers(longArrayOf(22)),TdApi.UserPrivacySettingRuleAllowAll()) }
        val api=TelegramProfiles(p)
        assertEquals(Audience.CUSTOM,api.privacy(PrivacyKey.PHOTO))
        refused { api.setPrivacy(PrivacyKey.PHOTO,Audience.ALL,Audience.NOBODY) }
        assertFalse(p.sent.any { it is TdApi.SetUserPrivacySettingRules })
    }
    @Test fun privacyChangesAreConfirmedByServerWithExactRules() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetUserPrivacySettingRules -> rules(TdApi.UserPrivacySettingRuleRestrictAll())
            is TdApi.SetUserPrivacySettingRules -> { assertTrue(it.setting is TdApi.UserPrivacySettingShowBio); assertEquals(Audience.CONTACTS,audience(it.rules)); TdApi.Ok() }
            else -> error("unexpected")
        } }
        TelegramProfiles(p).setPrivacy(PrivacyKey.BIO,Audience.NOBODY,Audience.CONTACTS)
        assertEquals(2,p.sent.size)
    }
    @Test fun nobodyIsDefaultAndUnknownRuleSequencesStayCustom() {
        assertEquals(Audience.NOBODY,audience(rules()))
        assertEquals(Audience.CUSTOM,audience(rules(TdApi.UserPrivacySettingRuleAllowBots())))
        assertEquals(Audience.CONTACTS,audience(rules(TdApi.UserPrivacySettingRuleAllowContacts())))
    }
    @Test fun staleAdminRightsCannotMutateChannel() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetChat -> TdApi.Chat().also { c-> c.id=50; c.title="channel"; c.type=TdApi.ChatTypeSupergroup(13,true) }
            is TdApi.GetSupergroup -> TdApi.Supergroup().also { g-> g.status=TdApi.ChatMemberStatusMember() }
            is TdApi.GetSupergroupFullInfo -> TdApi.SupergroupFullInfo()
            else -> error("unauthorized write")
        } }
        refused { TelegramProfiles(p).description(50,"new") }; Unit
    }
    @Test fun ownerAndAdminChangeInfoAreDistinctFromReadRights() {
        assertTrue(canEditInfo(TdApi.ChatMemberStatusCreator(false,true)))
        assertFalse(canEditInfo(TdApi.ChatMemberStatusCreator(false,false)))
        assertTrue(canEditInfo(TdApi.ChatMemberStatusAdministrator(false,TdApi.ChatAdministratorRights().also { it.canChangeInfo=true })))
        assertFalse(canEditInfo(TdApi.ChatMemberStatusAdministrator(false,TdApi.ChatAdministratorRights().also { it.canDeleteMessages=true })))
    }
    @Test fun editableBotDefaultTextIsNotOverwrittenAfterDrift() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetUser -> peer().also { u->u.type=TdApi.UserTypeBot().also { b->b.canBeEdited=true } }
            is TdApi.GetBotInfoDescription -> { assertEquals("",it.languageCode); TdApi.Text("newer") }
            else -> error("wrong write")
        } }
        refused { TelegramProfiles(p).editBot(2,"older","new") }; Unit
    }
    @Test fun selfLimitsUseServerOptionNotAStaticPremiumLimit() = runBlocking {
        val p=Port { when(it) {
            is TdApi.GetOption -> { assertEquals("bio_length_max",it.name); TdApi.OptionValueInteger(2) }
            is TdApi.SetBio -> TdApi.Ok()
            else -> error("unexpected")
        } }
        val api=TelegramProfiles(p); refused { api.bio("abc") }; api.bio("🙂🙂")
        assertEquals(1,p.sent.count { it is TdApi.SetBio })
    }
    @Test fun deviceRevocationExcludesCurrentAndMissingSessions() = runBlocking {
        val p=Port { check(it is TdApi.GetActiveSessions); TdApi.Sessions(arrayOf(TdApi.Session().also { s-> s.id=10; s.isCurrent=true }),90) }
        refused { TelegramProfiles(p).terminate(10) }; refused { TelegramProfiles(p).terminate(11) }; Unit
    }
    @Test fun permissionErrorsDoNotExposeTheNativePayload() = runBlocking {
        val why=refused { TelegramProfiles(Port { TdApi.Error(403,"sensitive native payload") }).load(null) }
        assertFalse(why.explanation.contains("sensitive"))
    }
    @Test fun cacheCannotReadOutsideAccountMediaIncludingSymlinks() {
        val temp=Files.createTempDirectory("profile-test").toFile()
        try {
            val media=temp.resolve("media").apply { mkdir() }; val secret=temp.resolve("other").apply { writeText("synthetic") }
            val thumb=media.resolve("thumb").apply { writeText("synthetic") }
            val sym=media.resolve("link"); Files.createSymbolicLink(sym.toPath(),secret.toPath())
            assertNull(safePhoto(media,secret.path)); assertNull(safePhoto(media,sym.path)); assertEquals(thumb.canonicalFile,safePhoto(media,thumb.path))
        } finally { temp.deleteRecursively() }
    }
    @Test fun galleryUsesBoundedSizesAndRawResultsForOffset() = runBlocking {
        fun size(d:Int)=TdApi.PhotoSize().also { it.width=d; it.height=d; it.photo=TdApi.File().also { f->f.id=d } }
        val p=Port { check(it is TdApi.GetUserProfilePhotos && it.limit == 12 && it.offset == 0); TdApi.ChatPhotos(4,arrayOf(TdApi.ChatPhoto().also { photo->photo.sizes=arrayOf(size(160),size(450),size(900)) },TdApi.ChatPhoto())) }
        val page=TelegramProfiles(p).photos(2,0); assertEquals(450,page.files.single().id); assertEquals(2,page.nextOffset)
    }
}
