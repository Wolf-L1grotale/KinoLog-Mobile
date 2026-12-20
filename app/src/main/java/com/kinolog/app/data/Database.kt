package com.kinolog.app.data

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.kinolog.app.model.DropboxTokens
import com.kinolog.app.model.ProviderSyncState
import com.kinolog.app.model.SyncState
import com.kinolog.app.model.SyncStatus
import com.kinolog.app.model.Title
import com.kinolog.app.sync.ContentHash
import com.kinolog.app.sync.HlcClock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * SQLite layer, fully compatible with the original KinoLog schema
 * (filmograf.db), so databases from the desktop app can be restored
 * from Dropbox backups as-is.
 */
class Database(context: Context, private val hlc: HlcClock) {

    companion object {
        const val DB_NAME = "filmograf.db"
    }

    private val appContext = context.applicationContext

    private val helper = object : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, 3) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS titles (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "tmdb_id INTEGER UNIQUE NOT NULL, " +
                "imdb_id TEXT, " +
                "title TEXT NOT NULL, " +
                "original_title TEXT, " +
                "media_type TEXT NOT NULL DEFAULT 'movie', " +
                "poster_path TEXT, " +
                "backdrop_path TEXT, " +
                "local_poster_path TEXT, " +
                "local_backdrop_path TEXT, " +
                "overview TEXT, " +
                "release_date TEXT, " +
                "vote_average REAL, " +
                "current_status TEXT NOT NULL DEFAULT 'watching', " +
                "current_season INTEGER DEFAULT 1, " +
                "current_episode INTEGER DEFAULT 1, " +
                "total_seasons INTEGER DEFAULT 0, " +
                "total_episodes INTEGER DEFAULT 0, " +
                "notes TEXT, " +
                "personal_rating REAL, " +
                "hlc_time INTEGER DEFAULT 0, " +
                "hlc_counter INTEGER DEFAULT 0, " +
                "device_id TEXT DEFAULT '', " +
                "deleted_at TIMESTAMP, " +
                "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS backup_log (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "backup_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "status TEXT NOT NULL, " +
                "file_size INTEGER, " +
                "error_message TEXT)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS dropbox_tokens (" +
                "id INTEGER PRIMARY KEY CHECK (id = 1), " +
                "access_token TEXT NOT NULL, " +
                "refresh_token TEXT NOT NULL, " +
                "expires_at REAL, " +
                "account_name TEXT, " +
                "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)"
            )
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS sync_log (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "sync_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP, " +
                "sync_type TEXT NOT NULL, " +
                "status TEXT NOT NULL, " +
                "message TEXT, " +
                "local_hash TEXT, " +
                "remote_hash TEXT)"
            )
            migrate(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            migrate(db)
        }

        override fun onOpen(db: SQLiteDatabase) {
            // Safety net for existing installs that already were on v2 before provider_state existed.
            migrate(db)
        }

        private fun migrate(db: SQLiteDatabase) {
            try { db.execSQL("ALTER TABLE titles ADD COLUMN deleted_at TIMESTAMP") } catch (_: Exception) { }
            try { db.execSQL("ALTER TABLE titles ADD COLUMN personal_rating REAL") } catch (_: Exception) { }
            try { db.execSQL("ALTER TABLE titles ADD COLUMN hlc_time INTEGER DEFAULT 0") } catch (_: Exception) { }
            try { db.execSQL("ALTER TABLE titles ADD COLUMN hlc_counter INTEGER DEFAULT 0") } catch (_: Exception) { }
            try { db.execSQL("ALTER TABLE titles ADD COLUMN device_id TEXT DEFAULT ''") } catch (_: Exception) { }
            // Enpass-style sync_info: identity + revision of the last transfer.
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS sync_state (" +
                "id INTEGER PRIMARY KEY CHECK (id = 1), " +
                "vault_id TEXT, " +
                "remote_id TEXT, " +
                "remote_rev TEXT, " +
                "remote_hash TEXT, " +
                "remote_modified TEXT, " +
                "local_fingerprint TEXT, " +
                "last_sync_time TIMESTAMP)"
            )
            // Per-provider state (supports multiple providers like Enpass).
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS provider_state (" +
                "provider TEXT PRIMARY KEY, " +
                "vault_id TEXT, " +
                "remote_id TEXT, " +
                "remote_rev TEXT, " +
                "remote_hash TEXT, " +
                "remote_modified TEXT, " +
                "local_fingerprint TEXT, " +
                "last_sync_time TIMESTAMP, " +
                "account_name TEXT, " +
                "config_json TEXT, " +
                "updated_at TIMESTAMP)"
            )
        }
    }

    private fun db(): SQLiteDatabase = helper.getWritableDatabase()

    // PRAGMA statements return a result row, and execSQL rejects statements
    // that return data (SQLiteException "Queries can be performed using
    // query or rawQuery methods only") — so they must run via rawQuery.
    private fun runPragma(sql: String) {
        try {
            db().rawQuery(sql, null).use { it.moveToNext() }
        } catch (_: Exception) { }
    }

    fun init() {
        runPragma("PRAGMA journal_mode=WAL")
    }

    fun checkpoint() {
        runPragma("PRAGMA wal_checkpoint(TRUNCATE)")
    }

    fun nowIso(): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun mapTitle(c: Cursor): Title {
        return Title(
            id = c.getLong(0),
            tmdbId = c.getLong(1),
            imdbId = c.getString(2),
            title = c.getString(3),
            originalTitle = c.getString(4),
            mediaType = c.getString(5) ?: "movie",
            posterPath = c.getString(6),
            backdropPath = c.getString(7),
            localPosterPath = c.getString(8),
            localBackdropPath = c.getString(9),
            overview = c.getString(10),
            releaseDate = c.getString(11),
            voteAverage = if (!c.isNull(12)) c.getDouble(12) else null,
            currentStatus = c.getString(13) ?: "watching",
            currentSeason = c.getInt(14),
            currentEpisode = c.getInt(15),
            totalSeasons = c.getInt(16),
            totalEpisodes = c.getInt(17),
            notes = c.getString(18),
            personalRating = if (!c.isNull(19)) c.getDouble(19) else null,
            hlcTime = c.getLong(20),
            hlcCounter = c.getLong(21),
            deviceId = c.getString(22) ?: "",
            deletedAt = c.getString(23),
            createdAt = c.getString(24),
            updatedAt = c.getString(25)
        )
    }

    private val TITLE_COLUMNS =
        "id, tmdb_id, imdb_id, title, original_title, media_type, poster_path, backdrop_path, " +
        "local_poster_path, local_backdrop_path, overview, release_date, vote_average, current_status, " +
        "current_season, current_episode, total_seasons, total_episodes, notes, personal_rating, " +
        "hlc_time, hlc_counter, device_id, deleted_at, created_at, updated_at"

    private fun select(sql: String, args: Array<String>? = null, block: (Cursor) -> Unit) {
        db().rawQuery(sql, args).use { c -> block(c) }
    }

    fun addTitle(
        tmdbId: Long, imdbId: String?, title: String, originalTitle: String,
        mediaType: String, posterPath: String?, backdropPath: String?,
        localPoster: String?, localBackdrop: String?, overview: String?,
        releaseDate: String?, voteAverage: Double, totalSeasons: Int, totalEpisodes: Int
    ): Title? {
        try {
            db().execSQL(
                "INSERT INTO titles (tmdb_id, imdb_id, title, original_title, media_type, poster_path, " +
                "backdrop_path, local_poster_path, local_backdrop_path, overview, release_date, vote_average, " +
                "total_seasons, total_episodes, deleted_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL)",
                arrayOf<Any?>(tmdbId, imdbId, title, originalTitle, mediaType, posterPath, backdropPath,
                    localPoster, localBackdrop, overview, releaseDate, voteAverage, totalSeasons, totalEpisodes)
            )
        } catch (e: Exception) {
            db().execSQL(
                "UPDATE titles SET deleted_at = NULL, title = ?, original_title = ?, media_type = ?, " +
                "poster_path = ?, backdrop_path = ?, overview = ?, release_date = ?, vote_average = ?, " +
                "total_seasons = ?, total_episodes = ?, imdb_id = ? WHERE tmdb_id = ?",
                arrayOf<Any?>(title, originalTitle, mediaType, posterPath, backdropPath, overview, releaseDate,
                    voteAverage, totalSeasons, totalEpisodes, imdbId, tmdbId)
            )
        }
        return getTitle(tmdbId)
    }

    fun getAllTitles(): List<Title> {
        val out = ArrayList<Title>()
        select("SELECT $TITLE_COLUMNS FROM titles WHERE deleted_at IS NULL ORDER BY updated_at DESC") { c ->
            while (c.moveToNext()) out.add(mapTitle(c))
        }
        return out
    }

    fun getTitle(tmdbId: Long): Title? {
        var result: Title? = null
        select("SELECT $TITLE_COLUMNS FROM titles WHERE tmdb_id = ? AND deleted_at IS NULL",
            arrayOf(tmdbId.toString())) { c ->
            if (c.moveToNext()) result = mapTitle(c)
        }
        return result
    }

    fun getTitleAny(tmdbId: Long): Title? {
        var result: Title? = null
        select("SELECT $TITLE_COLUMNS FROM titles WHERE tmdb_id = ?", arrayOf(tmdbId.toString())) { c ->
            if (c.moveToNext()) result = mapTitle(c)
        }
        return result
    }

    fun updateTitle(tmdbId: Long, updates: Map<String, Any?>, merge: Boolean = false): Title? {
        val allowed = setOf(
            "current_status", "current_season", "current_episode", "notes",
            "local_poster_path", "local_backdrop_path", "personal_rating"
        )
        val filtered = LinkedHashMap<String, Any?>()
        for ((k, v) in updates) {
            if (v != null && allowed.contains(k)) filtered[k] = v
        }
        if (filtered.isEmpty()) return getTitleAny(tmdbId)

        filtered["updated_at"] = nowIso()
        if (!merge) {
            val h = hlc.tick()
            filtered["hlc_time"] = h.time
            filtered["hlc_counter"] = h.counter
            filtered["device_id"] = h.deviceId
        }

        val setClause = filtered.keys.joinToString(", ") { "$it = ?" }
        val values = ArrayList<Any?>(filtered.values)
        values.add(tmdbId)
        db().execSQL("UPDATE titles SET $setClause WHERE tmdb_id = ?", values.toArray())
        return getTitleAny(tmdbId)
    }

    fun setHlc(tmdbId: Long, time: Long, counter: Long, deviceId: String) {
        db().execSQL(
            "UPDATE titles SET hlc_time = ?, hlc_counter = ?, device_id = ? WHERE tmdb_id = ?",
            arrayOf(time, counter, deviceId, tmdbId)
        )
    }

    /**
     * Apply a row received from another device verbatim (HLC last-writer-wins).
     * Device-local cover paths are kept when the row already exists; created_at
     * is only written on insert.
     */
    fun applyRemoteTitle(t: Title) {
        val values = android.content.ContentValues()
        values.put("imdb_id", t.imdbId)
        values.put("title", t.title)
        values.put("original_title", t.originalTitle)
        values.put("media_type", t.mediaType)
        values.put("poster_path", t.posterPath)
        values.put("backdrop_path", t.backdropPath)
        values.put("overview", t.overview)
        values.put("release_date", t.releaseDate)
        values.put("vote_average", t.voteAverage)
        values.put("current_status", t.currentStatus)
        values.put("current_season", t.currentSeason)
        values.put("current_episode", t.currentEpisode)
        values.put("total_seasons", t.totalSeasons)
        values.put("total_episodes", t.totalEpisodes)
        values.put("notes", t.notes)
        values.put("personal_rating", t.personalRating)
        values.put("hlc_time", t.hlcTime)
        values.put("hlc_counter", t.hlcCounter)
        values.put("device_id", t.deviceId)
        values.put("deleted_at", t.deletedAt)
        values.put("updated_at", nowIso())

        val rows = db().update("titles", values, "tmdb_id = ?", arrayOf(t.tmdbId.toString()))
        if (rows > 0) return

        values.put("tmdb_id", t.tmdbId)
        values.put("local_poster_path", t.localPosterPath)
        values.put("local_backdrop_path", t.localBackdropPath)
        values.put("created_at", nowIso())
        db().insert("titles", null, values)
    }

    fun softDeleteTitle(tmdbId: Long): Boolean {
        var exists = false
        select("SELECT 1 FROM titles WHERE tmdb_id = ? AND deleted_at IS NULL",
            arrayOf(tmdbId.toString())) { c -> exists = c.moveToNext() }
        if (!exists) return false
        val now = nowIso()
        val h = hlc.tick()
        db().execSQL(
            "UPDATE titles SET deleted_at = ?, hlc_time = ?, hlc_counter = ?, device_id = ?, updated_at = ? " +
            "WHERE tmdb_id = ? AND deleted_at IS NULL",
            arrayOf<Any?>(now, h.time, h.counter, h.deviceId, now, tmdbId)
        )
        return true
    }

    fun hardDeleteTitle(tmdbId: Long): Boolean {
        var exists = false
        select("SELECT 1 FROM titles WHERE tmdb_id = ?", arrayOf(tmdbId.toString())) { c -> exists = c.moveToNext() }
        if (!exists) return false
        db().execSQL("DELETE FROM titles WHERE tmdb_id = ?", arrayOf<Any?>(tmdbId))
        return true
    }

    fun getAllTitlesIncludingDeleted(): List<Title> {
        val out = ArrayList<Title>()
        select("SELECT $TITLE_COLUMNS FROM titles ORDER BY updated_at DESC") { c ->
            while (c.moveToNext()) out.add(mapTitle(c))
        }
        return out
    }

    fun logSync(type: String, status: String, message: String?, localHash: String?, remoteHash: String?) {
        db().execSQL(
            "INSERT INTO sync_log (sync_time, sync_type, status, message, local_hash, remote_hash) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf(nowIso(), type, status, message, localHash, remoteHash)
        )
    }

    fun getSyncStatus(): SyncStatus {
        var result: SyncStatus? = null
        select("SELECT sync_time, sync_type, status, message FROM sync_log ORDER BY sync_time DESC LIMIT 1") { c ->
            if (c.moveToNext()) {
                result = SyncStatus(
                    syncTime = c.getString(0),
                    syncType = c.getString(1),
                    status = c.getString(2),
                    message = c.getString(3) ?: ""
                )
            }
        }
        return result ?: SyncStatus(null, null, "never", "Синхронизация ещё не выполнялась")
    }

    /** Logical checksum of the whole titles table (live rows + tombstones). */
    fun contentFingerprint(): String = ContentHash.of(getAllTitlesIncludingDeleted())

    fun getSyncState(): SyncState {
        var state: SyncState? = null
        select(
            "SELECT vault_id, remote_id, remote_rev, remote_hash, remote_modified, " +
            "local_fingerprint, last_sync_time FROM sync_state WHERE id = 1"
        ) { c ->
            if (c.moveToNext()) {
                val vault = c.getString(0)
                state = SyncState(
                    vaultId = if (vault.isNullOrBlank()) newVaultId() else vault,
                    remoteId = c.getString(1),
                    remoteRev = c.getString(2),
                    remoteHash = c.getString(3),
                    remoteModified = c.getString(4),
                    localFingerprint = c.getString(5),
                    lastSyncTime = c.getString(6)
                )
            }
        }
        return state ?: SyncState(vaultId = newVaultId())
    }

    fun saveSyncState(state: SyncState) {
        // INSERT OR REPLACE instead of UPSERT: ON CONFLICT ... DO UPDATE needs
        // SQLite 3.24 (API 30), while this app supports API 24.
        db().execSQL(
            "INSERT OR REPLACE INTO sync_state (id, vault_id, remote_id, remote_rev, remote_hash, " +
            "remote_modified, local_fingerprint, last_sync_time) VALUES (1, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                state.vaultId, state.remoteId, state.remoteRev, state.remoteHash,
                state.remoteModified, state.localFingerprint, state.lastSyncTime ?: nowIso()
            )
        )
    }

    private fun ensureProviderStateTable() {
        try {
            db().execSQL(
                "CREATE TABLE IF NOT EXISTS provider_state (" +
                "provider TEXT PRIMARY KEY, vault_id TEXT, remote_id TEXT, remote_rev TEXT, remote_hash TEXT, " +
                "remote_modified TEXT, local_fingerprint TEXT, last_sync_time TIMESTAMP, account_name TEXT, config_json TEXT, updated_at TIMESTAMP)"
            )
        } catch (_: Exception) { }
    }

    fun getProviderState(provider: String): ProviderSyncState {
        ensureProviderStateTable()
        var state: ProviderSyncState? = null
        try {
            select(
                "SELECT vault_id, remote_id, remote_rev, remote_hash, remote_modified, " +
                "local_fingerprint, last_sync_time, account_name, config_json FROM provider_state WHERE provider = ?",
                arrayOf(provider)
            ) { c ->
                if (c.moveToNext()) {
                    val vault = c.getString(0)
                    state = ProviderSyncState(
                        provider = provider,
                        vaultId = if (vault.isNullOrBlank()) newVaultId() else vault,
                        remoteId = c.getString(1),
                        remoteRev = c.getString(2),
                        remoteHash = c.getString(3),
                        remoteModified = c.getString(4),
                        localFingerprint = c.getString(5),
                        lastSyncTime = c.getString(6),
                        accountName = c.getString(7),
                        configJson = c.getString(8) ?: "{}"
                    )
                }
            }
        } catch (_: Exception) {
            // Table may be missing on an edge-case upgrade path; fall back to legacy/default below.
        }
        if (state != null) return state!!
        val legacy = getSyncState()
        // Seed Dropbox from legacy sync_state so existing users don't re-sync blindly.
        return if (provider == "dropbox" && (legacy.lastSyncTime != null || legacy.localFingerprint != null || legacy.remoteId != null)) {
            val seeded = ProviderSyncState(
                provider = provider,
                vaultId = legacy.vaultId,
                remoteId = legacy.remoteId,
                remoteRev = legacy.remoteRev,
                remoteHash = legacy.remoteHash,
                remoteModified = legacy.remoteModified,
                localFingerprint = legacy.localFingerprint,
                lastSyncTime = legacy.lastSyncTime,
                accountName = getDropboxTokens()?.accountName
            )
            saveProviderState(seeded)
            seeded
        } else {
            ProviderSyncState(provider = provider, vaultId = newVaultId())
        }
    }

    fun saveProviderState(state: ProviderSyncState) {
        ensureProviderStateTable()
        db().execSQL(
            "INSERT OR REPLACE INTO provider_state (provider, vault_id, remote_id, remote_rev, remote_hash, " +
            "remote_modified, local_fingerprint, last_sync_time, account_name, config_json, updated_at) " +
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf(
                state.provider, state.vaultId, state.remoteId, state.remoteRev, state.remoteHash,
                state.remoteModified, state.localFingerprint, state.lastSyncTime ?: nowIso(),
                state.accountName, state.configJson, nowIso()
            )
        )
        // Keep legacy sync_state in sync for Dropbox so old code / external tools stay consistent.
        if (state.provider == "dropbox") {
            saveSyncState(
                SyncState(
                    vaultId = state.vaultId,
                    remoteId = state.remoteId,
                    remoteRev = state.remoteRev,
                    remoteHash = state.remoteHash,
                    remoteModified = state.remoteModified,
                    localFingerprint = state.localFingerprint,
                    lastSyncTime = state.lastSyncTime
                )
            )
        }
    }

    private fun newVaultId(): String = UUID.randomUUID().toString().replace("-", "")

    fun logBackup(status: String, fileSize: Int, errorMessage: String?) {
        db().execSQL(
            "INSERT INTO backup_log (backup_time, status, file_size, error_message) VALUES (?, ?, ?, ?)",
            arrayOf(nowIso(), status, fileSize, errorMessage)
        )
    }

    fun saveDropboxTokens(accessToken: String, refreshToken: String, expiresAt: Double?, accountName: String?) {
        db().execSQL(
            "INSERT OR REPLACE INTO dropbox_tokens (id, access_token, refresh_token, expires_at, account_name, updated_at) " +
            "VALUES (1, ?, ?, ?, ?, CURRENT_TIMESTAMP)",
            arrayOf(accessToken, refreshToken, expiresAt, accountName)
        )
    }

    fun getDropboxTokens(): DropboxTokens? {
        var result: DropboxTokens? = null
        select("SELECT access_token, refresh_token, expires_at, account_name FROM dropbox_tokens WHERE id = 1") { c ->
            if (c.moveToNext()) {
                result = DropboxTokens(
                    accessToken = c.getString(0),
                    refreshToken = c.getString(1),
                    expiresAt = if (!c.isNull(2)) c.getDouble(2) else null,
                    accountName = c.getString(3)
                )
            }
        }
        return result
    }

    fun deleteDropboxTokens() {
        db().execSQL("DELETE FROM dropbox_tokens WHERE id = 1")
    }

    fun databaseFile(): File {
        return appContext.getDatabasePath(DB_NAME)
    }

    fun executeUpdateRaw(sql: String, vararg args: Any?) {
        db().execSQL(sql, args)
    }
}




