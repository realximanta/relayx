package com.relayx.app

import androidx.test.platform.app.InstrumentationRegistry
import com.relayx.app.auth.AccountVault
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AccountVaultTest {
    @Test fun isolatedKeysRestoreAndCleanupIndependently() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AccountVault(context)
        val ids = (1..4).map { vault.create() }
        val keys = mutableListOf<ByteArray>()
        try {
            ids.forEach { keys.add(vault.databaseKey(it)) }
            assertEquals(4, ids.distinct().size)
            assertEquals(4, keys.map { it.toList() }.distinct().size)
            assertEquals(4, ids.map { vault.directory(it).canonicalPath }.distinct().size)
            vault.select(ids[1])
            val restored = AccountVault(context)
            assertEquals(ids[1], restored.active())
            assertTrue(restored.accounts().map { it.id }.containsAll(ids))
            assertArrayEquals(keys[1], restored.databaseKey(ids[1]))
            assertFalse(File(vault.directory(ids[1]), "database-key").readBytes().contentEquals(keys[1]))
            restored.markRemoving(ids[0], true)
            assertTrue(AccountVault(context).accounts().first { it.id == ids[0] }.removing)
            restored.markClosed(ids[0])
            assertTrue(AccountVault(context).accounts().first { it.id == ids[0] }.closed)
            restored.removeClosed(ids[0])
            assertFalse(vault.directory(ids[0]).exists())
            assertArrayEquals(keys[1], vault.databaseKey(ids[1]))
            assertEquals(ids[1], vault.active())
        } finally {
            keys.forEach { it.fill(0) }
            ids.filter { id -> vault.accounts().any { it.id == id } }.forEach { id ->
                vault.markRemoving(id, true); vault.markClosed(id); vault.removeClosed(id)
            }
        }
    }

    @Test fun cleanupRequiresPersistedClosureAndInitializationMarkerSurvivesRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AccountVault(context)
        val id = vault.create()
        try {
            assertFalse(vault.mayHaveSession(id))
            vault.markInitializationStarted(id)
            assertTrue(AccountVault(context).mayHaveSession(id))
            assertTrue(runCatching { vault.removeClosed(id) }.isFailure)
            vault.markRemoving(id, true)
            assertTrue(runCatching { vault.removeClosed(id) }.isFailure)
            assertTrue(vault.accounts().any { it.id == id })
        } finally { vault.markRemoving(id, true); vault.markClosed(id); vault.removeClosed(id) }
    }

    @Test fun lostEnvelopeDoesNotRekeyExistingDatabase() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AccountVault(context)
        val id = vault.create()
        try {
            vault.databaseKey(id).fill(0)
            File(vault.directory(id), "db").mkdirs()
            assertTrue(File(vault.directory(id), "database-key").delete())
            val result = runCatching { vault.databaseKey(id) }
            assertTrue(result.isFailure)
        } finally { vault.markRemoving(id, true); vault.markClosed(id); vault.removeClosed(id) }
    }
}
