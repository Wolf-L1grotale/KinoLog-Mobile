package com.kinolog.app.api

import com.kinolog.app.config.AppConfig
import com.kinolog.app.model.SearchResult
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

/**
 * Search sources — ports of tmdb.py / kinopoisk.py:
 * OMDb (needs key), KinoPoisk (needs token), Shikimori (no key),
 * manual entry fallback, and link parsing (IMDB / Shikimori / KinoPoisk).
 */
class SearchManager(private val config: AppConfig) {
    private val http = OkHttpClient()
    private val gson = Gson()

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

    fun omdbAvailable(): Boolean = config.omdbKey.isNotEmpty()
    fun kinopoiskAvailable(): Boolean = config.kinopoiskToken.isNotEmpty()

    private fun checkShikimori(): Boolean {
        try {
            http.newCall(
                Request.Builder()
                    .url("https://shikimori.io/api/animes?limit=1")
                    .header("User-Agent", "KinoLog/1.0")
                    .build()
            ).execute().use { return it.code == 200 }
        } catch (_: Exception) {
            return false
        }
    }

    fun search(query: String, type: String): SearchResponse {
        val errors = ArrayList<String>()

        if (query.startsWith("http")) {
            val resolved = resolveUrl(query, errors)
            if (resolved != null) return SearchResponse(listOf(resolved), errors, null)
            return SearchResponse(manual(query), errors, null)
        }

        var results = ArrayList<SearchResult>()

        if (type == "anime") {
            if (checkShikimori()) {
                results.addAll(shikimoriSearch(query))
            } else {
                errors.add("shikimori: недоступен")
                results.addAll(manual(query))
            }
        } else {
            if (omdbAvailable()) {
                results.addAll(omdbSearch(query, if (type == "all") "" else type))
            } else {
                errors.add("omdb: OMDB_API_KEY не задан")
            }

            if (results.isEmpty() && kinopoiskAvailable()) {
                results.addAll(kinopoiskSearch(query))
            } else if (results.isEmpty() && !kinopoiskAvailable()) {
                errors.add("kinopoisk: KINOPOISK_API_TOKEN не задан")
            }

            if (results.isEmpty()) {
                results.addAll(manual(query))
            }
        }

        // Deduplicate by imdb_id or lowercased title (same as original).
        val seen = HashSet<String>()
        val unique = ArrayList<SearchResult>()
        for (r in results) {
            val key = r.imdbId ?: r.title.lowercase()
            if (!seen.contains(key)) {
                seen.add(key)
                unique.add(r)
            }
        }
        return SearchResponse(unique.take(15), errors, null)
    }

    private fun manual(query: String): List<SearchResult> {
        return listOf(SearchResult(
            tmdbId = deterministicId("manual:" + query),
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
        try {
            val url = "https://www.omdbapi.com/?apikey=${config.omdbKey}&s=${java.net.URLEncoder.encode(query, "UTF-8")}" +
                (if (mediaType.isNotEmpty()) "&type=$mediaType" else "")
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (resp.code != 200) return out
                val data = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
                if (data.has("Response") && data.get("Response").asString == "True") {
                    val search = data.getAsJsonArray("Search")
                    if (search != null) {
                        for (item in search.take(10)) {
                            val id = item.getAsJsonObject().get("imdbID").asString
                            val details = omdbDetails(id)
                            if (details != null) out.add(details)
                        }
                    }
                }
            }
        } catch (_: Exception) { }
        return out
    }

    private fun omdbDetails(imdbId: String): SearchResult? {
        try {
            val url = "https://www.omdbapi.com/?apikey=${config.omdbKey}&i=$imdbId&plot=full"
            http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                if (resp.code != 200) return null
                val item = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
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
                    overview = str(item, "Plot"),
                    releaseDate = str(item, "Year"),
                    voteAverage = parseDouble(str(item, "imdbRating")),
                    totalSeasons = parseInt(str(item, "totalSeasons")),
                    totalEpisodes = 0,
                    source = "omdb"
                )
            }
        } catch (_: Exception) { }
        return null
    }

    // ---------- KinoPoisk ----------

    private fun kinopoiskSearch(query: String): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        try {
            val url = "https://api.poiskkino.dev/v1.4/movie/search?query=${java.net.URLEncoder.encode(query, "UTF-8")}&limit=10"
            http.newCall(
                Request.Builder()
                    .url(url)
                    .header("X-API-KEY", config.kinopoiskToken)
                    .header("Accept", "application/json")
                    .build()
            ).execute().use { resp ->
                if (resp.code != 200) return out
                val data = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
                val docs = data.getAsJsonArray("docs")
                if (docs != null) {
                    for (doc in docs) out.add(mapKinopoisk(doc.getAsJsonObject()))
                }
            }
        } catch (_: Exception) { }
        return out
    }

    private fun kinopoiskDetails(kpId: Long): SearchResult? {
        try {
            http.newCall(
                Request.Builder()
                    .url("https://api.poiskkino.dev/v1.4/movie/$kpId")
                    .header("X-API-KEY", config.kinopoiskToken)
                    .header("Accept", "application/json")
                    .build()
            ).execute().use { resp ->
                if (resp.code != 200) return null
                val item = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
                if (item == null || !item.has("id")) return null
                return mapKinopoisk(item)
            }
        } catch (_: Exception) { }
        return null
    }

    private fun mapKinopoisk(item: JsonObject): SearchResult {
        val mediaType = if (str(item, "type") == "series") "tv" else "movie"
        var poster = ""
        if (item.has("poster") && item.getAsJsonObject("poster") != null) {
            poster = str(item.getAsJsonObject("poster"), "url")
        }
        var rating = 0.0
        if (item.has("rating") && item.getAsJsonObject("rating") != null) {
            val kp = item.getAsJsonObject("rating").getAsJsonObject("kinopoisk")
            if (kp != null) rating = parseDouble(str(kp, "value"))
        }
        var seasons = 0
        var episodes = 0
        if (mediaType == "tv" && item.has("seasonsInfo")) {
            val info = item.getAsJsonArray("seasonsInfo")
            if (info != null) {
                seasons = info.size()
                for (s in info) episodes += parseInt(str(s.getAsJsonObject(), "episodesCount"))
            }
        }
        return SearchResult(
            tmdbId = item.get("id").asLong,
            imdbId = null,
            title = firstNonEmpty(str(item, "name"), str(item, "alternativeName"), "Без названия"),
            originalTitle = firstNonEmpty(str(item, "alternativeName"), str(item, "name")),
            mediaType = mediaType,
            posterPath = poster,
            backdropPath = if (item.has("backdrop") && item.getAsJsonObject("backdrop") != null)
                str(item.getAsJsonObject("backdrop"), "url") else "",
            overview = str(item, "description"),
            releaseDate = str(item, "year"),
            voteAverage = rating,
            totalSeasons = seasons,
            totalEpisodes = episodes,
            source = "kinopoisk"
        )
    }

    // ---------- Shikimori ----------

    private fun shikimoriSearch(query: String): List<SearchResult> {
        val out = ArrayList<SearchResult>()
        try {
            http.newCall(
                Request.Builder()
                    .url("https://shikimori.io/api/animes?search=${java.net.URLEncoder.encode(query, "UTF-8")}&limit=10")
                    .header("User-Agent", "KinoLog/1.0")
                    .build()
            ).execute().use { resp ->
                if (resp.code != 200) return out
                val data = JsonParser.parseString(resp.body!!.string()).getAsJsonObject()
                if (data == null) return out
                for (arr in data.getAsJsonArray()) {
                    out.add(mapShikimori(arr.getAsJsonObject()))
                }
            }
        } catch (_: Exception) { }
        return out
    }

    private fun shikimoriDetails(id: Long): SearchResult? {
        try {
            http.newCall(
                Request.Builder()
                    .url("https://shikimori.io/api/animes/$id")
                    .header("User-Agent", "KinoLog/1.0")
                    .build()
            ).execute().use { resp ->
                if (resp.code != 200) return null
                return mapShikimori(JsonParser.parseString(resp.body!!.string()).getAsJsonObject())
            }
        } catch (_: Exception) { }
        return null
    }

    private fun mapShikimori(item: JsonObject): SearchResult {
        var poster = ""
        if (item.has("image") && item.getAsJsonObject("image") != null) {
            val original = str(item.getAsJsonObject("image"), "original")
            if (original.isNotEmpty()) poster = "https://shikimori.io$original"
        }
        val episodes = parseInt(str(item, "episodes"))
        val episodesAired = parseInt(str(item, "episodes_aired"))
        return SearchResult(
            tmdbId = item.get("id").asLong,
            imdbId = null,
            title = firstNonEmpty(str(item, "russian"), str(item, "name")),
            originalTitle = str(item, "name"),
            mediaType = "anime",
            posterPath = poster,
            backdropPath = "",
            overview = str(item, "description"),
            releaseDate = str(item, "aired_on").take(4),
            voteAverage = parseDouble(str(item, "score")),
            totalSeasons = if (str(item, "kind") == "tv") 1 else 0,
            totalEpisodes = if (episodes > 0) episodes else episodesAired,
            source = "shikimori"
        )
    }

    // ---------- URL resolution ----------

    private fun resolveUrl(url: String, errors: ArrayList<String>): SearchResult? {
        val imdb = Regex("imdb\\.com/title/(tt\\d+)").find(url)
            ?: Regex("omdbapi\\.com/\\?i=(tt\\d+)").find(url)
        if (imdb != null && omdbAvailable()) {
            return omdbDetails(imdb.groupValues[1])
        }

        val shiki = Regex("shikimori\\.\\w+/anime[s]?/(\\d+)").find(url)
        if (shiki != null) {
            return shikimoriDetails(shiki.groupValues[1].toLong())
        }

        val kp = Regex("kinopoisk\\.ru/(?:film|series)/(\\d+)").find(url)
        if (kp != null && kinopoiskAvailable()) {
            return kinopoiskDetails(kp.groupValues[1].toLong())
        }

        errors.add("Не удалось распознать ссылку — добавляйте вручную")
        return null
    }

    private fun str(obj: JsonObject?, key: String): String {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull) return ""
        return obj.get(key).asString
    }

    private fun parseDouble(s: String): Double {
        try { return s.toDouble() } catch (_: Exception) { return 0.0 }
    }

    private fun parseInt(s: String): Int {
        try { return Integer.parseInt(s) } catch (_: Exception) { return 0 }
    }

    private fun firstNonEmpty(vararg values: String): String {
        for (v in values) if (v.isNotEmpty()) return v
        return ""
    }
}
