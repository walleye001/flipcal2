package com.walleye001.flipcal2

import org.json.JSONException
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

internal class GoogleCredentials(val clientId: String, val clientSecret: String)

internal fun parseGoogleCredentials(bytes: ByteArray): GoogleCredentials {
    val contents = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("Credentials file must be UTF-8")
    }
    val web = try {
        JSONObject(contents).getJSONObject("web")
    } catch (e: JSONException) {
        throw IllegalArgumentException("Expected a Google web OAuth credentials JSON file")
    }
    val id = (web.opt("client_id") as? String)?.trim()
    val secret = (web.opt("client_secret") as? String)?.trim()
    require(!id.isNullOrEmpty() && id.endsWith(".apps.googleusercontent.com")) {
        "Credentials JSON has an invalid client ID"
    }
    require(!secret.isNullOrEmpty()) { "Credentials JSON is missing a client secret" }
    return GoogleCredentials(id, secret)
}
