package com.kinolog.app.images

import android.content.Context
import java.io.File
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Local cover store, mirroring original static/covers and static/backgrounds:
 * covers/{safe_id}_{title_slug}.jpg, backgrounds/{safe_id}_{title_slug}.jpg.
 */
class CoverStore(context: Context) {
    private val coversDir = File(context.filesDir, "covers")
    private val backdropsDir = File(context.filesDir, "backgrounds")

    init {
        coversDir.mkdirs()
        backdropsDir.mkdirs()
    }

    fun coversDirectory(): File = coversDir
    fun backdropsDirectory(): File = backdropsDir

    /** Resolve a stored relative path like "covers/xxx.jpg" or a bare filename. */
    fun fileFor(path: String?): File? {
        if (path == null || path.isBlank()) return null
        val direct = File(path)
        if (direct.exists()) return direct
        val name = File(path).name
        return (coversDir.listFiles()?.firstOrNull { it.name == name }
            ?: backdropsDir.listFiles()?.firstOrNull { it.name == name })
    }

    fun coverFile(title: String, externalId: Long): File? {
        val safeId = "ext_$externalId"
        val slug = slugify(title)
        val exact = File(coversDir, "${safeId}_${slug}.jpg")
        if (exact.exists()) return exact
        val matches = coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }
        return matches?.firstOrNull()
    }

    fun backdropFile(title: String, externalId: Long): File? {
        val safeId = "ext_$externalId"
        val slug = slugify(title)
        val exact = File(backdropsDir, "${safeId}_${slug}.jpg")
        if (exact.exists()) return exact
        val matches = backdropsDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }
        return matches?.firstOrNull()
    }

    fun saveCover(title: String, externalId: Long, bytes: ByteArray): File {
        val file = File(coversDir, "ext_${externalId}_${slugify(title)}.jpg")
        file.writeBytes(bytes)
        return file
    }

    fun saveBackdrop(title: String, externalId: Long, bytes: ByteArray): File {
        val file = File(backdropsDir, "ext_${externalId}_${slugify(title)}.jpg")
        file.writeBytes(bytes)
        return file
    }

    fun deleteTitleImages(externalId: Long) {
        val safeId = "ext_$externalId"
        coversDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }
        backdropsDir.listFiles()?.filter { it.name.startsWith("${safeId}_") }?.forEach { it.delete() }
    }

    /**
     * Download poster/backdrop into local cache. Returns map with relative
     * paths ("covers/...jpg", "backgrounds/...jpg") suitable for the DB.
     */
    fun downloadTitleImages(externalId: Long, posterUrl: String?, backdropUrl: String?): Map<String, String> {
        val http = OkHttpClient()
        val result = HashMap<String, String>()

        fun fetch(url: String?, dir: File): String? {
            if (url == null || url.isBlank()) return null
            try {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bytes = resp.body!!.bytes()
                        if (bytes.isNotEmpty()) {
                            val file = File(dir, "ext_${externalId}.jpg")
                            file.writeBytes(bytes)
                            return "${dir.name}/${file.name}"
                        }
                    }
                }
            } catch (_: Exception) { }
            return null
        }

        val poster = fetch(posterUrl, coversDir)
        if (poster != null) result["poster"] = poster
        val backdrop = fetch(backdropUrl, backdropsDir)
        if (backdrop != null) result["backdrop"] = backdrop
        return result
    }

    private fun slugify(s: String): String {
        return s
            .lowercase()
            .replace(Regex("[^a-z0-9а-яё ]"), "")
            .replace(' ', '_')
            .take(60)
    }
}
