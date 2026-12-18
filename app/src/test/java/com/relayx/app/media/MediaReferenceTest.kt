package com.relayx.app.media

import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class MediaReferenceTest {
    private fun photo(): TdApi.Message = TdApi.Message().apply {
        content = TdApi.MessagePhoto().apply {
            photo = TdApi.Photo().apply {
                sizes = arrayOf(
                    TdApi.PhotoSize().apply { width = 24; height = 24; photo = TdApi.File().apply { id = 1 } },
                    TdApi.PhotoSize().apply { width = 480; height = 320; photo = TdApi.File().apply { id = 2 } })
            }
        }
    }
    @Test fun largestAvailablePhotoIsSelected() { assertEquals(2, attachment(photo())!!.file.id) }
    @Test fun secretAndSpoilerPhotosAreNotDecoded() {
        val m = photo(); val p = m.content as TdApi.MessagePhoto
        p.isSecret = true; assertNull(attachment(m))
        p.isSecret = false; p.hasSpoiler = true; assertNull(attachment(m))
    }
    @Test fun selfDestructAndRestrictedContentAreNotUnwrapped() {
        val m = photo(); m.selfDestructType = TdApi.MessageSelfDestructTypeTimer(10)
        assertNull(attachment(m)); m.selfDestructType = null; m.restrictionInfo = TdApi.RestrictionInfo()
        assertNull(attachment(m))
    }
    @Test fun editedContentOverridesStaleInitialMessage() {
        val m = photo()
        assertNull(attachment(m, TdApi.MessageText()))
    }
    @Test fun voiceRefDoesNotUseRemoteFilenameOrPath() {
        val m = TdApi.Message().apply {
            content = TdApi.MessageVoiceNote().apply {
                voiceNote = TdApi.VoiceNote().apply { voice = TdApi.File().apply { id = 17 }; mimeType = "audio/ogg" }
            }
        }
        val r = attachment(m)!!
        assertEquals(MediaKind.VOICE,r.kind); assertEquals(17,r.file.id); assertEquals("Voice note",r.name)
    }
}
