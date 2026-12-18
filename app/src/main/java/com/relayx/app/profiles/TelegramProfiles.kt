package com.relayx.app.profiles

import com.relayx.app.auth.AccountSessionPort
import java.io.File
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.TdApi

/** All reads and mutations use the same selected, authenticated TDLib session. Nothing is persisted here. */
internal class ProfileFailure(val explanation: String) : Exception(explanation)
private fun deny(message: String): Nothing = throw ProfileFailure(message)

internal data class ProfileInfo(
    val title: String, val kind: String, val chatId: Long? = null, val userId: Long? = null,
    val own: Boolean = false, val firstName: String = "", val lastName: String = "",
    val handles: List<String> = emptyList(), val about: String? = null,
    val avatar: TdApi.File? = null, val canEditDescription: Boolean = false,
    val editableBot: Boolean = false, val canListPhotos: Boolean = false,
    val commands: List<String> = emptyList(), val restrictedDetails: Boolean = false
)
internal enum class PrivacyKey(val label: String) {
    PHOTO("Profile photo"), LAST_SEEN("Last seen and online"), BIO("Bio"), PHONE("Phone number");
    fun td(): TdApi.UserPrivacySetting = when (this) {
        PHOTO -> TdApi.UserPrivacySettingShowProfilePhoto()
        LAST_SEEN -> TdApi.UserPrivacySettingShowStatus()
        BIO -> TdApi.UserPrivacySettingShowBio()
        PHONE -> TdApi.UserPrivacySettingShowPhoneNumber()
    }
}
internal enum class Audience(val label: String) { ALL("Everybody"), CONTACTS("My contacts"), NOBODY("Nobody"), CUSTOM("Custom rules (preserved)") }
internal fun audience(r: TdApi.UserPrivacySettingRules): Audience {
    val kinds = r.rules?.map { it.constructor } ?: return Audience.CUSTOM
    return when (kinds) {
        listOf(TdApi.UserPrivacySettingRuleAllowAll.CONSTRUCTOR) -> Audience.ALL
        listOf(TdApi.UserPrivacySettingRuleAllowContacts.CONSTRUCTOR),
        listOf(TdApi.UserPrivacySettingRuleAllowContacts.CONSTRUCTOR, TdApi.UserPrivacySettingRuleRestrictAll.CONSTRUCTOR) -> Audience.CONTACTS
        emptyList<Int>(), listOf(TdApi.UserPrivacySettingRuleRestrictAll.CONSTRUCTOR) -> Audience.NOBODY
        else -> Audience.CUSTOM
    }
}
internal data class DeviceSession(val id: Long, val title: String, val current: Boolean)
internal data class PhotoPage(val files: List<TdApi.File>, val nextOffset: Int?)
internal fun canEditInfo(status: TdApi.ChatMemberStatus?): Boolean = when (status) {
    is TdApi.ChatMemberStatusCreator -> status.isMember
    is TdApi.ChatMemberStatusAdministrator -> status.rights?.canChangeInfo == true
    else -> false
}

internal class TelegramProfiles(private val port: AccountSessionPort) {
    private suspend inline fun <reified T : TdApi.Object> read(f: TdApi.Function<*>): T {
        val value = suspendCancellableCoroutine { continuation ->
            port.send(f) { if (continuation.isActive) continuation.resume(it) }
        }
        if (value is TdApi.Error) deny(when (value.code) {
            401, 499 -> "This account session is no longer active."
            403 -> "Telegram did not allow this action for this account."
            429 -> "Telegram requested a pause. Try again later."
            else -> "Telegram could not complete this request (code ${value.code})."
        })
        return value as? T ?: deny("Unexpected response from Telegram.")
    }
    private fun handles(names: TdApi.Usernames?) = names?.activeUsernames.orEmpty().filter { it.isNotBlank() }.distinct()
    suspend fun load(chatId: Long?): ProfileInfo {
        if (chatId == null) return user(read<TdApi.User>(TdApi.GetMe()), null, true)
        val chat = read<TdApi.Chat>(TdApi.GetChat(chatId))
        if (chat.id != chatId) deny("Chat no longer available.")
        return when (val type = chat.type) {
            is TdApi.ChatTypePrivate -> user(byId(type.userId), chat, false)
            is TdApi.ChatTypeSecret -> user(byId(type.userId), chat, false)
            is TdApi.ChatTypeBasicGroup -> {
                val group = read<TdApi.BasicGroup>(TdApi.GetBasicGroup(type.basicGroupId))
                val full = try { read<TdApi.BasicGroupFullInfo>(TdApi.GetBasicGroupFullInfo(type.basicGroupId)) } catch (_: ProfileFailure) { null }
                ProfileInfo(chat.title.orEmpty(), "Group", chatId, about = full?.description,
                    avatar = chat.photo?.small, canEditDescription = full != null && group.isActive && canEditInfo(group.status),
                    restrictedDetails = full == null)
            }
            is TdApi.ChatTypeSupergroup -> {
                val group = read<TdApi.Supergroup>(TdApi.GetSupergroup(type.supergroupId))
                val full = try { read<TdApi.SupergroupFullInfo>(TdApi.GetSupergroupFullInfo(type.supergroupId)) } catch (_: ProfileFailure) { null }
                ProfileInfo(chat.title.orEmpty(), if (type.isChannel) "Channel" else "Group", chatId,
                    handles = handles(group.usernames), about = full?.description, avatar = chat.photo?.small,
                    canEditDescription = full != null && canEditInfo(group.status), restrictedDetails = full == null)
            }
            else -> ProfileInfo(chat.title.orEmpty(), "Chat", chatId, avatar = chat.photo?.small)
        }
    }
    private suspend fun byId(id: Long) = read<TdApi.User>(TdApi.GetUser(id)).also { if (it.id != id) deny("Profile no longer available.") }
    private suspend fun user(u: TdApi.User, chat: TdApi.Chat?, own: Boolean): ProfileInfo {
        val bot = u.type as? TdApi.UserTypeBot
        val access = own || u.haveAccess
        val full = if (access) try { read<TdApi.UserFullInfo>(TdApi.GetUserFullInfo(u.id)) } catch (_: ProfileFailure) { null } else null
        return ProfileInfo(title = listOf(u.firstName, u.lastName).filterNot { it.isNullOrBlank() }.joinToString(" ").ifBlank { chat?.title ?: "Telegram user" },
            kind = if (own) "My profile" else if (bot != null) "Bot" else "Telegram user",
            chatId = chat?.id, userId = u.id.takeIf { access }, own = own,
            firstName = u.firstName.orEmpty(), lastName = u.lastName.orEmpty(), handles = handles(u.usernames),
            avatar = u.profilePhoto?.small, about = full?.bio?.text ?: full?.botInfo?.description,
            editableBot = access && bot?.canBeEdited == true, canListPhotos = access, restrictedDetails = full == null,
            commands = full?.botInfo?.commands.orEmpty().map { "/${it.command} · ${it.description}" })
    }
    suspend fun saved(): Pair<Long, String> {
        val self = read<TdApi.User>(TdApi.GetMe())
        val chat = read<TdApi.Chat>(TdApi.CreatePrivateChat(self.id, false))
        if (chat.id == 0L || (chat.type as? TdApi.ChatTypePrivate)?.userId != self.id) deny("Saved Messages is unavailable.")
        return chat.id to "Saved Messages"
    }
    suspend fun rename(first: String, last: String) {
        val a = first.trim(); val b = last.trim()
        if (a.isEmpty() || a.codePointCount(0,a.length) > 64 || b.codePointCount(0,b.length) > 64) deny("Use a first name and at most 64 characters per name.")
        read<TdApi.Ok>(TdApi.SetName(a, b))
    }
    suspend fun bio(text: String) {
        if (text.any { it == '\n' || it == '\r' }) deny("Bio must fit on one line.")
        val max = read<TdApi.OptionValueInteger>(TdApi.GetOption("bio_length_max")).value
        if (max <= 0 || text.codePointCount(0, text.length) > max) deny("Bio exceeds your account's limit.")
        read<TdApi.Ok>(TdApi.SetBio(text))
    }
    suspend fun description(chatId: Long, text: String) {
        if (text.codePointCount(0,text.length) > 255) deny("Use at most 255 characters.")
        if (!load(chatId).canEditDescription) deny("Editing the description is not allowed.")
        read<TdApi.Ok>(TdApi.SetChatDescription(chatId, text))
    }
    suspend fun botDefaultDescription(id: Long): String {
        if ((byId(id).type as? TdApi.UserTypeBot)?.canBeEdited != true) deny("You can't edit this bot.")
        return read<TdApi.Text>(TdApi.GetBotInfoDescription(id, "")).text.orEmpty()
    }
    suspend fun editBot(id: Long, expected: String, text: String) {
        if (botDefaultDescription(id) != expected) deny("The default bot description changed. Reopen the editor.")
        read<TdApi.Ok>(TdApi.SetBotInfoDescription(id, "", text))
    }
    suspend fun privacy(key: PrivacyKey) = audience(read<TdApi.UserPrivacySettingRules>(TdApi.GetUserPrivacySettingRules(key.td())))
    suspend fun setPrivacy(key: PrivacyKey, previous: Audience, selected: Audience) {
        if (previous == Audience.CUSTOM || selected == Audience.CUSTOM) deny("Custom exceptions will not be overwritten.")
        if (privacy(key) != previous) deny("Privacy rules changed. Reload before editing.")
        val rules: Array<TdApi.UserPrivacySettingRule> = when (selected) {
            Audience.ALL -> arrayOf(TdApi.UserPrivacySettingRuleAllowAll())
            Audience.CONTACTS -> arrayOf(TdApi.UserPrivacySettingRuleAllowContacts(), TdApi.UserPrivacySettingRuleRestrictAll())
            Audience.NOBODY -> arrayOf(TdApi.UserPrivacySettingRuleRestrictAll())
            Audience.CUSTOM -> deny("Unsupported audience.")
        }
        read<TdApi.Ok>(TdApi.SetUserPrivacySettingRules(key.td(), TdApi.UserPrivacySettingRules(rules)))
    }
    suspend fun photos(userId: Long, offset: Int): PhotoPage {
        require(offset >= 0)
        val set = read<TdApi.ChatPhotos>(TdApi.GetUserProfilePhotos(userId, offset, 12))
        val photos = set.photos.orEmpty()
        val files = photos.mapNotNull { image ->
            val sizes = image.sizes.orEmpty().filter { it.width > 0 && it.height > 0 && it.photo != null }
            (sizes.filter { maxOf(it.width, it.height) <= 640 }.maxByOrNull { maxOf(it.width,it.height) }
                ?: sizes.minByOrNull { maxOf(it.width,it.height) })?.photo
        }
        return PhotoPage(files, (offset + photos.size).takeIf { photos.isNotEmpty() && it < set.totalCount })
    }
    suspend fun image(file: TdApi.File): TdApi.File {
        if (file.local?.isDownloadingCompleted == true) return file
        if (file.local?.canBeDownloaded != true || file.size > 8_000_000) deny("This photo is not available.")
        return read<TdApi.File>(TdApi.DownloadFile(file.id, 8, 0, 0, true)).also {
            if (it.id != file.id || it.local?.isDownloadingCompleted != true) deny("Photo has not finished downloading.")
        }
    }
    suspend fun devices() = read<TdApi.Sessions>(TdApi.GetActiveSessions()).sessions.orEmpty().map {
        DeviceSession(it.id, listOf(it.applicationName,it.deviceModel).filterNot { s -> s.isNullOrBlank() }.joinToString(" · ").ifBlank { "Telegram session" }, it.isCurrent)
    }
    suspend fun terminate(id: Long) {
        if (devices().none { it.id == id && !it.current }) deny("This session cannot be ended here.")
        read<TdApi.Ok>(TdApi.TerminateSession(id))
    }
}

internal fun safePhoto(root: File, path: String): File? {
    if (path.isBlank()) return null
    val file = File(path).canonicalFile
    val parent = root.canonicalFile
    return file.takeIf { it.toPath().startsWith(parent.toPath()) && it.isFile && it.length() in 1..8_000_000L }
}
