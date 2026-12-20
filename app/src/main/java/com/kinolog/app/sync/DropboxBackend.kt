package com.kinolog.app.sync

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.kinolog.app.config.AppConfig
import com.kinolog.app.data.Database
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class DropboxBackend(
    private val db: Database,
    private val config: AppConfig
) : SyncBackend {
    override val providerId: String = "dropbox"

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()

    override fun isConfigured(): Boolean = config.dropboxConfigured()

    override fun isConnected(): Boolean = db.getDropboxTokens() != null

    override fun accountLabel(): String? = db.getDropboxTokens()?.accountName?.takeIf { it.isNotBlank() }

    private fun currentAccessToken(): String? {
        val tokens = db.getDropboxTokens() ?: return null
        val nowSec = System.currentTimeMillis() / 1000.0
        if (tokens.expiresAt != null && nowSec >= tokens.expiresAt - 300) {
            return try {
                val data = DropboxAuth(config).refresh(tokens.refreshToken)
                val newExpires = if (data.expiresIn > 0) System.currentTimeMillis() / 1000.0 + data.expiresIn else null
                db.saveDropboxTokens(
                    data.accessToken,
                    data.refreshToken ?: tokens.refreshToken,
                    newExpires,
                    tokens.accountName
                )
                data.accessToken
            } catch (_: Exception) {
                null
            }
        }
        return tokens.accessToken
    }

    private fun tokenOrThrow(): String = currentAccessToken() ?: throw RuntimeException("Dropbox не подключён")

    override fun getRemoteMeta(): RemoteMeta? {
        val token = tokenOrThrow()
        val body = gson.toJson(mapOf("path" to "/" + DropboxSync.SYNC_FILE_NAME, "include_deleted" to false))
        val resp = http.newCall(
            Request.Builder()
                .url("https://api.dropboxapi.com/2/files/get_metadata")
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(body.toByteArray(Charsets.UTF_8).toRequestBody(null))
                .build()
        ).execute()
        resp.use {
            val text = resp.body?.string() ?: ""
            if (resp.isSuccessful) {
                val obj = JsonParser.parseString(text).getAsJsonObject()
                return RemoteMeta(
                    rev = if (obj.has("rev")) obj.get("rev").asString else null,
                    contentHash = if (obj.has("content_hash")) obj.get("content_hash").asString else null,
                    serverModified = if (obj.has("server_modified")) obj.get("server_modified").asString else null,
                    size = if (obj.has("size")) obj.get("size").asLong else null
                )
            }
            if (resp.code == 409 || text.contains("not_found")) return null
            throw RuntimeException("Dropbox get_metadata: HTTP ${resp.code}")
        }
    }

    override fun download(): ByteArray? {
        val token = tokenOrThrow()
        val arg = gson.toJson(mapOf("path" to "/" + DropboxSync.SYNC_FILE_NAME))
        val resp = http.newCall(
            Request.Builder()
                .url("https://content.dropboxapi.com/2/files/download")
                .header("Authorization", "Bearer $token")
                .header("Dropbox-API-Arg", arg)
                .post(ByteArray(0).toRequestBody(null))
                .build()
        ).execute()
        resp.use {
            if (it.isSuccessful) return it.body!!.bytes()
            if (it.code == 409) return null
            throw RuntimeException("Dropbox download: HTTP ${it.code}")
        }
    }

    override fun upload(zipBytes: ByteArray, baseRev: String?): RemoteMeta {
        val token = tokenOrThrow()
        val mode: Map<String, String> =
            if (baseRev != null) mapOf(".tag" to "update", "update" to baseRev)
            else mapOf(".tag" to "overwrite")
        val arg = gson.toJson(
            mapOf(
                "path" to "/" + DropboxSync.SYNC_FILE_NAME,
                "mode" to mode,
                "autorename" to false,
                "mute" to true
            )
        )
        val resp = http.newCall(
            Request.Builder()
                .url("https://content.dropboxapi.com/2/files/upload")
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/octet-stream")
                .header("Dropbox-API-Arg", arg)
                .post(zipBytes.toRequestBody(null))
                .build()
        ).execute()
        resp.use {
            val text = resp.body?.string() ?: ""
            if (resp.isSuccessful) {
                val obj = JsonParser.parseString(text).getAsJsonObject()
                return RemoteMeta(
                    rev = if (obj.has("rev")) obj.get("rev").asString else null,
                    contentHash = if (obj.has("content_hash")) obj.get("content_hash").asString else null,
                    serverModified = if (obj.has("server_modified")) obj.get("server_modified").asString else null,
                    size = if (obj.has("size")) obj.get("size").asLong else zipBytes.size.toLong()
                )
            }
            if (resp.code == 409) throw CloudConflictException()
            throw RuntimeException("Dropbox upload: HTTP ${resp.code} ${text.take(160)}")
        }
    }

    override fun deleteRemote(): Boolean {
        val token = tokenOrThrow()
        val body = gson.toJson(mapOf("path" to "/" + DropboxSync.SYNC_FILE_NAME))
        val resp = http.newCall(
            Request.Builder()
                .url("https://api.dropboxapi.com/2/files/delete_v2")
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(body.toByteArray(Charsets.UTF_8).toRequestBody(null))
                .build()
        ).execute()
        resp.use {
            val text = resp.body?.string() ?: ""
            return resp.isSuccessful || resp.code == 409 || text.contains("not_found")
        }
    }
}
