package com.relayx.app.media

import com.relayx.app.auth.AccountSessionPort
import org.drinkless.tdlib.TdApi

internal data class AttachmentRights(val photos:Boolean=false, val videos:Boolean=false, val docs:Boolean=false, val voice:Boolean=false) {
    val any get() = photos || videos || docs || voice
    fun permits(c: TdApi.InputMessageContent?) = when(c) {
        is TdApi.InputMessagePhoto -> photos
        is TdApi.InputMessageVideo -> videos
        is TdApi.InputMessageVoiceNote -> voice
        is TdApi.InputMessageDocument -> docs
        else -> false
    }
    companion object {
        fun from(p: TdApi.ChatPermissions?) = AttachmentRights(p?.canSendPhotos==true,p?.canSendVideos==true,
            p?.canSendDocuments==true,p?.canSendVoiceNotes==true)
        fun member(p: TdApi.ChatPermissions?, status: TdApi.ChatMemberStatus?, channel:Boolean):AttachmentRights = when(status) {
            is TdApi.ChatMemberStatusCreator -> if (status.isMember) AttachmentRights(true,true,true,true) else AttachmentRights()
            is TdApi.ChatMemberStatusAdministrator -> if (!channel || status.rights.canPostMessages)
                AttachmentRights(true,true,true,true) else AttachmentRights()
            is TdApi.ChatMemberStatusMember -> if (channel) AttachmentRights() else from(p)
            is TdApi.ChatMemberStatusRestricted -> if (!channel && status.isMember) {
                val a=from(p); val b=from(status.permissions)
                AttachmentRights(a.photos && b.photos,a.videos && b.videos,a.docs && b.docs,a.voice && b.voice)
            } else AttachmentRights()
            else -> AttachmentRights()
        }
    }
}

/** Rights here are a local preflight, never a substitute for the SendMessage server response. */
internal fun attachmentRights(port: AccountSessionPort, chatId:Long, done:(AttachmentRights)->Unit) {
    port.send(TdApi.GetChat(chatId)) { result ->
        val chat = result as? TdApi.Chat
        when(val type=chat?.type) {
            is TdApi.ChatTypePrivate -> done(AttachmentRights.from(chat.permissions))
            is TdApi.ChatTypeBasicGroup -> port.send(TdApi.GetBasicGroup(type.basicGroupId)) {
                done(AttachmentRights.member(chat.permissions,(it as? TdApi.BasicGroup)?.status,false))
            }
            is TdApi.ChatTypeSupergroup -> port.send(TdApi.GetSupergroup(type.supergroupId)) {
                done(AttachmentRights.member(chat.permissions,(it as? TdApi.Supergroup)?.status,type.isChannel))
            }
            else -> done(AttachmentRights())
        }
    }
}
