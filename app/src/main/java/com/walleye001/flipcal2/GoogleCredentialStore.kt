package com.walleye001.flipcal2

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.Toast
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException

internal object GoogleCredentialStore {
    private const val PREFIX = "encrypted:v1:"
    private val lock = Any()
    internal var cipherFactory: () -> CredentialCipher = { KeystoreCredentialCipher("flipcal2.google.credentials") }

    private fun prefs(context: Context) = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)

    fun get(context: Context, key: String): String? = try {
        read(context, key)
    } catch (e: IOException) {
        android.util.Log.e("GoogleCredentials", "Google credentials are unavailable; reconnect the account", e)
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context.applicationContext, "Google credentials unavailable; reconnect under Accounts", Toast.LENGTH_LONG).show()
        }
        null
    }

    internal fun read(context: Context, key: String): String? = synchronized(lock) {
        val legacy = listOf(MainActivity.KEY_CLIENT_ID, MainActivity.KEY_CLIENT_SECRET,
            MainActivity.KEY_ACCESS_TOKEN, MainActivity.KEY_REFRESH_TOKEN).mapNotNull { name ->
            prefs(context).getString(name, null)?.takeUnless { it.startsWith(PREFIX) }?.let { name to it }
        }.toMap()
        if (legacy.isNotEmpty()) save(context, legacy)
        val value = prefs(context).getString(key, null) ?: return@synchronized null
        if (!value.startsWith(PREFIX)) {
            save(context, mapOf(key to value))
            return@synchronized value
        }
        val encrypted = try {
            Base64.decode(value.substring(PREFIX.length), Base64.NO_WRAP)
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid encrypted Google credential", e)
        }
        val plaintext = try {
            cipherFactory().decrypt(encrypted)
        } catch (e: GeneralSecurityException) {
            throw IOException("Could not decrypt Google credential", e)
        } catch (e: java.security.ProviderException) {
            throw IOException("Google credential encryption is unavailable", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("Invalid encrypted Google credential", e)
        } finally {
            encrypted.fill(0)
        }
        try {
            val json = try {
                JSONObject(plaintext.toString(Charsets.UTF_8))
            } catch (e: org.json.JSONException) {
                throw IOException("Invalid encrypted Google credential")
            }
            if (json.opt("key") != key) throw IOException("Encrypted Google credential type mismatch")
            json.opt("value") as? String ?: throw IOException("Invalid encrypted Google credential value")
        } finally {
            plaintext.fill(0)
        }
    }

    fun save(
        context: Context,
        values: Map<String, String?>,
        metadata: (SharedPreferences.Editor) -> Unit = {}
    ) = synchronized(lock) {
        val encoded = values.mapValues { (key, value) ->
            value?.let {
                val plaintext = JSONObject().put("key", key).put("value", it).toString().toByteArray(Charsets.UTF_8)
                val encrypted = try {
                    cipherFactory().encrypt(plaintext)
                } catch (e: GeneralSecurityException) {
                    throw IOException("Could not encrypt Google credential", e)
                } catch (e: java.security.ProviderException) {
                    throw IOException("Google credential encryption is unavailable", e)
                } finally {
                    plaintext.fill(0)
                }
                try {
                    PREFIX + Base64.encodeToString(encrypted, Base64.NO_WRAP)
                } finally {
                    encrypted.fill(0)
                }
            }
        }
        val editor = prefs(context).edit()
        encoded.forEach { (key, value) -> if (value == null) editor.remove(key) else editor.putString(key, value) }
        metadata(editor)
        if (!editor.commit()) throw IOException("Could not save encrypted Google credentials")
    }

    fun deleteKey() = synchronized(lock) {
        try {
            cipherFactory().deleteKey()
        } catch (e: GeneralSecurityException) {
            throw IOException("Could not remove Google encryption key", e)
        } catch (e: java.security.ProviderException) {
            throw IOException("Google credential encryption is unavailable", e)
        }
    }
}
