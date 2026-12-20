package com.kinolog.app.sync

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.kinolog.app.config.AppConfig
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** WebDAV backend. Stores kinolog_sync.zip at [config.webdavUrl] (a full file URL). */
class WebDavBackend(
    private val context: Context,
    private val config: AppConfig
) : SyncBackend {
    override val providerId: String = "webdav"

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override fun isConfigured(): Boolean = config.webdavConfigured()
    override fun isConnected(): Boolean = isConfigured()
    override fun accountLabel(): String? = config.webdavUrl.trim().ifBlank { null }

    private fun targetUrl(): String {
        val base = config.webdavUrl.trim().trimEnd('/')
        return if (base.lowercase().endsWith(".zip")) base else "$base/${DropboxSync.SYNC_FILE_NAME}"
    }

    private fun auth(req: Request.Builder): Request.Builder {
        val u = config.webdavUsername
        val p = config.webdavPassword
        if (u.isNotBlank() || p.isNotBlank()) req.header("Authorization", Credentials.basic(u, p, Charsets.UTF_8))
        return req
    }

    private fun etagOf(resp: okhttp3.Response): String? {
        val etag = resp.header("ETag") ?: resp.header("OC-ETag")
        return etag?.trim()?.trim('"')?.ifBlank { null }
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val d = md.digest(bytes)
        val sb = StringBuilder()
        for (b in d) sb.append(String.format("%02x", b))
        return sb.toString()
    }

    override fun getRemoteMeta(): RemoteMeta? {
        val url = targetUrl()
        val resp = http.newCall(auth(Request.Builder().url(url).head()).build()).execute()
        resp.use {
            if (it.code == 404) return null
            if (it.isSuccessful) {
                return RemoteMeta(
                    rev = etagOf(it),
                    contentHash = it.header("OC-Checksum") ?: it.header("Content-MD5"),
                    serverModified = it.header("Last-Modified"),
                    size = it.header("Content-Length")?.toLongOrNull()
                )
            }
            if (it.code == 405 || it.code == 501) {
                return propfindMeta(url)
            }
            if (it.code == 401 || it.code == 403) throw RuntimeException("WebDAV: доступ запрещён (HTTP ${it.code})")
            throw RuntimeException("WebDAV HEAD: HTTP ${it.code}")
        }
    }

    private fun propfindMeta(url: String): RemoteMeta? {
        val body = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:getetag/><d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"
        val req = auth(Request.Builder().url(url).method("PROPFIND", body.toRequestBody("application/xml".toMediaType())))
            .header("Depth", "0")
            .build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful && resp.code != 207) throw RuntimeException("WebDAV PROPFIND: HTTP ${resp.code}")
            val xml = resp.body?.string().orEmpty()
            fun tag(name: String): String? {
                val re = Regex("<[^>]*${Regex.escape(name)}[^>]*>([^<]*)</", RegexOption.IGNORE_CASE)
                return re.find(xml)?.groupValues?.get(1)?.trim()?.ifBlank { null }
            }
            val etag = tag("getetag")?.trim('"')
            return RemoteMeta(
                rev = etag,
                serverModified = tag("getlastmodified"),
                size = tag("getcontentlength")?.toLongOrNull()
            )
        }
    }

    override fun download(): ByteArray? {
        val req = auth(Request.Builder().url(targetUrl()).get()).build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 404) return null
            if (!resp.isSuccessful) throw RuntimeException("WebDAV download: HTTP ${resp.code}")
            return resp.body?.bytes() ?: ByteArray(0)
        }
    }

    override fun upload(zipBytes: ByteArray, baseRev: String?): RemoteMeta {
        val url = targetUrl()
        ensureParentCollection(url)
        val req = auth(Request.Builder().url(url))
            .header("Content-Type", "application/zip")
        if (baseRev != null) {
            req.header("If-Match", "\"$baseRev\"")
        }
        req.put(zipBytes.toRequestBody("application/zip".toMediaType()))
        http.newCall(req.build()).execute().use { resp ->
            if (resp.code == 412) throw CloudConflictException()
            if (!resp.isSuccessful && resp.code != 201 && resp.code != 204 && resp.code != 200) {
                throw RuntimeException("WebDAV upload: HTTP ${resp.code}")
            }
            val etag = etagOf(resp)
            val meta = if (etag != null) {
                RemoteMeta(rev = etag, serverModified = resp.header("Last-Modified"), size = zipBytes.size.toLong())
            } else {
                getRemoteMeta() ?: RemoteMeta(rev = "sha256:" + sha256(zipBytes), size = zipBytes.size.toLong())
            }
            return meta.copy(contentHash = "sha256:" + sha256(zipBytes))
        }
    }

    private fun ensureParentCollection(fileUrl: String) {
        try {
            val uri = Uri.parse(fileUrl)
            val path = uri.path ?: return
            val parentPath = path.substringBeforeLast('/').ifBlank { return }
            val parent = uri.buildUpon().path(parentPath).build().toString()
            http.newCall(auth(Request.Builder().url(parent).method("MKCOL", ByteArray(0).toRequestBody(null))).build()).execute().close()
        } catch (_: Exception) { }
    }

    override fun deleteRemote(): Boolean {
        val req = auth(Request.Builder().url(targetUrl()).delete()).build()
        http.newCall(req).execute().use { resp ->
            return resp.isSuccessful || resp.code == 404
        }
    }
}

/** Local/network folder backend via SAF (content://) or a plain file path. */
class FolderBackend(
    private val context: Context,
    private val config: AppConfig
) : SyncBackend {
    override val providerId: String = "folder"

    override fun isConfigured(): Boolean = config.folderConfigured()
    override fun isConnected(): Boolean = isConfigured()

    override fun accountLabel(): String? {
        val raw = config.folderUri.trim()
        if (raw.isBlank()) return null
        return try {
            val uri = Uri.parse(raw)
            DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment ?: raw
        } catch (_: Exception) {
            File(raw).name.ifBlank { raw }
        }
    }

    private fun isContentUri(): Boolean = config.folderUri.startsWith("content://")

    private fun fileTarget(): File {
        val base = File(config.folderUri)
        return if (base.name.lowercase().endsWith(".zip")) base else File(base, DropboxSync.SYNC_FILE_NAME)
    }

    private fun findDocFile(create: Boolean): DocumentFile? {
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(config.folderUri)) ?: return null
        val existing = tree.findFile(DropboxSync.SYNC_FILE_NAME)
        if (existing != null && existing.isFile) return existing
        if (!create) return null
        return tree.createFile("application/zip", DropboxSync.SYNC_FILE_NAME)
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val sb = StringBuilder(); for (b in md.digest(bytes)) sb.append(String.format("%02x", b)); return sb.toString()
    }

    private fun bytesOf(doc: DocumentFile): ByteArray {
        context.contentResolver.openInputStream(doc.uri).use { input ->
            if (input == null) return ByteArray(0)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) { val n = input.read(buf); if (n <= 0) break; out.write(buf, 0, n) }
            return out.toByteArray()
        }
    }

    override fun getRemoteMeta(): RemoteMeta? {
        return if (isContentUri()) {
            val doc = findDocFile(false) ?: return null
            val bytes = bytesOf(doc)
            if (bytes.isEmpty() && doc.length() == 0L) return null
            RemoteMeta(
                rev = sha256(bytes),
                contentHash = "sha256:" + sha256(bytes),
                serverModified = doc.lastModified().takeIf { it > 0 }?.let {
                    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                        timeZone = java.util.TimeZone.getTimeZone("UTC")
                    }.format(java.util.Date(it))
                },
                size = bytes.size.toLong()
            )
        } else {
            val f = fileTarget()
            if (!f.exists()) return null
            val bytes = f.readBytes()
            RemoteMeta(
                rev = sha256(bytes),
                contentHash = "sha256:" + sha256(bytes),
                serverModified = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(java.util.Date(f.lastModified())),
                size = bytes.size.toLong()
            )
        }
    }

    override fun download(): ByteArray? {
        return if (isContentUri()) {
            val doc = findDocFile(false) ?: return null
            bytesOf(doc)
        } else {
            val f = fileTarget()
            if (!f.exists()) null else f.readBytes()
        }
    }

    override fun upload(zipBytes: ByteArray, baseRev: String?): RemoteMeta {
        if (isContentUri()) {
            val existing = findDocFile(false)
            if (baseRev != null) {
                val currentRev = existing?.let { sha256(bytesOf(it)) }
                if (currentRev != baseRev) throw CloudConflictException()
            }
            val doc = existing ?: findDocFile(true) ?: throw RuntimeException("Не удалось создать файл в выбранной папке")
            context.contentResolver.openOutputStream(doc.uri, "wt").use { out ->
                if (out == null) throw RuntimeException("Нет доступа к выбранной папке")
                out.write(zipBytes)
                out.flush()
            }
            val hash = sha256(zipBytes)
            return RemoteMeta(rev = hash, contentHash = "sha256:$hash", size = zipBytes.size.toLong())
        } else {
            val f = fileTarget()
            f.parentFile?.mkdirs()
            if (baseRev != null && f.exists()) {
                val currentRev = sha256(f.readBytes())
                if (currentRev != baseRev) throw CloudConflictException()
            }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(zipBytes)
            if (!tmp.renameTo(f)) {
                f.writeBytes(zipBytes)
                tmp.delete()
            }
            val hash = sha256(zipBytes)
            return RemoteMeta(rev = hash, contentHash = "sha256:$hash", size = zipBytes.size.toLong())
        }
    }

    override fun deleteRemote(): Boolean {
        return if (isContentUri()) {
            val doc = findDocFile(false) ?: return true
            doc.delete()
        } else {
            val f = fileTarget()
            if (!f.exists()) true else f.delete()
        }
    }
}
