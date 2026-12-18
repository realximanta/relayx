package com.relayx.app.tools

import org.drinkless.tdlib.TdApi
import org.junit.Assert.*
import org.junit.Test

class ToolsTest {
    private fun update(id: Int, count: Int, sound: Long = -1L, silent: Boolean = false, group: Int = 7) =
        TdApi.UpdateNotificationGroup(group, TdApi.NotificationGroupTypeMessages(), 9L, 9L, sound, count,
            arrayOf(TdApi.Notification(id, 1, silent, TdApi.NotificationTypeNewMessage())), intArrayOf())
    @Test fun repeatedAdditionDoesNotDuplicateAlert() {
        val ledger = AlertLedger()
        assertEquals(listOf(AlertLedger.Action.Show(7, 1)), ledger.apply(update(84, 1)))
        assertTrue(ledger.apply(update(84, 1)).isEmpty())
    }
    @Test fun mutedAndSilentUpdatesDoNotPost() {
        val ledger = AlertLedger()
        assertTrue(ledger.apply(update(90, 1, sound = 0)).isEmpty())
        assertTrue(ledger.apply(update(91, 1, silent = true)).isEmpty())
    }
    @Test fun removalClearsOnlyItsGroup() {
        val ledger = AlertLedger()
        ledger.apply(update(1, 1, group = 7))
        ledger.apply(update(2, 1, group = 8))
        assertEquals(listOf(AlertLedger.Action.Remove(7)), ledger.apply(update(1, 0)))
        assertTrue(ledger.apply(update(2, 1, group = 8)).isEmpty())
    }
    @Test fun restoreDoesNotReplayOldAndAccountsAreIndependent() {
        val group = TdApi.NotificationGroup(7, TdApi.NotificationGroupTypeMessages(), 9L, 1,
            update(75,1).addedNotifications)
        val ledger = AlertLedger()
        assertTrue(ledger.apply(TdApi.UpdateActiveNotifications(arrayOf(group))).isEmpty())
        assertTrue(ledger.apply(update(75, 1)).isEmpty())
        assertEquals(listOf(AlertLedger.Action.Show(7,1)), AlertLedger().apply(update(75, 1)))
    }
    @Test fun excludesCallsAndSecretGroups() {
        val ledger = AlertLedger()
        val event = update(20, 1)
        event.type = TdApi.NotificationGroupTypeCalls()
        assertTrue(ledger.apply(event).isEmpty())
        event.type = TdApi.NotificationGroupTypeSecretChat()
        assertTrue(ledger.apply(event).isEmpty())
    }
    @Test fun noHostOrPathInjection() {
        for (bad in listOf("../..","owner/.","owner/..","owner/%2f","owner/repo?x=y","https://evil.test","owner/repo/more"," user/repo")) {
            assertFalse(bad, DeveloperChecks.validRepo(bad))
        }
        for (v in DeveloperChecks.GitView.entries) {
            val u = DeveloperChecks.gitUrl("valid-owner/repo.name",v)
            assertEquals("api.github.com", u.host)
            assertEquals("https",u.protocol)
            assertEquals("per_page=1",u.query)
        }
    }
    @Test fun invalidSecretAndBodyBounds() {
        assertFalse(DeveloperChecks.validGitToken("bad\r\nvalue"))
        assertTrue(DeveloperChecks.validGitToken(""))
        assertFalse(DeveloperChecks.validBot("123:abc/redirect"))
        assertEquals(4, DeveloperChecks.bounded(byteArrayOf(1,2,3,4).inputStream(), 4).size)
        try {
            DeveloperChecks.bounded(ByteArray(5000).inputStream(), 4); fail("response cap")
        } catch (_: java.io.IOException) {}
    }
    @Test fun errorsNeverEchoRemoteSecrets() {
        assertTrue(DeveloperChecks.httpIssue(429).contains("Rate limited"))
        assertTrue(DeveloperChecks.httpIssue(307).contains("Redirect declined"))
        assertTrue(DeveloperChecks.httpIssue(403).contains("Access denied"))
    }
}
