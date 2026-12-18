package com.relayx.app.messaging

import org.drinkless.tdlib.TdApi

internal enum class Delivery { PENDING, SENT, FAILED }
internal enum class MessageKind { TEXT, PHOTO, VIDEO, DOCUMENT, VOICE, OTHER }
internal data class ReactionCount(val emoji: String, val count: Int, val chosen: Boolean)
internal data class MessageRights(
    val edit: Boolean, val reply: Boolean, val forward: Boolean,
    val deleteForSelf: Boolean, val deleteForAll: Boolean
)
internal data class ThreadMessage(
    val id: Long, val chatId: Long, val text: String, val outgoing: Boolean,
    val timestamp: Int, val edited: Boolean, val sending: Delivery, val kind: MessageKind,
    val replyTo: Long?, val reactions: List<ReactionCount>, val sender: Long, val canRetry: Boolean,
    val source: TdApi.Message, val content: TdApi.MessageContent
)
internal data class SearchPage(val messages: List<ThreadMessage>, val next: Long)
internal data class ThreadState(
    val messages: List<ThreadMessage> = emptyList(), val loading: Boolean = false,
    val hasOlder: Boolean = true, val typing: Boolean = false, val readOutboxThrough: Long = 0,
    val chat: TdApi.Chat? = null, val canSendText: Boolean = false
)
internal class MessageActionException(message: String) : Exception(message)

internal fun TdApi.MessageSender?.key(): Long = when (this) {
    is TdApi.MessageSenderUser -> userId
    is TdApi.MessageSenderChat -> chatId
    else -> 0L
}
internal fun TdApi.MessageInteractionInfo?.reactionCounts(): List<ReactionCount> =
    this?.reactions?.reactions.orEmpty().mapNotNull { entry ->
        val emoji = (entry.type as? TdApi.ReactionTypeEmoji)?.emoji ?: return@mapNotNull null
        ReactionCount(emoji, entry.totalCount, entry.isChosen)
    }
internal fun TdApi.MessageContent.description(): Pair<MessageKind,String> = when (this) {
    is TdApi.MessageText -> MessageKind.TEXT to text.text.orEmpty()
    is TdApi.MessagePhoto -> MessageKind.PHOTO to caption?.text.orEmpty()
    is TdApi.MessageVideo -> MessageKind.VIDEO to caption?.text.orEmpty()
    is TdApi.MessageDocument -> MessageKind.DOCUMENT to caption?.text.orEmpty()
    is TdApi.MessageVoiceNote -> MessageKind.VOICE to caption?.text.orEmpty()
    is TdApi.MessageAudio -> MessageKind.OTHER to caption?.text.orEmpty().ifEmpty { "Audio" }
    is TdApi.MessageSticker -> MessageKind.OTHER to (sticker?.emoji.orEmpty() + " Sticker").trim()
    is TdApi.MessageAnimatedEmoji -> MessageKind.OTHER to emoji.orEmpty()
    is TdApi.MessagePoll -> MessageKind.OTHER to poll?.question?.text.orEmpty().ifEmpty { "Poll" }
    is TdApi.MessageCall -> MessageKind.OTHER to if (isVideo) "Video call" else "Call"
    else -> MessageKind.OTHER to "Unsupported message"
}
internal fun TdApi.Message.toThreadMessage(): ThreadMessage? {
    val original = content ?: return null
    val restricted = restrictionInfo?.restrictionReason.orEmpty()
    // Never pass the original content to a UI renderer when the server marks it restricted.
    if (restricted.isNotEmpty()) return null
    val (kind, text) = original.description()
    val failed = sendingState as? TdApi.MessageSendingStateFailed
    return ThreadMessage(id, chatId, text, isOutgoing, date, editDate > 0,
        when (sendingState) {
            is TdApi.MessageSendingStatePending -> Delivery.PENDING
            is TdApi.MessageSendingStateFailed -> Delivery.FAILED
            else -> Delivery.SENT
        },
        kind, (replyTo as? TdApi.MessageReplyToMessage)?.messageId, interactionInfo.reactionCounts(),
        senderId.key(), failed?.let {
            it.canRetry && !it.needAnotherSender && !it.needAnotherReplyQuote && !it.needDropReply && it.requiredPaidMessageStarCount == 0L
        } == true, this, original)
}
