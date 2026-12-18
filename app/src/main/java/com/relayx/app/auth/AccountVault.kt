package com.relayx.app.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class SavedAccount(val id: String, val removing: Boolean = false, val closed: Boolean = false)

internal class AccountVault(context: Context) {
    private val root = File(context.noBackupFilesDir, "telegram-accounts")
    private val prefs = context.getSharedPreferences("relayx-account-index", Context.MODE_PRIVATE)
    private val keys get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun accounts(): List<SavedAccount> = prefs.getStringSet("ids", emptySet()).orEmpty()
        .sorted().map { SavedAccount(it, prefs.getBoolean("remove.$it", false), prefs.getBoolean("closed.$it", false)) }
    fun active(): String? = prefs.getString("active", null)
    fun select(id: String?) { check(prefs.edit().putString("active", id).commit()) }
    fun create(): String {
        val id = UUID.randomUUID().toString()
        check(prefs.edit().putStringSet("ids", accounts().map { it.id }.toSet() + id).commit())
        return id
    }
    fun markRemoving(id: String, removing: Boolean) {
        check(prefs.edit().putBoolean("remove.$id", removing).commit())
    }
    fun mayHaveSession(id: String): Boolean = prefs.getBoolean("initialized.$id", false) ||
        File(directory(id), "db").exists() || File(directory(id), "media").exists()
    fun markInitializationStarted(id: String) {
        check(prefs.edit().putBoolean("initialized.$id", true).commit())
    }
    fun markClosed(id: String) {
        check(prefs.getBoolean("remove.$id", false))
        check(prefs.edit().putBoolean("closed.$id", true).commit())
    }
    fun directory(id: String): File {
        require(UUID.fromString(id).toString() == id)
        return File(root, id)
    }
    private fun alias(id: String) = "relayx.tdlib.$id"
    fun databaseKey(id: String): ByteArray {
        val dir = directory(id)
        val envelope = File(dir, "database-key")
        val store = keys
        if (envelope.exists()) {
            val key = store.getKey(alias(id), null) as? SecretKey ?: error("Key unavailable")
            val bytes = envelope.readBytes()
            require(bytes.size == 60)
            return Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
                updateAAD(id.toByteArray(Charsets.UTF_8))
                doFinal(bytes.copyOfRange(12, bytes.size))
            }
        }
        // Never regenerate a missing key for an existing database.
        check(!File(dir, "db").exists() && !File(dir, "media").exists())
        check(dir.mkdirs() || dir.isDirectory)
        if (store.containsAlias(alias(id))) store.deleteEntry(alias(id))
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias(id), KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
            check(cipher.iv.size == 12)
            val temporary = File(dir, "database-key.tmp")
            temporary.outputStream().use { stream ->
                stream.write(cipher.iv + cipher.doFinal(raw))
                stream.fd.sync()
            }
            check(temporary.renameTo(envelope))
            return raw
        } catch (e: Exception) {
            raw.fill(0)
            throw e
        }
    }

    /** Only call after the matching TDLib client reports Closed. */
    fun removeClosed(id: String) {
        check(prefs.getBoolean("closed.$id", false))
        val dir = directory(id)
        val store = keys
        if (store.containsAlias(alias(id))) store.deleteEntry(alias(id))
        check(!dir.exists() || dir.deleteRecursively())
        check(prefs.edit().putStringSet("ids", accounts().map { it.id }.toSet() - id)
            .remove("remove.$id").remove("closed.$id").remove("initialized.$id").apply { if (active() == id) remove("active") }.commit())
    }
}
