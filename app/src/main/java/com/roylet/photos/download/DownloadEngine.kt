package com.roylet.photos.download

import android.util.Log
import com.roylet.photos.backup.BackupEngine
import com.roylet.photos.backup.FailureKind
import com.roylet.photos.immich.ImmichApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest

/** The download didn't arrive whole (short, long, or not the bytes Immich hashed). */
class DownloadIntegrityException(message: String) : IOException(message)

/**
 * The download loop, free of WorkManager so it can be tested. For each asset of a [DownloadJob]
 * not done yet:
 *
 * 1. `GET /assets/{id}`; skip it when the phone already has it (a confirmed match, or the same SHA-1);
 * 2. check free space against its size (and the Content-Length);
 * 3. insert a pending MediaStore item in the job's folder with the original name and mime,
 *    DATE_TAKEN and DATE_MODIFIED; stream `/original` into it while hashing (a byte copy: the
 *    file's own EXIF is untouched);
 * 4. verify the size against Content-Length and what MediaStore holds (and, for originals, the
 *    SHA-1 against Immich's checksum); any failure deletes the pending item;
 * 5. publish (IS_PENDING = 0) and register the copy (index row, SHA-1, confirmed `immich_match`);
 * 6. checkpoint, so a stopped or retried run resumes with the next item.
 *
 * Transient errors are retried in place with backoff ([retries] times), then the run ends with
 * [DownloadRun.Retry]; 401/403 end it with [DownloadRun.AuthFailed]; other per-item failures (404,
 * a folder MediaStore refuses) are recorded and skipped.
 */
class DownloadEngine(
    private val remote: () -> DownloadRemote?,
    private val sink: DownloadSink,
    private val index: DownloadIndex,
    private val retries: Int = 3,
    private val backoffMs: (attempt: Int) -> Long = { 2_000L shl it },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** Kept free on the volume after each file. */
    private val reserveBytes: Long = 64L * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis,
    /** After new copies were registered (throttled): refresh the matcher and the timelines. */
    private val onRegistered: suspend (List<Long>) -> Unit = {},
    private val registerEveryMs: Long = 1_500,
) {
    suspend fun run(
        start: DownloadJob,
        shouldStop: () -> Boolean = { false },
        onCheckpoint: (DownloadJob) -> Unit = {},
        onProgress: (DownloadProgress) -> Unit = {},
    ): DownloadRun {
        val remote = remote() ?: return DownloadRun.Retry("Not connected to Immich")
        var job = start
        val total = job.assetIds.size
        val fresh = ArrayList<Long>()
        var lastFlush = now()
        suspend fun flush(force: Boolean) {
            if (fresh.isEmpty() || (!force && now() - lastFlush < registerEveryMs)) return
            val ids = fresh.toList(); fresh.clear(); lastFlush = now()
            runCatching { onRegistered(ids) }.onFailure { Log.w(TAG, "onRegistered failed", it) }
        }
        fun commit(next: DownloadJob) { job = next; onCheckpoint(next) }

        if (sink.freeBytes() < reserveBytes) return DownloadRun.NoSpace(reserveBytes, sink.freeBytes())
        try {
            for ((i, id) in job.assetIds.withIndex()) {
                if (id in job.done || id in job.failed) continue
                if (shouldStop()) return DownloadRun.Stopped
                var attempt = 0
                while (true) {
                    val outcome = try {
                        one(remote, job, id, i + 1, total, shouldStop, onProgress)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Outcome.Error(e)
                    }
                    when (outcome) {
                        is Outcome.Stopped -> return DownloadRun.Stopped
                        is Outcome.NoSpace -> return DownloadRun.NoSpace(outcome.needed, outcome.free)
                        is Outcome.AlreadyHere -> commit(job.copy(done = job.done + (id to outcome.localId), skipped = job.skipped + id))
                        is Outcome.Saved -> {
                            fresh += outcome.localId
                            commit(
                                job.copy(
                                    done = job.done + (id to outcome.localId),
                                    photos = job.photos + if (outcome.isVideo) 0 else 1,
                                    videos = job.videos + if (outcome.isVideo) 1 else 0,
                                    bucketId = job.bucketId ?: outcome.bucketId,
                                ),
                            )
                            flush(force = false)
                        }
                        is Outcome.Error -> {
                            val e = outcome.e
                            val kind = if (e is DownloadIntegrityException) FailureKind.Transient else BackupEngine.classify(e)
                            when (kind) {
                                FailureKind.Auth -> return DownloadRun.AuthFailed(ImmichApi.describe(e))
                                FailureKind.Permanent -> commit(job.copy(failed = job.failed + (id to ImmichApi.describe(e))))
                                FailureKind.Transient -> {
                                    if (attempt < retries) {
                                        Log.w(TAG, "Retrying $id after: ${ImmichApi.describe(e)}")
                                        sleep(backoffMs(attempt))
                                        attempt++
                                        if (shouldStop()) return DownloadRun.Stopped
                                        continue
                                    }
                                    // The bytes keep coming out wrong: this item, not the network.
                                    if (e is DownloadIntegrityException) commit(job.copy(failed = job.failed + (id to (e.message ?: "Corrupt download"))))
                                    else return DownloadRun.Retry(ImmichApi.describe(e))
                                }
                            }
                        }
                    }
                    break
                }
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) { flush(force = true) }
        }
        return DownloadRun.Done(job)
    }

    private sealed interface Outcome {
        data object Stopped : Outcome
        data class NoSpace(val needed: Long, val free: Long) : Outcome
        data class AlreadyHere(val localId: Long) : Outcome
        data class Saved(val localId: Long, val isVideo: Boolean, val bucketId: Long?) : Outcome
        data class Error(val e: Exception) : Outcome
    }

    private suspend fun one(
        remote: DownloadRemote,
        job: DownloadJob,
        id: String,
        current: Int,
        total: Int,
        shouldStop: () -> Boolean,
        onProgress: (DownloadProgress) -> Unit,
    ): Outcome {
        val asset = remote.asset(id)
        index.localCopyOf(id, asset.sha1)?.let { return Outcome.AlreadyHere(it) }
        val edited = job.version == DownloadVersion.EDITED && asset.isEdited
        asset.size?.let { size -> if (!edited && sink.freeBytes() < size + reserveBytes) return Outcome.NoSpace(size + reserveBytes, sink.freeBytes()) }
        onProgress(DownloadProgress(current, total, asset.fileName, 0, asset.size ?: -1))

        return withContext(Dispatchers.IO) {
            remote.open(id, edited).use { file ->
                if (file.length >= 0 && sink.freeBytes() < file.length + reserveBytes) {
                    return@withContext Outcome.NoSpace(file.length + reserveBytes, sink.freeBytes())
                }
                val mime = mimeFor(asset, edited, file.contentType)
                val item = NewDownload(
                    displayName = nameFor(asset.fileName, mime, asset.isVideo),
                    mimeType = mime,
                    isVideo = asset.isVideo,
                    relativePath = job.location.pathFor(asset.isVideo),
                    dateTakenMs = asset.takenAt,
                    dateModifiedMs = asset.modifiedAt ?: asset.takenAt,
                )
                val newId = try {
                    sink.insertPending(item)
                } catch (e: IllegalArgumentException) {
                    // A folder MediaStore won't take for this type (e.g. an odd mime): the default one.
                    sink.insertPending(item.copy(relativePath = DownloadLocation.PICTURES.pathFor(asset.isVideo)))
                }
                var published = false
                try {
                    val digest = MessageDigest.getInstance("SHA-1")
                    var written = 0L
                    var lastReport = 0L
                    sink.openOutput(newId, asset.isVideo).use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            if (shouldStop()) return@withContext Outcome.Stopped
                            val n = file.stream.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            digest.update(buf, 0, n)
                            written += n
                            if (file.length in 1 until written) throw DownloadIntegrityException("More bytes than Immich announced")
                            if (written - lastReport >= 512 * 1024) {
                                lastReport = written
                                onProgress(DownloadProgress(current, total, asset.fileName, written, file.length))
                            }
                        }
                    }
                    if (file.length >= 0 && written != file.length) throw DownloadIntegrityException("Download ended early ($written of ${file.length} bytes)")
                    val stored = sink.sizeOf(newId, asset.isVideo)
                    if (stored != written) throw DownloadIntegrityException("The phone stored $stored of $written bytes")
                    val sha = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!edited && asset.sha1 != null && !sha.equals(asset.sha1, ignoreCase = true)) {
                        throw DownloadIntegrityException("The download didn't match Immich's checksum")
                    }
                    onProgress(DownloadProgress(current, total, asset.fileName, written, written))
                    sink.publish(newId, asset.isVideo)
                    published = true
                    val bucket = try {
                        index.register(newId, asset.isVideo, sha, id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The file is saved; the hashing job and the matcher find the pair later.
                        Log.w(TAG, "Couldn't register $newId as $id", e)
                        null
                    }
                    Outcome.Saved(newId, asset.isVideo, bucket)
                } finally {
                    if (!published) runCatching { sink.delete(newId, asset.isVideo) }.onFailure { Log.w(TAG, "Couldn't remove pending $newId", it) }
                }
            }
        }
    }

    companion object {
        private const val TAG = "DownloadEngine"

        private val EXT = mapOf(
            "image/jpeg" to "jpg", "image/png" to "png", "image/webp" to "webp", "image/heic" to "heic", "image/heif" to "heif",
            "image/gif" to "gif", "image/avif" to "avif", "video/mp4" to "mp4", "video/quicktime" to "mov", "video/webm" to "webm",
        )

        /** Immich's mime for the original; for an edited rendition, what the server says it sent. */
        fun mimeFor(asset: RemoteAsset, edited: Boolean, contentType: String?): String {
            val served = contentType?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.startsWith("image/") || it.startsWith("video/") }
            if (edited && served != null) return served
            return asset.mimeType?.takeIf { it.contains('/') } ?: served ?: guessMime(asset.fileName, asset.isVideo)
        }

        fun guessMime(name: String, isVideo: Boolean): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return EXT.entries.firstOrNull { it.value == ext || (ext == "jpeg" && it.value == "jpg") }?.key ?: if (isVideo) "video/mp4" else "image/jpeg"
        }

        /** The original file name; its extension follows [mime] when they disagree (an edited JPEG of a HEIC). */
        fun nameFor(fileName: String, mime: String, isVideo: Boolean): String {
            val base = fileName.substringAfterLast('/').ifBlank { if (isVideo) "video" else "photo" }
            val want = EXT[mime] ?: return base
            val ext = base.substringAfterLast('.', "").lowercase()
            if (ext == want || (want == "jpg" && ext == "jpeg")) return base
            val stem = if (base.contains('.')) base.substringBeforeLast('.') else base
            return "$stem.$want"
        }
    }
}
