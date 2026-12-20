package com.kinolog.app.model

data class Title(
    val id: Long,
    val tmdbId: Long,
    val imdbId: String?,
    val title: String,
    val originalTitle: String?,
    val mediaType: String,          // movie / tv / anime
    val posterPath: String?,
    val backdropPath: String?,
    val localPosterPath: String?,
    val localBackdropPath: String?,
    val overview: String?,
    val releaseDate: String?,
    val voteAverage: Double?,
    val currentStatus: String,     // watching / completed / planned / dropped
    val currentSeason: Int,
    val currentEpisode: Int,
    val totalSeasons: Int,
    val totalEpisodes: Int,
    val notes: String?,
    val personalRating: Double?,
    val hlcTime: Long,
    val hlcCounter: Long,
    val deviceId: String,
    val deletedAt: String?,
    val createdAt: String?,
    val updatedAt: String?
)

data class SearchResult(
    val tmdbId: Long,
    val imdbId: String?,
    val title: String,
    val originalTitle: String,
    val mediaType: String,
    val posterPath: String,
    val backdropPath: String,
    val overview: String,
    val releaseDate: String,
    val voteAverage: Double,
    val totalSeasons: Int,
    val totalEpisodes: Int,
    val source: String
)

data class SyncResult(
    val action: String,
    val message: String
)

data class SyncStatus(
    val syncTime: String?,
    val syncType: String?,
    val status: String,
    val message: String
)

data class DropboxTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Double?,
    val accountName: String?
)

/**
 * Persisted sync state, mirroring Enpass' per-vault sync_info:
 *  - vaultId: identity of this local store (used to reject a foreign cloud vault)
 *  - remoteId: vault id advertised by the cloud copy
 *  - remoteRev / remoteHash / remoteModified: cloud revision of the last transfer
 *  - localFingerprint: ContentHash of the DB at the last successful sync,
 *    used to detect whether the local copy is dirty
 */
data class SyncState(
    val vaultId: String,
    val remoteId: String? = null,
    val remoteRev: String? = null,
    val remoteHash: String? = null,
    val remoteModified: String? = null,
    val localFingerprint: String? = null,
    val lastSyncTime: String? = null
)

enum class SyncProvider(val id: String, val title: String, val subtitle: String, val available: Boolean = true) {
    DROPBOX("dropbox", "Dropbox", "Облачное хранилище"),
    WEBDAV("webdav", "WebDAV", "Собственный сервер / Nextcloud"),
    FOLDER("folder", "Папка", "Локальная папка или сетевой диск"),
    WIFI("wifi", "Wi-Fi Sync", "Синхронизация по локальной сети", available = false);

    companion object {
        fun fromId(id: String?): SyncProvider = entries.firstOrNull { it.id == id } ?: DROPBOX
    }
}

data class ProviderSyncState(
    val provider: String,
    val vaultId: String,
    val remoteId: String? = null,
    val remoteRev: String? = null,
    val remoteHash: String? = null,
    val remoteModified: String? = null,
    val localFingerprint: String? = null,
    val lastSyncTime: String? = null,
    val accountName: String? = null,
    val configJson: String = "{}"
)
