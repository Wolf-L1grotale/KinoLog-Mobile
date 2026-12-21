package com.kinolog.app.api

import com.kinolog.app.config.AppConfig
import com.kinolog.app.model.SearchResult
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Search sources:
 * OMDb (needs key), KinoPoisk (needs token), Shikimori (no key), Plex (needs URL+token),
 * manual entry fallback, and link parsing (IMDB / Shikimori / KinoPoisk / Plex).
 */
class SearchManager(private val config: AppConfig) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    data class SearchResponse(
        val results: List<SearchResult>,
        val errors: List<String>,
        val warning: String?
    )

    private fun deterministicId(s: String): Long {
        val md5 = MessageDigest.getInstance("MD5").digest(s.toByteArray())
        var v = 0L
        for (i in 0 until 8) v = (v shl 8) or (md5[i].toLong() and 0xFF)
        return (v and 0x7FFFFFFFFFFFFFFFL) % 1_000_000_000L
    }

    fun omdbAvailable(): Boolean = config.omdbKey.trim().isNotEmpty()
    fun kinopoiskAvailable(): Boolean = config.kinopoiskToken.trim().isNotEmpty()
    fun plexAvailable(): Boolean = config.plexUrl.trim().isNotEmpty() && config.plexToken.trim().isNotEmpty()

    private fun omdbType(type: String): String = when (type) {
        "movie" -> "movie"
        "tv" -> "series"
        else -> ""
    }

    fun search(query: String, type: String): SearchResponse {
        val q = query.trim()
        val errors = ArrayList<String>()

        if (q.startsWith("http://") || q.startsWith("https://")) {
            val resolved = resolveUrl(q, errors)
            if (resolved != null) return SearchResponse(listOf(resolved), errors, null)
            return SearchResponse(manual(q), errors, null)
        }

        val results = ArrayList<SearchResult>()

        when (type) {
            "anime" -> {
                try {
                    results.addAll(shikimoriSearch(q))
                } catch (e: Exception) {
                    errors.add("shikimori: ${e.message ?: "ошибка поиска"}")
                }
                if (results.isEmpty()) results.addAll(manual(q))
            }
            "plex" -> {
                if (plexAvailable()) {
                    try {
                        results.addAll(plexSearch(q))
                    } catch (e: Exception) {
                        errors.add("plex: ${e.message ?: "ошибка поиска"}")
                    }
                } else {
                    errors.add("plex: укажите URL и X-Plex-Token в настройках")
                }
                if (results.isEmpty()) results.addAll(manual(q))
            }
            else -> {
                if (omdbAvailable()) {
                    try {
                        results.addAll(omdbSearch(q, omdbType(type)))
                    } catch (e: Exception) {
                        errors.add("omdb: ${e.message ?: "ошибка поиска"}")
                    }
                } else {
                    errors.add("omdb: OMDB_API_KEY не задан")
                }

                if (results.isEmpty() && kinopoiskAvailable()) {
                    try {
                        results.addAll(kinopoiskSearch(q, type))
                    } catch (e: Exception) {
                        errors.add("kinopoisk: ${e.message ?: "ошибка поиска"}")
                    }
                } else if (results.isEmpty() && !kinopoiskAvailable()) {
                    errors.add("kinopoisk: KINOPOISK_API_TOKEN не задан")
                }

                if (results.isEmpty() && plexAvailable()) {
                    try {
                        results.addAll(plexSearch(q, type))
                    } catch (e: Exception) {
                        errors.add("plex: ${e.message ?: "ошибка поиска"}")
                    }
                }

                if (results.isEmpty()) {
                    results.addAll(manual(q))
                }
            }
        }

        // Deduplicate by imdb_id or lowercased title (same as original).
        val seen = HashSet<String>()
        val unique = ArrayList<SearchResult>()
        for (r in results) {
            val key = (r.imdbId?.takeIf { it.isNotBlank() } ?: r.title.lowercase()) + "|" + r.source
            if (seen.add(key)) unique.add(r)
        }
        // second pass: dedupe across sources by title+type+year-ish
        val seen2 = HashSet<String>()
        val unique2 = ArrayList<SearchResult>()
        for (r in unique) {
            val key2 = (r.imdbId?.takeIf { it.isNotBlank() } ?: (r.title.lowercase().trim() + "|" + r.mediaType))
            if (seen2.add(key2)) unique2.add(r)
        }
        return SearchResponse(unique2.take(20), errors, null)
    }

    private fun manual(query: String): List<SearchResult> {
        return listOf(SearchResult(
            tmdbId = deterministicId("manual:$query"),
            imdbId = null,
            title = query,
            originalTitle = query,
            mediaType = "movie",
            posterPath = "",
            backdropPath = "",
            overview = "",
            releaseDate = "",
            voteAverage = 0.0,
            totalSeasons = 0,
            totalEpisodes = 0,
            source = "manual"
        ))
    }

    // ---------- OMDb ----------

    private fun omdbSearch(query: String, mediaType: String): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val typeParam = if (mediaType.isNotBlank()) "&type=$mediaType" else ""
        val url = "https://www.omdbapi.com/?apikey=${URLEncoder.encode(config.omdbKey.trim(), "UTF-8")}&s=${URLEncoder.encode(query, "UTF-8")}$typeParam"
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) throw RuntimeException("HTTP ${resp.code}")
            val data = JsonParser.parseString(body).getAsJsonObject()
            if (data.has("Response") && data.get("Response").asString == "True") {
                val search = if (data.has("Search") && data.get("Search").isJsonArray) data.getAsJsonArray("Search") else JsonArray()
                for (item in search.take(10)) {
                    val obj = item.getAsJsonObject()
                    val id = str(obj, "imdbID")
                    if (id.isBlank()) continue
                    val details = omdbDetails(id)
                    if (details != null) out.add(details)
                }
            } else {
                val err = str(data, "Error")
                if (err.isNotBlank() && err != "Movie not found!") {
                    // not fatal for "not found"
                }
            }
        }
        return out
    }

    private fun omdbDetails(imdbId: String): SearchResult? {
        val url = "https://www.omdbapi.com/?apikey=${URLEncoder.encode(config.omdbKey.trim(), "UTF-8")}&i=${URLEncoder.encode(imdbId, "UTF-8")}&plot=full"
        http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) return null
            val item = JsonParser.parseString(body).getAsJsonObject()
            if (!item.has("Response") || item.get("Response").asString != "True") return null

            val mediaType = if (str(item, "Type") == "series") "tv" else "movie"
            var poster = str(item, "Poster")
            if (poster == "N/A") poster = ""

            return SearchResult(
                tmdbId = deterministicId(imdbId),
                imdbId = imdbId,
                title = str(item, "Title"),
                originalTitle = str(item, "Title"),
                mediaType = mediaType,
                posterPath = poster,
                backdropPath = "",
                overview = str(item, "Plot").let { if (it == "N/A") "" else it },
                releaseDate = str(item, "Year").let { if (it == "N/A") "" else it },
                voteAverage = parseDouble(str(item, "imdbRating")),
                totalSeasons = parseInt(str(item, "totalSeasons")),
                totalEpisodes = 0,
                source = "omdb"
            )
        }
    }

    // ---------- KinoPoisk ----------

    private fun kinopoiskSearch(query: String, wantedType: String = "all"): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val url = "https://api.poiskkino.dev/v1.4/movie/search?page=1&limit=10&query=${URLEncoder.encode(query, "UTF-8")}"
        val req = Request.Builder()
            .url(url)
            .header("X-API-KEY", config.kinopoiskToken.trim())
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) throw RuntimeException("HTTP ${resp.code}")
            val data = JsonParser.parseString(body).getAsJsonObject()
            val docs = if (data.has("docs") && data.get("docs").isJsonArray) data.getAsJsonArray("docs") else JsonArray()
            for (doc in docs) {
                val mapped = mapKinopoisk(doc.getAsJsonObject())
                if (wantedType == "all" || wantedType == mapped.mediaType || (wantedType == "tv" && mapped.mediaType == "tv")) {
                    out.add(mapped)
                }
            }
        }
        return out
    }

    private fun kinopoiskDetails(kpId: Long): SearchResult? {
        http.newCall(
            Request.Builder()
                .url("https://api.poiskkino.dev/v1.4/movie/$kpId")
                .header("X-API-KEY", config.kinopoiskToken.trim())
                .header("Accept", "application/json")
                .build()
        ).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) return null
            val item = JsonParser.parseString(body).getAsJsonObject()
            if (item == null || !item.has("id")) return null
            return mapKinopoisk(item)
        }
    }

    private fun mapKinopoisk(item: JsonObject): SearchResult {
        val rawType = str(item, "type")
        val mediaType = if (rawType == "tv-series" || rawType == "animated-series" || rawType == "series") "tv" else "movie"
        val poster = if (item.has("poster") && item.get("poster").isJsonObject) str(item.getAsJsonObject("poster"), "url") else ""
        var rating = 0.0
        if (item.has("rating") && item.get("rating").isJsonObject) {
            val rObj = item.getAsJsonObject("rating")
            rating = parseDouble(firstNonEmpty(str(rObj, "kp"), str(rObj, "imdb")))
        }
        var seasons = 0
        var episodes = 0
        if (mediaType == "tv" && item.has("seasonsInfo") && item.get("seasonsInfo").isJsonArray) {
            val info = item.getAsJsonArray("seasonsInfo")
            seasons = info.size()
            for (s in info) {
                if (s.isJsonObject) episodes += parseInt(str(s.getAsJsonObject(), "episodesCount"))
            }
        }
        return SearchResult(
            tmdbId = if (item.has("id") && !item.get("id").isJsonNull) item.get("id").asLong else deterministicId("kp:" + str(item, "name")),
            imdbId = if (item.has("externalId") && item.get("externalId").isJsonObject)
                str(item.getAsJsonObject("externalId"), "imdb").ifBlank { null } else null,
            title = firstNonEmpty(str(item, "name"), str(item, "alternativeName"), str(item, "enName"), "Без названия"),
            originalTitle = firstNonEmpty(str(item, "alternativeName"), str(item, "enName"), str(item, "name")),
            mediaType = mediaType,
            posterPath = poster,
            backdropPath = if (item.has("backdrop") && item.get("backdrop").isJsonObject) str(item.getAsJsonObject("backdrop"), "url") else "",
            overview = firstNonEmpty(str(item, "description"), str(item, "shortDescription")),
            releaseDate = str(item, "year").ifBlank { str(item, "releaseYears") },
            voteAverage = rating,
            totalSeasons = seasons,
            totalEpisodes = episodes,
            source = "kinopoisk"
        )
    }

    // ---------- Shikimori ----------

    private fun shikimoriSearch(query: String): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val url = "https://shikimori.one/api/animes?search=${URLEncoder.encode(query, "UTF-8")}&limit=10"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "KinoLog/1.0")
            .header("Accept", "application/json")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) throw RuntimeException("HTTP ${resp.code}")
            val root = JsonParser.parseString(body)
            val arr = when {
                root.isJsonArray -> root.asJsonArray
                root.isJsonObject && root.asJsonObject.has("animes") && root.asJsonObject.get("animes").isJsonArray -> root.asJsonObject.getAsJsonArray("animes")
                else -> JsonArray()
            }
            for (el in arr) {
                if (el.isJsonObject) out.add(mapShikimori(el.getAsJsonObject()))
            }
        }
        return out
    }

    private fun shikimoriDetails(id: Long): SearchResult? {
        http.newCall(
            Request.Builder()
                .url("https://shikimori.one/api/animes/$id")
                .header("User-Agent", "KinoLog/1.0")
                .header("Accept", "application/json")
                .build()
        ).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code != 200) return null
            val root = JsonParser.parseString(body)
            if (!root.isJsonObject) return null
            return mapShikimori(root.getAsJsonObject())
        }
    }

    private fun mapShikimori(item: JsonObject): SearchResult {
        var poster = ""
        if (item.has("image") && item.get("image").isJsonObject) {
            val original = str(item.getAsJsonObject("image"), "original")
            if (original.isNotEmpty()) poster = if (original.startsWith("http")) original else "https://shikimori.one$original"
        }
        val episodes = parseInt(str(item, "episodes"))
        val episodesAired = parseInt(str(item, "episodes_aired"))
        val kind = str(item, "kind")
        return SearchResult(
            tmdbId = if (item.has("id") && !item.get("id").isJsonNull) item.get("id").asLong else deterministicId("shiki:" + str(item, "name")),
            imdbId = null,
            title = firstNonEmpty(str(item, "russian"), str(item, "name")),
            originalTitle = str(item, "name"),
            mediaType = "anime",
            posterPath = poster,
            backdropPath = "",
            overview = str(item, "description").replace(Regex("\\[.*?\\]"), "").trim(),
            releaseDate = str(item, "aired_on").take(4),
            voteAverage = parseDouble(str(item, "score")),
            totalSeasons = if (kind == "tv") 1 else 0,
            totalEpisodes = if (episodes > 0) episodes else episodesAired,
            source = "shikimori"
        )
    }

    // ---------- Plex ----------

    private fun plexSearch(query: String, wantedType: String = "all"): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        val base = config.plexUrl.trim().trimEnd('/')
        val token = config.plexToken.trim()
        val url = "$base/hubs/search?query=${URLEncoder.encode(query, "UTF-8")}&limit=20&includeCollections=0"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("X-Plex-Token", token)
            .header("X-Plex-Client-Identifier", "KinoLog-Android")
            .header("X-Plex-Product", "KinoLog")
            .header("X-Plex-Version", "1.0")
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            if (resp.code == 401 || resp.code == 403) throw RuntimeException("не авторизован (проверьте X-Plex-Token)")
            if (resp.code != 200) throw RuntimeException("HTTP ${resp.code}")
            val root = JsonParser.parseString(body).getAsJsonObject()
            val mc = if (root.has("MediaContainer") && root.get("MediaContainer").isJsonObject) root.getAsJsonObject("MediaContainer") else root
            val hubs = if (mc.has("Hub") && mc.get("Hub").isJsonArray) mc.getAsJsonArray("Hub") else JsonArray()
            for (hubEl in hubs) {
                val hub = hubEl.getAsJsonObject()
                val hubType = str(hub, "type")
                if (hubType != "movie" && hubType != "show") continue
                val metaArr = if (hub.has("Metadata") && hub.get("Metadata").isJsonArray) hub.getAsJsonArray("Metadata") else continue
                for (mEl in metaArr) {
                    val m = mEl.getAsJsonObject()
                    val mapped = mapPlex(m, base, token)
                    if (wantedType == "all" || wantedType == mapped.mediaType || (wantedType == "tv" && mapped.mediaType == "tv")) {
                        out.add(mapped)
                    }
                }
            }
        }
        return out
    }

    private fun mapPlex(item: JsonObject, base: String, token: String): SearchResult {
        val plexType = str(item, "type")
        val mediaType = if (plexType == "show") "tv" else "movie"
        val ratingKey = str(item, "ratingKey")
        val guid = str(item, "guid")
        val imdbId = Regex("imdb://(tt\\d+)").find(guid)?.groupValues?.get(1)
        val tmdbMatch = Regex("(?:tmdb|themoviedb)://(\\d+)").find(guid)?.groupValues?.get(1)?.toLongOrNull()
        val tmdbId = tmdbMatch ?: deterministicId("plex:$base:$ratingKey:${str(item, "title")}")
        val thumb = str(item, "thumb")
        val art = str(item, "art")
        fun plexImg(path: String): String {
            if (path.isBlank()) return ""
            if (path.startsWith("http")) return path
            val sep = if (path.contains("?")) "&" else "?"
            return "$base$path${sep}X-Plex-Token=$token"
        }
        val year = if (item.has("year") && !item.get("year").isJsonNull) item.get("year").asString else ""
        return SearchResult(
            tmdbId = tmdbId,
            imdbId = imdbId,
            title = firstNonEmpty(str(item, "title"), str(item, "originalTitle"), "Без названия"),
            originalTitle = firstNonEmpty(str(item, "originalTitle"), str(item, "title")),
            mediaType = mediaType,
            posterPath = plexImg(thumb),
            backdropPath = plexImg(art),
            overview = str(item, "summary"),
            releaseDate = year,
            voteAverage = parseDouble(str(item, "rating")),
            totalSeasons = parseInt(str(item, "childCount")).takeIf { mediaType == "tv" } ?: 0,
            totalEpisodes = parseInt(str(item, "leafCount")).takeIf { mediaType == "tv" } ?: 0,
            source = "plex"
        )
    }

    // ---------- URL resolution ----------

    private fun resolveUrl(url: String, errors: MutableList<String>): SearchResult? {
        try {
            val imdb = Regex("imdb\\.com/title/(tt\\d+)").find(url)
                ?: Regex("omdbapi\\.com/\\?i=(tt\\d+)").find(url)
            if (imdb != null) {
                if (omdbAvailable()) return omdbDetails(imdb.groupValues[1])
                errors.add("omdb: OMDB_API_KEY не задан для IMDB ссылки")
                return null
            }

            val shiki = Regex("shikimori\\.[a-z]+/(?:animes|mangas)/(?:[a-z0-9-]*-)?(\\d+)").find(url)
                ?: Regex("shikimori\\.[a-z]+/animes/(\\d+)").find(url)
            if (shiki != null) {
                return shikimoriDetails(shiki.groupValues[1].toLong())
            }

            val kp = Regex("kinopoisk\\.ru/(?:film|series)/(\\d+)").find(url)
            if (kp != null) {
                if (kinopoiskAvailable()) return kinopoiskDetails(kp.groupValues[1].toLong())
                errors.add("kinopoisk: KINOPOISK_API_TOKEN не задан для ссылки Кинопоиска")
                return null
            }
        } catch (e: Exception) {
            errors.add("link: ${e.message ?: "не удалось разобрать ссылку"}")
        }

        errors.add("Не удалось распознать ссылку - используйте ручной ввод")
        return null
    }

    private fun str(obj: JsonObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull) return ""
        return try {
            val el = obj.get(key)
            if (el.isJsonPrimitive) el.asString else ""
        } catch (_: Exception) { "" }
    }

    private fun parseDouble(s: String): Double {
        if (s.isBlank() || s == "N/A") return 0.0
        return try { s.replace(',', '.').toDouble() } catch (_: Exception) { 0.0 }
    }

    private fun parseInt(s: String): Int {
        if (s.isBlank() || s == "N/A") return 0
        return try { s.trim().toInt() } catch (_: Exception) { 0 }
    }

    private fun firstNonEmpty(vararg values: String): String {
        for (v in values) if (v.isNotBlank() && v != "N/A" && v != "null") return v
        return ""
    }
}
