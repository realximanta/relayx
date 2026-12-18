package com.relayx.app.ui

import com.relayx.app.auth.AccountSessionPort
import com.relayx.app.links.safebrowser.SafeLinks
import com.relayx.app.messaging.ThreadMessage
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.TdApi
import kotlin.coroutines.resume

internal suspend fun AccountSessionPort.answer(request: TdApi.Function<*>): TdApi.Object =
    suspendCancellableCoroutine { cont -> send(request) { if (cont.isActive) cont.resume(it) } }

internal sealed interface SponsorGate {
    data object Loading : SponsorGate
    data class Blocked(val reason: String) : SponsorGate
    data class Ready(val ads: List<TdApi.SponsoredMessage> = emptyList(), val between: Int = 0) : SponsorGate
}

/** Never open an ad-free alternative timeline when Telegram returned an unsupported format.
 * Re-query each time the thread is opened. */
internal suspend fun loadSponsorGate(port: AccountSessionPort, chat: TdApi.Chat): SponsorGate {
    val needed = when (val type = chat.type) {
        is TdApi.ChatTypeSupergroup -> type.isChannel
        is TdApi.ChatTypePrivate -> {
            val user = port.answer(TdApi.GetUser(type.userId)) as? TdApi.User
                ?: return SponsorGate.Blocked("Couldn’t check this chat type. Reconnect and retry.")
            user.type is TdApi.UserTypeBot
        }
        else -> false
    }
    if (!needed) return SponsorGate.Ready()
    val result = port.answer(TdApi.GetChatSponsoredMessages(chat.id)) as? TdApi.SponsoredMessages
        ?: return SponsorGate.Blocked("Sponsored content is unavailable. Reconnect to open this chat.")
    val ads = result.messages.toList()
    if (ads.any { ad ->
            ad.content !is TdApi.MessageText || ad.sponsor.photo != null ||
                (ad.content as TdApi.MessageText).linkPreview != null ||
                ad.backgroundCustomEmojiId != 0L || !isAllowedSponsorLink(ad.sponsor.url) || SafeLinks.label(ad.sponsor.url) == null
        }) {
        return SponsorGate.Blocked("This chat has a sponsored format this version can’t display. Use the official Telegram app to view it.")
    }
    return SponsorGate.Ready(ads, result.messagesBetween.coerceAtLeast(0))
}

internal fun isAllowedSponsorLink(raw: String): Boolean = try {
    val parsed = java.net.URI(raw)
    !parsed.host.isNullOrBlank() && parsed.userInfo == null &&
        (parsed.scheme.equals("https", true) || (parsed.scheme.equals("tg", true) && parsed.host in setOf("resolve", "join", "boost")))
} catch (_: java.net.URISyntaxException) { false }

internal sealed interface TimelineItem {
    val key: String
    data class Message(val message: ThreadMessage) : TimelineItem { override val key = "m:" + message.id }
    data class Ad(val ad: TdApi.SponsoredMessage) : TimelineItem { override val key = "s:" + ad.messageId }
}

/** Input is oldest first. Reverse layout keeps the latest messages at the bottom without a
 * jump when older history is inserted. Zero spacing means one ad after the newest message. */
internal fun rowsForTimeline(messages: List<ThreadMessage>, load: SponsorGate.Ready): List<TimelineItem> = buildList {
    val ads = load.ads.iterator()
    if (ads.hasNext()) add(TimelineItem.Ad(ads.next()))
    messages.asReversed().forEachIndexed { index, item ->
        add(TimelineItem.Message(item))
        if (load.between > 0 && (index + 1) % load.between == 0 && ads.hasNext()) add(TimelineItem.Ad(ads.next()))
    }
}
