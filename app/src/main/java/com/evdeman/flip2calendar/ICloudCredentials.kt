package com.evdeman.flip2calendar

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class ICloudCredentials(val email: String, val password: String, val accountId: UUID = UUID.randomUUID())

internal interface CredentialCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
    fun deleteKey()
}

internal class ICloudCredentialStore(
    context: Context,
    private val cipher: CredentialCipher = KeystoreCredentialCipher()
) {
    private val file = AtomicFile(File(context.applicationContext.noBackupFilesDir, "icloud-account.enc"))

    @Synchronized
    fun save(credentials: ICloudCredentials) {
        require(credentials.email.isNotBlank() && credentials.password.isNotBlank()) {
            "Apple Account email and app-specific password are required"
        }
        val existing = load()
        require(existing == null || existing.accountId == credentials.accountId &&
            existing.email.equals(credentials.email, ignoreCase = true)) {
            "Disconnect the existing iCloud account before connecting another"
        }
        val plaintext = JSONObject().put("email", credentials.email).put("password", credentials.password)
            .put("accountId", credentials.accountId.toString())
            .toString().toByteArray(Charsets.UTF_8)
        val encrypted = try {
            cipher.encrypt(plaintext)
        } finally {
            plaintext.fill(0)
        }
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        } finally {
            encrypted.fill(0)
        }
    }

    @Synchronized
    fun load(): ICloudCredentials? {
        if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) return null
        val encrypted = file.readFully()
        val plaintext = try {
            cipher.decrypt(encrypted)
        } finally {
            encrypted.fill(0)
        }
        return try {
            val json = JSONObject(plaintext.toString(Charsets.UTF_8))
            ICloudCredentials(json.getString("email"), json.getString("password"), UUID.fromString(json.getString("accountId")))
        } finally {
            plaintext.fill(0)
        }
    }

    @Synchronized
    fun remove() {
        file.delete()
        cipher.deleteKey()
        if (listOf(file.baseFile, File(file.baseFile.path + ".bak"), File(file.baseFile.path + ".new"))
                .any { it.exists() }) {
            throw IOException("Could not remove iCloud account credentials")
        }
    }
}

private class KeystoreCredentialCipher : CredentialCipher {
    private val keyStore: KeyStore
        get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun encrypt(plaintext: ByteArray): ByteArray {
        val store = keyStore
        val key = (store.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore"
        ).apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
        }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        check(iv.size == IV_SIZE) { "Unexpected credential encryption IV size" }
        return iv + cipher.doFinal(plaintext)
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size > IV_SIZE) { "Invalid encrypted account data" }
        val key = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            ?: throw IOException("iCloud account encryption key is unavailable")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, IV_SIZE)))
        return cipher.doFinal(ciphertext, IV_SIZE, ciphertext.size - IV_SIZE)
    }

    override fun deleteKey() {
        keyStore.deleteEntry(KEY_ALIAS)
    }

    companion object {
        private const val KEY_ALIAS = "flipcal2.icloud.credentials"
        private const val IV_SIZE = 12
    }
}
