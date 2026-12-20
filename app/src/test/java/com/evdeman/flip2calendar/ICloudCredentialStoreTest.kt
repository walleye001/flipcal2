package com.evdeman.flip2calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ICloudCredentialStoreTest {
    private class TestCipher : CredentialCipher {
        private val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        var deleted = false
        override fun encrypt(plaintext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plaintext)
        }
        override fun decrypt(ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)))
            return cipher.doFinal(ciphertext, 12, ciphertext.size - 12)
        }
        override fun deleteKey() { deleted = true }
    }

    @Test
    fun persistsEncryptedOutsideBackupAndDeletesCredentialsAndKey() {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.noBackupFilesDir, "icloud-account.enc")
        val cipher = TestCipher()
        val store = ICloudCredentialStore(context, cipher)
        store.remove()
        cipher.deleted = false
        val credentials = ICloudCredentials("example@example.invalid", "fake-app-password")
        store.save(credentials)
        assertTrue(file.exists())
        val diskData = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(diskData.contains("example@example.invalid"))
        assertFalse(diskData.contains("fake-app-password"))
        val loaded = store.load()!!
        assertEquals("example@example.invalid", loaded.email)
        assertEquals("fake-app-password", loaded.password)
        assertEquals(credentials.accountId, loaded.accountId)
        assertThrows(IllegalArgumentException::class.java) {
            store.save(ICloudCredentials("other@example.invalid", "fake-other-password"))
        }
        assertEquals(credentials.accountId, store.load()!!.accountId)
        store.save(ICloudCredentials(credentials.email, "new-fake-password", credentials.accountId))
        assertEquals("new-fake-password", store.load()!!.password)
        store.remove()
        assertTrue(cipher.deleted)
        assertFalse(file.exists())
        assertNull(store.load())
    }
}
