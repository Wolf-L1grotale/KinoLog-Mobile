package com.kinolog.app.sync

data class RemoteMeta(
    val rev: String? = null,
    val contentHash: String? = null,
    val serverModified: String? = null,
    val size: Long? = null
)

class CloudConflictException(message: String = "Cloud copy changed during sync") : Exception(message)

interface SyncBackend {
    val providerId: String
    fun isConfigured(): Boolean
    fun isConnected(): Boolean
    /** Human label for the connected account/location (email, URL, folder name). */
    fun accountLabel(): String?

    /** Returns null when the remote sync file does not exist. */
    fun getRemoteMeta(): RemoteMeta?

    /** Returns null when the remote sync file does not exist. */
    fun download(): ByteArray?

    /**
     * Upload zip bytes. When [baseRev] is non-null the upload must be conditional
     * (compare-and-swap) and throw [CloudConflictException] on mismatch.
     */
    fun upload(zipBytes: ByteArray, baseRev: String?): RemoteMeta

    /** Delete the remote sync file. Returns true if gone / already absent. */
    fun deleteRemote(): Boolean
}
