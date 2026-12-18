package com.relayx.app.media

import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class AttachmentRightsTest {
    private fun photo() = TdApi.ChatPermissions().apply { canSendPhotos = true }
    @Test fun allowOnlyExactCategoriesByDefault() {
        val r=AttachmentRights.from(photo())
        assertTrue(r.permits(TdApi.InputMessagePhoto()))
        assertFalse(r.permits(TdApi.InputMessageVoiceNote()))
        assertFalse(r.permits(TdApi.InputMessageDocument()))
        assertFalse(r.permits(TdApi.InputMessageVideo()))
    }
    @Test fun restrictedUserInheritsIntersectionAndMustBeMember() {
        val restricted=TdApi.ChatMemberStatusRestricted().apply { isMember=true; permissions=TdApi.ChatPermissions().apply { canSendDocuments=true } }
        assertFalse(AttachmentRights.member(photo(),restricted,false).any)
        restricted.permissions=photo(); assertTrue(AttachmentRights.member(photo(),restricted,false).photos)
        restricted.isMember=false; assertFalse(AttachmentRights.member(photo(),restricted,false).photos)
    }
    @Test fun channelPostingRequiresActualAdminPostRightOrCreator() {
        val admin=TdApi.ChatMemberStatusAdministrator().apply { rights=TdApi.ChatAdministratorRights() }
        assertFalse(AttachmentRights.member(photo(),admin,true).any); assertTrue(AttachmentRights.member(null,admin,false).voice)
        admin.rights.canPostMessages=true; assertTrue(AttachmentRights.member(null,admin,true).voice)
        assertFalse(AttachmentRights.member(photo(),TdApi.ChatMemberStatusMember(),true).any)
        assertTrue(AttachmentRights.member(null,TdApi.ChatMemberStatusCreator().apply { isMember=true },true).photos)
    }
    @Test fun missingOrBannedMembershipFailsClosed() {
        assertFalse(AttachmentRights.from(null).any)
        assertFalse(AttachmentRights.member(photo(),null,false).any)
        assertFalse(AttachmentRights.member(photo(),TdApi.ChatMemberStatusBanned(),false).any)
    }
}
