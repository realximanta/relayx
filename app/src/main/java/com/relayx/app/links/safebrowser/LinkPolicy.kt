package com.relayx.app.links.safebrowser

import org.drinkless.tdlib.TdApi
import java.net.IDN
import java.net.URI
import java.util.Locale

/** Parse only. Do not resolve DNS, preload URLs, save history, or contact TDLib on render. */
internal object LinkPolicy {
    internal class Destination internal constructor(
        val url: String,
        val origin: String,
        val secure: Boolean,
        val publicUsername: String?,
    )

    private val username = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
    private val invite = Regex("[A-Za-z0-9_-]{1,128}")
    private val reserved = setOf("addlist", "addstickers", "addemoji", "boost", "c", "confirmphone",
        "contact", "giftcode", "invoice", "iv", "joinchat", "login", "m", "nft", "proxy", "s",
        "setlanguage", "share", "socks", "web", "bg", "addtheme", "premium_offer", "resolve")
    private val local = setOf("localhost", "local", "internal", "home", "lan", "localdomain", "onion")
    private val hostnameLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    private fun clean(s: String) = s.isNotEmpty() && s.length <= 8192 &&
        s.none { it <= ' ' || it == '\u007f' || it == '\\' || Character.getType(it) == Character.FORMAT.toInt() }

    fun parse(raw: String): Destination? {
        if (!clean(raw)) return null
        val uri = try { URI(raw) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme == "tg") return telegramAlias(uri)?.let(::parse)
        if (scheme != "https" && scheme != "http") return null
        val authority = uri.rawAuthority ?: return null
        if (authority.isBlank() || authority.any { it == '@' || it == '%' || it == '[' || it == ']' }) return null
        val hostPart = authority.substringBefore(':')
        val portPart = authority.substringAfter(':', "")
        val port = if (':' in authority) {
            if (portPart.isEmpty() || portPart.length > 5 || !portPart.all { it in '0'..'9' }) return null
            portPart.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
        } else null
        val host = try { IDN.toASCII(hostPart, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT) }
                   catch (_: IllegalArgumentException) { return null }
        val labels = host.split('.')
        // Refuse literal IPs (including legacy numeric forms), single-label and local names.
        // This is a syntactic policy, not a DNS/redirect or browser sandbox guarantee.
        val tld = labels.last()
        if (host.length > 253 || labels.size < 2 || labels.any { !hostnameLabel.matches(it) } ||
            (tld.startsWith("0x") && tld.drop(2).all { it in "0123456789abcdef" }) ||
            !(tld.all { it in 'a'..'z' } || tld.startsWith("xn--")) || tld in local ||
            host == "home.arpa" || host.endsWith(".home.arpa")) return null
        val origin = "$scheme://$host" + if (port != null) ":$port" else ""
        val path = uri.rawPath.orEmpty()
        val canonical = origin + path + uri.rawQuery?.let { "?$it" }.orEmpty() + uri.rawFragment?.let { "#$it" }.orEmpty()
        val ascii = try { URI(canonical).toASCIIString() } catch (_: Exception) { return null }
        val user = if (scheme == "https" && host in setOf("t.me", "telegram.me") &&
            (port == null || port == 443) && uri.rawQuery == null && uri.rawFragment == null) {
            path.removePrefix("/").takeIf { username.matches(it) && it.lowercase(Locale.ROOT) !in reserved }
        } else null
        return Destination(ascii, origin, scheme == "https", user)
    }

    /** Only convert these passive previews. Never dispatch tg: to installed handlers, join a
     * channel, authorize a login, install a proxy, start a bot, or send a message. */
    private fun telegramAlias(uri: URI): String? {
        if (uri.rawUserInfo != null || uri.port != -1 || !uri.rawPath.isNullOrEmpty() || uri.rawFragment != null) return null
        val query = uri.rawQuery ?: return null
        val key = query.substringBefore('=')
        val value = query.substringAfter('=', "")
        return when (uri.rawAuthority?.lowercase(Locale.ROOT)) {
            "resolve" -> if (key == "domain" && username.matches(value) && value.lowercase(Locale.ROOT) !in reserved)
                "https://t.me/$value" else null
            "join" -> if (key == "invite" && invite.matches(value)) "https://t.me/+$value" else null
            "boost" -> if (key == "domain" && username.matches(value) && value.lowercase(Locale.ROOT) !in reserved)
                "https://t.me/boost/$value" else null
            else -> null
        }
    }
}

/** TDLib supplies UTF-16 offsets. Ignore malformed, unsupported or concealed/spoiler spans;
 * text links use the actual destination, never the visible anchor as an address. */
internal fun messageLinks(text: TdApi.FormattedText): List<String> {
    val body = text.text ?: return emptyList()
    val entities = text.entities.orEmpty()
    val spoilers = entities.filter { it.type is TdApi.TextEntityTypeSpoiler }
    val result = linkedSetOf<String>()
    for (entity in entities) {
        val start = entity.offset
        val end = start.toLong() + entity.length
        if (start < 0 || end <= start || end > body.length ||
            spoilers.any { start.toLong() < it.offset.toLong() + it.length && it.offset.toLong() < end }) continue
        val raw = when (val type = entity.type) {
            is TdApi.TextEntityTypeTextUrl -> type.url ?: continue
            is TdApi.TextEntityTypeUrl -> body.substring(start, end.toInt())
            is TdApi.TextEntityTypeMention -> {
                val handle = body.substring(start, end.toInt())
                if (!handle.startsWith('@') || !Regex("[A-Za-z][A-Za-z0-9_]{0,31}").matches(handle.drop(1))) continue
                "tg://resolve?domain=" + handle.drop(1)
            }
            else -> continue
        }
        if (LinkPolicy.parse(raw) != null) result.add(raw)
    }
    return result.toList()
}
