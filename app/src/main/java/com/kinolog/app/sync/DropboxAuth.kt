package com.kinolog.app.sync

import android.util.Base64
import com.kinolog.app.config.AppConfig
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom

data class TokenData(
    val accessToken: String,
    val refreshToken: String?,
    val expiresIn: Long
)

/**
 * Dropbox OAuth2 (PKCE, public client).
 *
 * The app secret is intentionally NOT used/stored: a mobile APK cannot keep a
 * secret (it can always be extracted). PKCE proves the same client that started
 * auth finishes it, without any client secret in the app.
 */
class DropboxAuth(private val config: AppConfig) {
    private val http = OkHttpClient()

    data class AuthRequest(val url: String, val codeVerifier: String)

    fun createAuthRequest(): AuthRequest {
        val verifier = generateCodeVerifier()
        val challenge = codeChallenge(verifier)
        val url = "https://www.dropbox.com/oauth2/authorize?" +
            "response_type=code" +
            "&client_id=${config.dropboxKey}" +
            "&redirect_uri=${urlEncode(config.dropboxRedirect)}" +
            "&code_challenge=$challenge" +
            "&code_challenge_method=S256" +
            "&token_access_type=offline" +
            "&scope=${urlEncode("files.content.write files.content.read")}"
        return AuthRequest(url = url, codeVerifier = verifier)
    }

    private fun urlEncode(s: String): String = java.net.URLEncoder.encode(s, "UTF-8")

    private fun generateCodeVerifier(): String {
        val bytes = ByteArray(64)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun codeChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun exchangeCode(code: String, codeVerifier: String): TokenData {
        val body = FormBody.Builder()
            .add("code", code)
            .add("grant_type", "authorization_code")
            .add("client_id", config.dropboxKey)
            .add("redirect_uri", config.dropboxRedirect)
            .add("code_verifier", codeVerifier)
            .build()
        val resp = http.newCall(Request.Builder().url("https://api.dropboxapi.com/oauth2/token").post(body).build()).execute()
        resp.use {
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw RuntimeException("Token exchange failed: HTTP ${resp.code} ${text.take(200)}")
            return parseToken(JsonParser.parseString(text).getAsJsonObject())
        }
    }

    fun refresh(refreshToken: String): TokenData {
        val body = FormBody.Builder()
            .add("refresh_token", refreshToken)
            .add("grant_type", "refresh_token")
            .add("client_id", config.dropboxKey)
            .build()
        val resp = http.newCall(Request.Builder().url("https://api.dropboxapi.com/oauth2/token").post(body).build()).execute()
        resp.use {
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw RuntimeException("Token refresh failed: HTTP ${resp.code} ${text.take(200)}")
            return parseToken(JsonParser.parseString(text).getAsJsonObject())
        }
    }

    private fun parseToken(data: JsonObject): TokenData {
        return TokenData(
            accessToken = data.get("access_token").asString,
            refreshToken = if (data.has("refresh_token") && !data.get("refresh_token").isJsonNull) data.get("refresh_token").asString else null,
            expiresIn = if (data.has("expires_in")) data.get("expires_in").asLong else 0L
        )
    }

    fun getAccountName(accessToken: String): String {
        try {
            val resp = http.newCall(
                Request.Builder()
                    .url("https://api.dropboxapi.com/2/users/get_current_account")
                    .header("Authorization", "Bearer $accessToken")
                    .post(ByteArray(0).toRequestBody(null))
                    .build()
            ).execute()
            resp.use {
                if (resp.isSuccessful) {
                    val data = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
                    if (data.has("name")) {
                        val name = data.getAsJsonObject("name")
                        if (name.has("display_name")) return name.get("display_name").asString
                    }
                }
            }
        } catch (_: Exception) { }
        return ""
    }
}
