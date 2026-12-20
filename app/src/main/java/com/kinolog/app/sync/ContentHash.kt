package com.kinolog.app.sync

import com.kinolog.app.model.Title
import java.security.MessageDigest

/**
 * Deterministic "logical checksum" of the title table.
 *
 * Enpass compares a vault checksum (md5Checksum) stored in its sync_info before
 * deciding whether the local or the cloud copy is dirty. A raw SQLite file hash
 * is unsuitable here: page layout, WAL checkpoints and autoincrement ids differ
 * between devices even when the content is identical. This hash only covers
 * user-visible data and the HLC that orders edits, so two devices that merged
 * to the same state produce the same value.
 */
object ContentHash {
    private const val SEP = "\u0001"
    private const val NULL = "\u0000"

    fun of(titles: List<Title>): String {
        val md = MessageDigest.getInstance("MD5")
        for (t in titles.sortedBy { it.tmdbId }) {
            val fields = listOf(
                t.tmdbId.toString(),
                t.imdbId ?: NULL,
                t.title,
                t.originalTitle ?: NULL,
                t.mediaType,
                t.posterPath ?: NULL,
                t.backdropPath ?: NULL,
                // local_poster_path / local_backdrop_path are device-local cache
                // paths, not vault content, so they are excluded.
                t.overview ?: NULL,
                t.releaseDate ?: NULL,
                t.voteAverage?.toString() ?: NULL,
                t.currentStatus,
                t.currentSeason.toString(),
                t.currentEpisode.toString(),
                t.totalSeasons.toString(),
                t.totalEpisodes.toString(),
                t.notes ?: NULL,
                t.personalRating?.toString() ?: NULL,
                t.hlcTime.toString(),
                t.hlcCounter.toString(),
                t.deviceId,
                t.deletedAt ?: NULL
            )
            md.update(fields.joinToString(SEP).toByteArray(Charsets.UTF_8))
            md.update('\n'.code.toByte())
        }
        return hex(md.digest())
    }

    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }
}
