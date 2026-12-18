package com.relayx.app.media

import org.drinkless.tdlib.TdApi

internal enum class MediaKind { PHOTO, VIDEO, DOCUMENT, VOICE }
internal data class MediaRef(val file: TdApi.File, val kind: MediaKind, val name: String, val mime: String)

internal fun attachment(message: TdApi.Message, content: TdApi.MessageContent = message.content): MediaRef? {
    // Unsupported content stays closed; never unwrap self-destruct, spoiler, paid or restricted messages.
    if (message.selfDestructType != null || message.restrictionInfo != null || message.ephemeralContent != null) return null
    return when (val c = content) {
        is TdApi.MessagePhoto -> if (c.isSecret || c.hasSpoiler) null else c.photo.sizes
            .maxByOrNull { it.width.toLong() * it.height }?.let { MediaRef(it.photo, MediaKind.PHOTO, "Photo", "image/jpeg") }
        is TdApi.MessageVideo -> if (c.isSecret || c.hasSpoiler) null else
            MediaRef(c.video.video, MediaKind.VIDEO, "Video", "video/mp4")
        is TdApi.MessageVoiceNote -> MediaRef(c.voiceNote.voice, MediaKind.VOICE, "Voice note", c.voiceNote.mimeType.orEmpty())
        is TdApi.MessageDocument -> MediaRef(c.document.document, MediaKind.DOCUMENT,
            MediaBounds.displayName(c.document.fileName), c.document.mimeType.orEmpty())
        else -> null
    }
}
