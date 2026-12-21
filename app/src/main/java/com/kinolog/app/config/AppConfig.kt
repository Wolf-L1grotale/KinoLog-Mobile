package com.kinolog.app.config

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/**
 * App settings (API keys, Dropbox credentials), stored in filesDir/config.json -
 * equivalent to the .env file of the desktop version.
 *
 * Dropbox uses PKCE (public OAuth client) - no app secret is stored or required.
 * The default app key is stored obfuscated and decoded on-the-fly in memory only.
 */
class AppConfig(context: Context) {
    companion object {
        const val DEFAULT_DROPBOX_REDIRECT = "http://localhost:8000/api/dropbox/callback"

        // Obfuscated default app key (not stored as plain text).
        // Formula: base64(base64(app_key).without('=')) .without('=') + base64(app_key).without('=')
        private const val DEFAULT_DROPBOX_KEY_OBF = "Tldoc1lYSjVlWGhwYlhSeGRHdHUNWhsYXJ5eXhpbXRxdGtu"

        fun decodeDropboxKey(obf: String): String {
            if (obf.isBlank()) return ""
            return try {
                // obf = b2 + b1, where b1 = base64(app_key) no '=', b2 = base64(b1) no '='
                // find split point by verifying base64(b1)==b2
                for (i in 1 until obf.length) {
                    val b2 = obf.substring(0, i)
                    val b1 = obf.substring(i)
                    val b2Check = Base64.encodeToString(b1.toByteArray(Charsets.UTF_8), Base64.NO_WRAP).trimEnd('=')
                    if (b2Check == b2) {
                        val decoded = Base64.decode(padBase64(b1), Base64.DEFAULT)
                        return String(decoded, Charsets.UTF_8)
                    }
                }
                ""
            } catch (_: Exception) {
                ""
            }
        }

        private fun padBase64(s: String): String {
            val mod = s.length % 4
            return if (mod == 0) s else s + "=".repeat(4 - mod)
        }

        fun defaultDropboxKey(): String = decodeDropboxKey(DEFAULT_DROPBOX_KEY_OBF)
    }

    private val file = File(context.filesDir, "config.json")
    private val gson = Gson()

    var omdbKey: String = ""
    var kinopoiskToken: String = ""
    var dropboxKey: String = defaultDropboxKey()
    var dropboxRedirect: String = DEFAULT_DROPBOX_REDIRECT

    // Active sync provider: dropbox | webdav | folder | wifi
    var syncProvider: String = "dropbox"

    // WebDAV
    var webdavUrl: String = ""          // e.g. https://cloud.example.com/remote.php/dav/files/user/KinoLog
    var webdavUsername: String = ""
    var webdavPassword: String = ""

    // Folder (SAF tree/content URI or absolute path)
    var folderUri: String = ""

    // Plex (e.g. http://192.168.1.10:32400 + X-Plex-Token)
    var plexUrl: String = ""
    var plexToken: String = ""

    init {
        if (file.exists()) {
            try {
                val data = JsonParser.parseString(file.readText()).getAsJsonObject()
                if (data.has("omdb_key")) omdbKey = data.get("omdb_key").asString
                if (data.has("kinopoisk_token")) kinopoiskToken = data.get("kinopoisk_token").asString
                if (data.has("dropbox_key")) {
                    val v = data.get("dropbox_key").asString
                    if (v.isNotBlank()) dropboxKey = v
                }
                // dropbox_secret is intentionally ignored (PKCE flow; secrets must not be shipped/stored)
                if (data.has("dropbox_redirect")) data.get("dropbox_redirect").asString.takeIf { it.isNotBlank() }?.let { dropboxRedirect = it }
                if (data.has("sync_provider")) syncProvider = data.get("sync_provider").asString
                if (data.has("webdav_url")) webdavUrl = data.get("webdav_url").asString
                if (data.has("webdav_username")) webdavUsername = data.get("webdav_username").asString
                if (data.has("webdav_password")) webdavPassword = data.get("webdav_password").asString
                if (data.has("folder_uri")) folderUri = data.get("folder_uri").asString
                if (data.has("plex_url")) plexUrl = data.get("plex_url").asString
                if (data.has("plex_token")) plexToken = data.get("plex_token").asString
            } catch (_: Exception) { }
        }
    }

    fun save() {
        val obj = JsonObject()
        obj.addProperty("omdb_key", omdbKey)
        obj.addProperty("kinopoisk_token", kinopoiskToken)
        obj.addProperty("dropbox_key", dropboxKey)
        obj.addProperty("dropbox_redirect", dropboxRedirect)
        obj.addProperty("sync_provider", syncProvider)
        obj.addProperty("webdav_url", webdavUrl)
        obj.addProperty("webdav_username", webdavUsername)
        obj.addProperty("webdav_password", webdavPassword)
        obj.addProperty("folder_uri", folderUri)
        obj.addProperty("plex_url", plexUrl)
        obj.addProperty("plex_token", plexToken)
        file.writeText(gson.toJson(obj))
    }

    fun dropboxConfigured(): Boolean = dropboxKey.isNotBlank()

    fun webdavConfigured(): Boolean = webdavUrl.isNotBlank()

    fun folderConfigured(): Boolean = folderUri.isNotBlank()

    fun plexConfigured(): Boolean = plexUrl.isNotBlank() && plexToken.isNotBlank()
}
