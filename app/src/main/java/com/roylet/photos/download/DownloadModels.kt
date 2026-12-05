package com.roylet.photos.download

import com.roylet.photos.domain.source.AssetRef
import com.roylet.photos.domain.timeline.TimelineAsset
import com.roylet.photos.domain.timeline.TimelineRepository
import kotlinx.serialization.Serializable
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream

/*
 * "Download to device" (docs/SOURCES.md §12): Immich items copied into the phone's MediaStore as
 * real gallery files, then recorded as the Immich asset's phone copy so the merged timeline shows
 * them as on both sides and backup never sends them back.
 */

/** Which bytes to fetch for an item Immich has edited (`asset.isEdited`). */
@Serializable
enum class DownloadVersion { ORIGINAL, EDITED }

/** Settings → "Prefer original/edited". */
enum class EditedPreference(val label: String) { ASK("Ask"), ORIGINAL("Original"), EDITED("Edited") }

/** Settings → "Download location". MediaStore only takes photos under DCIM/ or Pictures/, videos under DCIM/ or Movies/. */
@Serializable
enum class DownloadLocation(val label: String, val photos: String, val videos: String) {
    PICTURES("Pictures/Photos", "Pictures/Photos/", "Movies/Photos/"),
    DCIM_IMMICH("DCIM/Immich", "DCIM/Immich/", "DCIM/Immich/"),
    ;

    fun pathFor(isVideo: Boolean) = if (isVideo) videos else photos

    /** The folder named in "Downloaded 12 items to …": the photos' unless every item was a video. */
    fun folderLabel(photoCount: Int, videoCount: Int) = if (photoCount == 0 && videoCount > 0) videos.trimEnd('/') else photos.trimEnd('/')
}

/** One request: the Immich assets to fetch, in order, and how far it got (persisted, so a retry resumes). */
@Serializable
data class DownloadJob(
    val id: String,
    val assetIds: List<String>,
    val version: DownloadVersion = DownloadVersion.ORIGINAL,
    val location: DownloadLocation = DownloadLocation.PICTURES,
    /** Immich id → MediaStore id of its phone copy (downloaded now, or found already there). */
    val done: Map<String, Long> = emptyMap(),
    /** Immich ids that were already on the phone (a subset of [done]'s keys). */
    val skipped: Set<String> = emptySet(),
    /** Immich id → why it failed for good (404, unreadable, checksum). */
    val failed: Map<String, String> = emptyMap(),
    val photos: Int = 0,
    val videos: Int = 0,
    /** BUCKET_ID of the folder the first new file landed in (the snackbar's VIEW). */
    val bucketId: Long? = null,
) {
    val remaining: List<String> get() = assetIds.filter { it !in done && it !in failed }
    val downloaded: Int get() = done.size - skipped.size
}

/** What the engine needs to know about an Immich asset before fetching it. */
data class RemoteAsset(
    val id: String,
    val fileName: String,
    val mimeType: String?,
    val isVideo: Boolean,
    val isEdited: Boolean,
    /** EXIF DateTimeOriginal, else fileCreatedAt (UTC millis). */
    val takenAt: Long?,
    val modifiedAt: Long?,
    val size: Long?,
    /** Immich's SHA-1 of the original, hex. */
    val sha1: String?,
)

/** An open download. [length] is the Content-Length, or -1 when the server sent none. */
class RemoteFile(val length: Long, val contentType: String?, val stream: InputStream) : Closeable {
    override fun close() = stream.close()
}

/** The Immich calls a download makes; [ImmichDownloadRemote] in the app, MockWebServer in tests. */
interface DownloadRemote {
    suspend fun asset(id: String): RemoteAsset
    /** `GET /assets/{id}/original` ([edited]: `?edited=true`). The caller closes it. */
    suspend fun open(id: String, edited: Boolean): RemoteFile
}

/** A new MediaStore item, inserted pending. */
data class NewDownload(
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    /** e.g. `Pictures/Photos/`. */
    val relativePath: String,
    /** DATE_TAKEN (UTC millis). */
    val dateTakenMs: Long?,
    /** DATE_MODIFIED (UTC millis; MediaStore stores seconds). */
    val dateModifiedMs: Long?,
)

/** MediaStore writes for downloads, behind an interface so the engine is tested with a fake. */
interface DownloadSink {
    /** Bytes free on the volume new items go to. */
    fun freeBytes(): Long
    /**
     * Inserts an IS_PENDING item and returns its `_ID`. MediaStore renames on a clash
     * ("IMG_1 (1).jpg"). Throws IllegalArgumentException when the folder isn't allowed for the type.
     */
    fun insertPending(item: NewDownload): Long
    fun openOutput(id: Long, isVideo: Boolean): OutputStream
    /** The file's size as written, read back from the item. */
    fun sizeOf(id: Long, isVideo: Boolean): Long
    /** IS_PENDING = 0: the item appears in every gallery. */
    fun publish(id: Long, isVideo: Boolean)
    /** Removes a pending item (a failed download). */
    fun delete(id: Long, isVideo: Boolean)
}

/** The phone side: what's already here, and recording a new copy. */
interface DownloadIndex {
    /** The phone item that is already [remoteId]'s copy (a confirmed match, or the same SHA-1), or null. */
    suspend fun localCopyOf(remoteId: String, sha1: String?): Long?
    /**
     * The new item [localId] is [remoteId]'s copy, hashed [sha1]: index it, store the hash and a
     * confirmed `immich_match` row, so the merged timeline shows it as on both sides and backup
     * skips it. Returns the item's BUCKET_ID when known.
     */
    suspend fun register(localId: Long, isVideo: Boolean, sha1: String, remoteId: String): Long?
}

/** "Downloading 3 of 12". */
data class DownloadProgress(val current: Int, val total: Int, val name: String?, val bytes: Long, val length: Long) {
    val fraction: Float get() = if (length > 0) (bytes.toFloat() / length).coerceIn(0f, 1f) else 0f
    val overall: Float get() = ((current - 1 + fraction) / total.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/** How a run ended. */
sealed interface DownloadRun {
    data class Done(val job: DownloadJob) : DownloadRun
    /** Cancelled or stopped by WorkManager; what's done is kept and the next run resumes. */
    data object Stopped : DownloadRun
    /** A transient failure outlasted the in-run retries: WorkManager tries again later. */
    data class Retry(val message: String) : DownloadRun
    data class NoSpace(val needed: Long, val free: Long) : DownloadRun
    data class AuthFailed(val message: String) : DownloadRun
}

/** Whether "Download to device" applies to an item, for the viewer and the selection bar. */
enum class DownloadAvailability { Available, AlreadyOnDevice }

object Downloads {
    const val ALREADY_HERE = "Already on this device"

    /** Phone copies don't need downloading: local-only items and merged (Both) ones. */
    fun availability(asset: TimelineAsset?, id: String = asset?.id.orEmpty()): DownloadAvailability {
        val local = asset?.localRef != null || AssetRef.isLocal(id)
        return if (local) DownloadAvailability.AlreadyOnDevice else DownloadAvailability.Available
    }

    /** The Immich id behind [id] (its remote copy for merged items), when it's not on the phone yet. */
    fun remoteIdToFetch(asset: TimelineAsset?, id: String): String? {
        if (availability(asset, id) != DownloadAvailability.Available) return null
        return asset?.remoteRef?.key ?: AssetRef.immichIdOrNull(id)
    }

    /** [ids] (from a selection in [timeline]) that still need downloading, as Immich ids. */
    fun toFetch(ids: List<String>, timeline: TimelineRepository?): List<String> {
        val loaded = HashMap<String, TimelineAsset>()
        timeline?.snapshot?.value?.loaded?.values?.forEach { list -> list.forEach { if (it.id in ids) loaded[it.id] = it } }
        return ids.mapNotNull { remoteIdToFetch(loaded[it], it) }.distinct()
    }
}
