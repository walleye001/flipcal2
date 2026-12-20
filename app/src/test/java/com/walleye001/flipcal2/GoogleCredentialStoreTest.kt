package com.walleye001.flipcal2

import android.content.Context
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
import java.io.IOException
import java.security.GeneralSecurityException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class GoogleCredentialStoreTest : GoogleCredentialTestSupport() {
    @Test
    fun legacyCredentialsMigrateTogetherAndRemainReadableWithoutPlaintextStorage() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        val credentials = mapOf(MainActivity.KEY_CLIENT_ID to "synthetic.apps.googleusercontent.com",
            MainActivity.KEY_CLIENT_SECRET to "synthetic-secret", MainActivity.KEY_ACCESS_TOKEN to "synthetic-access",
            MainActivity.KEY_REFRESH_TOKEN to "synthetic-refresh")
        val editor = prefs.edit().clear()
        credentials.forEach { (key, value) -> editor.putString(key, value) }
        editor.commit()
        assertEquals(credentials[MainActivity.KEY_CLIENT_ID], MainActivity.getClientId(context))
        for ((key, value) in credentials) {
            assertFalse(prefs.getString(key, "")!!.contains(value))
            assertEquals(value, GoogleCredentialStore.read(context, key))
        }
    }

    @Test
    fun tamperingAndSwappedCredentialTypesAreRejected() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        GoogleCredentialStore.save(context, mapOf(MainActivity.KEY_CLIENT_SECRET to "synthetic-secret",
            MainActivity.KEY_ACCESS_TOKEN to "synthetic-access"))
        val secret = prefs.getString(MainActivity.KEY_CLIENT_SECRET, null)!!
        prefs.edit().putString(MainActivity.KEY_ACCESS_TOKEN, secret).commit()
        assertThrows(IOException::class.java) { GoogleCredentialStore.read(context, MainActivity.KEY_ACCESS_TOKEN) }
        prefs.edit().putString(MainActivity.KEY_CLIENT_SECRET, secret.dropLast(4) + "AAAA").commit()
        assertThrows(IOException::class.java) { GoogleCredentialStore.read(context, MainActivity.KEY_CLIENT_SECRET) }
        assertNull(GoogleCredentialStore.get(context, MainActivity.KEY_CLIENT_SECRET))
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("credentials unavailable"))
    }

    @Test
    fun encryptionFailurePreservesLegacyDataButNeverReturnsItAsUsableCredentials() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString(MainActivity.KEY_CLIENT_SECRET, "legacy-secret").commit()
        GoogleCredentialStore.cipherFactory = {
            object : CredentialCipher {
                override fun encrypt(plaintext: ByteArray): ByteArray = throw GeneralSecurityException("Unavailable")
                override fun decrypt(ciphertext: ByteArray): ByteArray = throw GeneralSecurityException("Unavailable")
                override fun deleteKey() = Unit
            }
        }
        assertThrows(IOException::class.java) { GoogleCredentialStore.read(context, MainActivity.KEY_CLIENT_SECRET) }
        assertEquals("legacy-secret", prefs.getString(MainActivity.KEY_CLIENT_SECRET, null))
        assertNull(GoogleCredentialStore.get(context, MainActivity.KEY_CLIENT_SECRET))
    }

    @Test
    fun configuringAndForgettingCredentialsKeepTokensEncryptedAndRemoveTheKey() {
        val context = RuntimeEnvironment.getApplication()
        val cipher = ICloudCredentialStoreTest.TestCipher()
        GoogleCredentialStore.cipherFactory = { cipher }
        GoogleSettings.configure(context, "synthetic.apps.googleusercontent.com", "synthetic-secret")
        GoogleCredentialStore.save(context, mapOf(MainActivity.KEY_ACCESS_TOKEN to "synthetic-access"))
        assertTrue(GoogleSettings.connected(context))
        GoogleSettings.forget(context)
        assertNull(GoogleCredentialStore.read(context, MainActivity.KEY_CLIENT_ID))
        assertNull(GoogleCredentialStore.read(context, MainActivity.KEY_ACCESS_TOKEN))
        assertTrue(cipher.deleted)
    }
}
