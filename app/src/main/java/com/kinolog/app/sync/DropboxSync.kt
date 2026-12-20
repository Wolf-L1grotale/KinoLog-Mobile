package com.kinolog.app.sync

import android.content.Context
import android.os.Build
import com.kinolog.app.config.AppConfig
import com.kinolog.app.data.Database
import com.kinolog.app.images.CoverStore
import com.kinolog.app.model.ProviderSyncState
import com.kinolog.app.model.SyncProvider
import com.kinolog.app.model.SyncResult
import com.kinolog.app.model.Title
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Provider-agnostic sync engine (Enpass-style): vault identity + revision +
 * content checksum, dirty-side transfer, HLC merge, tombstone-only deletions.
 * Storage backends: Dropbox / WebDAV / Folder (SAF or path). Wi-Fi is listed
 * in UI but not implemented on mobile.
 */
class DropboxSync(
    private val context: Context,
    private val db: Database,
    private val config: AppConfig,
    private val hlc: HlcClock,
    private val covers: CoverStore
) {
    companion object {
        const val SYNC_FILE_NAME = "kinolog_sync.zip"
    }

    private val gson = Gson()

    private data class RemoteSyncInfo(val vaultId: String?, val checksum: String?)
    private data class MergeOutcome(val inserted: Int, val updated: Int, val deleted: Int, val remoteFingerprint: String)

    fun backendFor(provider: SyncProvider = activeProvider()): SyncBackend? = when (provider) {
        SyncProvider.DROPBOX -> DropboxBackend(db, config)
        SyncProvider.WEBDAV -> WebDavBackend(context, config)
        SyncProvider.FOLDER -> FolderBackend(context, config)
        SyncProvider.WIFI -> null
    }

    fun activeProvider(): SyncProvider = SyncProvider.fromId(config.syncProvider)

    fun isConnected(): Boolean = backendFor()?.isConnected() == true

    fun isConfigured(provider: SyncProvider = activeProvider()): Boolean = backendFor(provider)?.isConfigured() == true

    fun accountLabel(provider: SyncProvider = activeProvider()): String? = backendFor(provider)?.accountLabel()

    fun state(provider: SyncProvider = activeProvider()): ProviderSyncState = db.getProviderState(provider.id)

    fun setActiveProvider(provider: SyncProvider) {
        config.syncProvider = provider.id
        config.save()
    }

    private fun dbHash(): String? {
        db.checkpoint()
        val f = db.databaseFile()
        if (!f.exists()) return null
        val md5 = MessageDigest.getInstance("MD5")
        f.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                md5.update(buffer, 0, n)
            }
        }
        return bytesToHex(md5.digest())
    }

    private fun bytesToHex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append(String.format("%02x", x))
        return sb.toString()
    }

    private fun createSyncZip(fingerprint: String, baseRev: String?, vaultId: String, provider: SyncProvider): ByteArray {
        db.checkpoint()
        val fileHash = dbHash()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            zos.putNextEntry(ZipEntry("kinolog.db"))
            zos.write(db.databaseFile().readBytes())
            zos.closeEntry()

            for (img in covers.coversDirectory().listFiles() ?: emptyArray<File>()) {
                if (img.name.endsWith(".jpg")) {
                    zos.putNextEntry(ZipEntry("covers/${img.name}"))
                    zos.write(img.readBytes())
                    zos.closeEntry()
                }
            }

            val hlcState = File(context.filesDir, "hlc_state.json")
            if (hlcState.exists()) {
                zos.putNextEntry(ZipEntry("hlc_state.json"))
                zos.write(hlcState.readBytes())
                zos.closeEntry()
            }

            val metadata = JsonObject()
            metadata.addProperty("timestamp", System.currentTimeMillis() / 1000.0)
            metadata.addProperty("device_time", db.nowIso())
            metadata.addProperty("db_hash", fileHash ?: "")

            val info = JsonObject()
            info.addProperty("vault_id", vaultId)
            info.addProperty("sync_type", provider.id)
            info.addProperty("device_id", hlc.getDeviceId())
            info.addProperty("last_modified_time", db.nowIso())
            info.addProperty("last_modified_device", Build.MODEL ?: "android")
            info.addProperty("last_modified_by_user", accountLabel(provider) ?: "")
            if (baseRev != null) info.addProperty("revision", baseRev)
            info.addProperty("checksum", fingerprint)
            info.addProperty("db_hash", fileHash ?: "")
            metadata.add("sync_info", info)

            zos.putNextEntry(ZipEntry("metadata.json"))
            zos.write(gson.toJson(metadata).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return out.toByteArray()
    }

    private fun unzip(zipBytes: ByteArray): LinkedHashMap<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                entries[entry.name] = zin.readBytes()
                zin.closeEntry()
                entry = zin.nextEntry
            }
        }
        return entries
    }

    private fun parseSyncInfo(entries: Map<String, ByteArray>): RemoteSyncInfo {
        val bytes = entries["metadata.json"] ?: return RemoteSyncInfo(null, null)
        return try {
            val obj = JsonParser.parseString(String(bytes, Charsets.UTF_8)).getAsJsonObject()
            val info = obj.getAsJsonObject("sync_info")
            RemoteSyncInfo(
                vaultId = if (info != null && info.has("vault_id")) info.get("vault_id").asString else null,
                checksum = if (info != null && info.has("checksum")) info.get("checksum").asString else null
            )
        } catch (_: Exception) {
            RemoteSyncInfo(null, null)
        }
    }

    private fun readRemoteTitles(dbFile: File): List<Title> {
        val titles = ArrayList<Title>()
        val conn = android.database.sqlite.SQLiteDatabase.openDatabase(
            dbFile.absolutePath, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY
        )
        try {
            conn.rawQuery(
                "SELECT id, tmdb_id, imdb_id, title, original_title, media_type, poster_path, backdrop_path, " +
                "local_poster_path, local_backdrop_path, overview, release_date, vote_average, current_status, " +
                "current_season, current_episode, total_seasons, total_episodes, notes, personal_rating, " +
                "hlc_time, hlc_counter, device_id, deleted_at, created_at, updated_at FROM titles",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    titles.add(
                        Title(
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
                            voteAverage = if (c.isNull(12)) null else c.getDouble(12),
                            currentStatus = c.getString(13) ?: "watching",
                            currentSeason = c.getInt(14),
                            currentEpisode = c.getInt(15),
                            totalSeasons = c.getInt(16),
                            totalEpisodes = c.getInt(17),
                            notes = c.getString(18),
                            personalRating = if (c.isNull(19)) null else c.getDouble(19),
                            hlcTime = c.getLong(20),
                            hlcCounter = c.getLong(21),
                            deviceId = c.getString(22) ?: "",
                            deletedAt = c.getString(23),
                            createdAt = c.getString(24),
                            updatedAt = c.getString(25)
                        )
                    )
                }
            }
        } finally {
            conn.close()
        }
        return titles
    }

    private fun mergeEntries(entries: Map<String, ByteArray>): MergeOutcome {
        val dbBytes = entries["kinolog.db"] ?: return MergeOutcome(0, 0, 0, "")

        val hlcBytes = entries["hlc_state.json"]
        if (hlcBytes != null) {
            try {
                val remoteHlc = JsonParser.parseString(String(hlcBytes, Charsets.UTF_8)).getAsJsonObject()
                hlc.updateFrom(
                    if (remoteHlc.has("last_hlc_time")) remoteHlc.get("last_hlc_time").asLong else 0L,
                    if (remoteHlc.has("last_counter")) remoteHlc.get("last_counter").asLong else 0L
                )
            } catch (_: Exception) { }
        }

        val remoteDbFile = File(context.cacheDir, "remote.db")
        remoteDbFile.writeBytes(dbBytes)

        var inserted = 0
        var updated = 0
        var deleted = 0
        var remoteFingerprint = ""

        try {
            val remoteTitles = readRemoteTitles(remoteDbFile)
            remoteFingerprint = ContentHash.of(remoteTitles.filter { it.tmdbId != 0L })

            for (r in remoteTitles) {
                if (r.tmdbId == 0L) continue
                val remoteH = Hlc(r.hlcTime, r.hlcCounter, r.deviceId)
                val local = db.getTitleAny(r.tmdbId)

                if (r.deletedAt != null) {
                    if (local != null) {
                        val localH = Hlc(local.hlcTime, local.hlcCounter, local.deviceId)
                        val cmp = HlcClock.compare(remoteH, localH)
                        val shouldApply = if (local.deletedAt == null) cmp >= 0 else cmp > 0
                        if (shouldApply) {
                            db.applyRemoteTitle(r)
                            hlc.updateFrom(remoteH.time, remoteH.counter)
                            if (local.deletedAt == null) deleted++
                        }
                    }
                    continue
                }

                if (local == null) {
                    db.applyRemoteTitle(r)
                    hlc.updateFrom(r.hlcTime, r.hlcCounter)
                    inserted++
                    continue
                }

                val localH = Hlc(local.hlcTime, local.hlcCounter, local.deviceId)
                if (HlcClock.compare(remoteH, localH) > 0) {
                    db.applyRemoteTitle(r)
                    hlc.updateFrom(remoteH.time, remoteH.counter)
                    updated++
                }
            }

            for ((name, bytes) in entries) {
                if (name.startsWith("covers/") && name.endsWith(".jpg")) {
                    val target = File(covers.coversDirectory(), File(name).name)
                    if (!target.exists()) target.writeBytes(bytes)
                }
            }
        } finally {
            remoteDbFile.delete()
        }

        return MergeOutcome(inserted, updated, deleted, remoteFingerprint)
    }

    private fun mergeMessage(m: MergeOutcome, base: String): String {
        if (m.inserted == 0 && m.updated == 0 && m.deleted == 0) return base
        val parts = ArrayList<String>()
        if (m.inserted > 0) parts.add("Добавлено: ${m.inserted}")
        if (m.updated > 0) parts.add("Обновлено: ${m.updated}")
        if (m.deleted > 0) parts.add("Удалено: ${m.deleted}")
        return parts.joinToString(", ")
    }

    private fun remember(provider: SyncProvider, prev: ProviderSyncState, vaultId: String, remoteId: String?, meta: RemoteMeta, fingerprint: String) {
        db.saveProviderState(
            prev.copy(
                provider = provider.id,
                vaultId = vaultId,
                remoteId = remoteId ?: prev.remoteId,
                remoteRev = meta.rev ?: prev.remoteRev,
                remoteHash = meta.contentHash ?: prev.remoteHash,
                remoteModified = meta.serverModified ?: prev.remoteModified,
                localFingerprint = fingerprint,
                lastSyncTime = db.nowIso(),
                accountName = accountLabel(provider) ?: prev.accountName
            )
        )
    }

    private fun performSync(type: String, provider: SyncProvider, backend: SyncBackend, forceUpload: Boolean): SyncResult {
        val state = db.getProviderState(provider.id)
        val localFp = db.contentFingerprint()
        val localDirty = state.localFingerprint == null || state.localFingerprint != localFp
        val cloudVaultId = state.remoteId ?: state.vaultId

        if (forceUpload) {
            val zip = createSyncZip(localFp, state.remoteRev, cloudVaultId, provider)
            val meta = backend.upload(zip, null)
            remember(provider, state, cloudVaultId, cloudVaultId, meta, localFp)
            val msg = "Локальные данные загружены в облако (перезапись)"
            db.logSync(type, "uploaded", msg, localFp, meta.contentHash)
            return SyncResult("uploaded", msg)
        }

        val remoteMeta = backend.getRemoteMeta()
        if (remoteMeta == null) {
            val zip = createSyncZip(localFp, state.remoteRev, cloudVaultId, provider)
            val meta = backend.upload(zip, null)
            remember(provider, state, cloudVaultId, cloudVaultId, meta, localFp)
            val msg = "Данные загружены в облако"
            db.logSync(type, "uploaded", msg, localFp, meta.contentHash)
            return SyncResult("uploaded", msg)
        }

        val remoteChanged = state.remoteRev == null || state.remoteRev != remoteMeta.rev

        if (!remoteChanged && !localDirty) {
            remember(provider, state, cloudVaultId, state.remoteId, remoteMeta, localFp)
            val msg = "Данные актуальны"
            db.logSync(type, "up_to_date", msg, localFp, remoteMeta.contentHash)
            return SyncResult("up_to_date", msg)
        }

        if (!remoteChanged && localDirty) {
            val zip = createSyncZip(localFp, remoteMeta.rev, cloudVaultId, provider)
            val meta = backend.upload(zip, remoteMeta.rev)
            remember(provider, state, cloudVaultId, cloudVaultId, meta, localFp)
            val msg = "Изменения загружены в облако"
            db.logSync(type, "uploaded", msg, localFp, meta.contentHash)
            return SyncResult("uploaded", msg)
        }

        val zipBytes = backend.download() ?: run {
            val zip = createSyncZip(localFp, state.remoteRev, cloudVaultId, provider)
            val meta = backend.upload(zip, null)
            remember(provider, state, cloudVaultId, cloudVaultId, meta, localFp)
            val msg = "Данные загружены в облако"
            db.logSync(type, "uploaded", msg, localFp, meta.contentHash)
            return SyncResult("uploaded", msg)
        }
        val entries = unzip(zipBytes)
        val info = parseSyncInfo(entries)

        if (state.remoteId != null && info.vaultId != null && state.remoteId != info.vaultId) {
            val msg = "Облачная копия принадлежит другому хранилищу (REMOTE ID NOT MATCHING)"
            db.logSync(type, "conflict", msg, localFp, remoteMeta.contentHash)
            return SyncResult("conflict", msg)
        }

        val merge = mergeEntries(entries)
        val mergedFp = db.contentFingerprint()
        val remoteFp = info.checksum ?: merge.remoteFingerprint
        val needUpload = localDirty || remoteFp.isEmpty() || remoteFp != mergedFp
        val vaultId = info.vaultId ?: cloudVaultId

        val finalMeta = if (needUpload) {
            val zip = createSyncZip(mergedFp, remoteMeta.rev, vaultId, provider)
            backend.upload(zip, remoteMeta.rev)
        } else {
            remoteMeta
        }

        remember(provider, state, vaultId, vaultId, finalMeta, mergedFp)

        val base = if (needUpload) "Данные синхронизированы" else "Данные обновлены из облака"
        val msg = mergeMessage(merge, base)
        db.logSync(type, "synced", msg, mergedFp, finalMeta.contentHash)
        return SyncResult(if (needUpload) "synced" else "downloaded", msg)
    }

    @Synchronized
    private fun runSync(type: String, forceUpload: Boolean, provider: SyncProvider = activeProvider()): SyncResult {
        val backend = backendFor(provider) ?: return SyncResult("none", "Этот способ синхронизации пока недоступен на Android")
        if (!backend.isConnected()) {
            db.logSync(type, "skipped", "${provider.title} не подключён", null, null)
            return SyncResult("none", "${provider.title} не подключён")
        }
        var attempt = 0
        while (true) {
            try {
                return performSync(type, provider, backend, forceUpload)
            } catch (_: CloudConflictException) {
                attempt++
                if (attempt >= 2) {
                    val msg = "Облачная копия изменилась во время синхронизации. Повторите позже."
                    db.logSync(type, "conflict", msg, null, null)
                    return SyncResult("conflict", msg)
                }
            } catch (e: Exception) {
                db.logSync(type, "error", e.message, null, null)
                return SyncResult("error", "Ошибка синхронизации: ${e.message}")
            }
        }
    }

    fun syncNow(type: String): SyncResult = runSync(type, forceUpload = false)
    fun syncOnStartup(): SyncResult = syncNow("startup")
    fun forceSync(): SyncResult = syncNow("manual")
    fun forceUpload(): SyncResult = runSync("manual_overwrite", forceUpload = true)

    fun forceSync(provider: SyncProvider): SyncResult = runSync("manual", forceUpload = false, provider = provider)
    fun forceUpload(provider: SyncProvider): SyncResult = runSync("manual_overwrite", forceUpload = true, provider = provider)

    fun deleteCloudCopy(provider: SyncProvider = activeProvider()): Boolean {
        val backend = backendFor(provider) ?: return false
        return try {
            val ok = backend.deleteRemote()
            if (ok) {
                val state = db.getProviderState(provider.id)
                db.saveProviderState(
                    state.copy(remoteId = null, remoteRev = null, remoteHash = null, remoteModified = null)
                )
            }
            ok
        } catch (_: Exception) {
            false
        }
    }

    fun disconnect(provider: SyncProvider) {
        when (provider) {
            SyncProvider.DROPBOX -> db.deleteDropboxTokens()
            SyncProvider.WEBDAV -> {
                config.webdavPassword = ""
                config.save()
            }
            SyncProvider.FOLDER -> {
                // keep folderUri? no, disconnect means forget.
                config.folderUri = ""
                config.save()
            }
            SyncProvider.WIFI -> {}
        }
    }
}
