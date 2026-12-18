package com.relayx.app.links.safebrowser

import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class LinkPolicyTest {
    @Test fun showsActualCanonicalOriginAndPortAndPreservesResource() {
        val dest = LinkPolicy.parse("HTTPS://EXAMPLE.org:8443/a%20b?q=x%2Fy#z")!!
        assertEquals("https://example.org:8443", dest.origin)
        assertEquals("https://example.org:8443/a%20b?q=x%2Fy#z", dest.url)
        assertTrue(dest.secure)
        assertFalse(LinkPolicy.parse("http://example.org")!!.secure)
    }
    @Test fun showsInternationalDomainInAscii() {
        assertEquals("https://xn--bcher-kva.de", LinkPolicy.parse("https://bücher.de/")!!.origin)
    }
    @Test fun requiresExplicitPublicWebSchemeAndValidAuthority() {
        listOf("example.org", "//example.org", "data:text/plain,hello", "file:///a", "intent://a",
            "javascript:void(0)", "content://a", "https://user@example.org/", "https://example.org\\a",
            "https://local.host:65536", "http://localhost/", "http://127.0.0.1", "http://10.1",
            "http://0x7f000001", "http://[::1]/", "http://printer.local", "http://home.arpa",
            "https://app.home.arpa", "https://bad.org\n", "https://exa\u202Emple.org", "https://exa%6dple.org"
        ).forEach { assertNull(it, LinkPolicy.parse(it)) }
    }
    @Test fun telegramLinksAreOnlyPassivePreviewsOrExplicitHandleLookups() {
        val a = LinkPolicy.parse("tg://resolve?domain=Public_Channel")!!
        assertEquals("Public_Channel", a.publicUsername)
        assertEquals("https://t.me/Public_Channel", a.url)
        assertEquals("https://t.me/+ExampleToken", LinkPolicy.parse("tg://join?invite=ExampleToken")!!.url)
        assertEquals("https://t.me/boost/public_channel", LinkPolicy.parse("tg://boost?domain=public_channel")!!.url)
        listOf("tg://login?token=hello", "tg://resolve?domain=name&start=run",
            "tg://resolve?domain=login", "tg://resolve?domain=a/b", "tg://proxy?server=abc")
            .forEach { assertNull(it, LinkPolicy.parse(it)) }
        assertNull(LinkPolicy.parse("https://t.me/confirmphone")!!.publicUsername)
        assertNull(LinkPolicy.parse("https://t.me/name?start=run")!!.publicUsername)
        assertNull(LinkPolicy.parse("https://t.me.example.org/username")!!.publicUsername)
        assertNull(LinkPolicy.parse("https://t.me:1234/username")!!.publicUsername)
    }
    @Test fun actualTextEntityDestinationWinsAndBadBoundsAreIgnored() {
        val line = "📎 Site @example"
        val target = "https://website.example/actual"
        val items = arrayOf(
            TdApi.TextEntity(3, 4, TdApi.TextEntityTypeTextUrl(target)),
            TdApi.TextEntity(8, 8, TdApi.TextEntityTypeMention()),
            TdApi.TextEntity(Int.MAX_VALUE, 3, TdApi.TextEntityTypeUrl()),
            TdApi.TextEntity(3, 4, TdApi.TextEntityTypeTextUrl("content://private")))
        assertEquals(listOf(target, "tg://resolve?domain=example"), messageLinks(TdApi.FormattedText(line, items)))
    }
    @Test fun neverExposeLinksConcealedBySpoilers() {
        val url = "https://example.org"
        val entities = arrayOf(TdApi.TextEntity(0, url.length, TdApi.TextEntityTypeUrl()),
            TdApi.TextEntity(0, 3, TdApi.TextEntityTypeSpoiler()))
        assertTrue(messageLinks(TdApi.FormattedText(url, entities)).isEmpty())
    }
}
