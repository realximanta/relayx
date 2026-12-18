package com.relayx.app.links.safebrowser

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

/** Check actual Android Intent/Bundle behavior without contacting or opening a website. */
class BrowserIntentTest {
    @Test fun confirmedExternalLinkIsBrowserScopedWithoutCredentialsOrGrants() {
        val target = LinkPolicy.parse("https://site.example/path#anchor")!!
        val request = SafeLinks.browserIntent(target, "com.example.browser", false)
        assertEquals(Intent.ACTION_VIEW, request.action)
        assertEquals(target.url, request.dataString)
        assertEquals(setOf(Intent.CATEGORY_BROWSABLE), request.categories)
        assertEquals("com.example.browser", request.`package`)
        assertEquals(0, request.flags)
        assertNull(request.extras)
        assertNull(request.clipData)
    }

    @Test fun customTabAddsOnlyTheEmptySession() {
        val target = LinkPolicy.parse("https://site.example/path")!!
        val request = SafeLinks.browserIntent(target, "com.example.browser", true)
        val key = "android.support.customtabs.extra.SESSION"
        assertEquals(setOf(key), request.extras!!.keySet())
        assertNull(request.extras!!.getBinder(key))
    }
}
