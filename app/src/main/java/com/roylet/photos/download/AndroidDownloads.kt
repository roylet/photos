package com.roylet.photos.download

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import com.roylet.photos.immich.ImmichApi
import com.roylet.photos.immich.ImmichException
import com.roylet.photos.immich.TimeBucketAssetsDto
import com.roylet.photos.immich.asset
import com.roylet.photos.immich.await
import com.roylet.photos.local.MatchDao
import com.roylet.photos.local.MatchEntity
import com.roylet.photos.local.MediaDao
import com.roylet.photos.local.MediaIndexer
import com.roylet.photos.local.mediaUri
import com.roylet.photos.merge.Checksums
import java.io.IOException
import java.io.OutputStream
import java.net.URLEncoder

/** Downloads through [api]: `GET /assets/{id}` and the streaming `/original`, on the app's shared client (LAN/public routing, key guard). */
class ImmichDownloadRemote(private val api: ImmichApi) : DownloadRemote {
    override suspend fun asset(id: String): RemoteAsset {
        val a = api.asset(seg(id))
        return RemoteAsset(
            id = a.id,
            fileName = a.originalFileName.ifBlank { a.id + if (a.type == "VIDEO") ".mp4" else ".jpg" },
            mimeType = a.originalMimeType,
            isVideo = a.type == "VIDEO",
            isEdited = a.isEdited,
            takenAt = (a.exifInfo?.dateTimeOriginal ?: a.fileCreatedAt)?.let(TimeBucketAssetsDto::parseInstantMillis),
            modifiedAt = a.fileModifiedAt?.let(TimeBucketAssetsDto::parseInstantMillis),
            size = a.exifInfo?.fileSizeInByte?.takeIf { it > 0 },
            sha1 = a.checksum?.let(Checksums::base64ToHex),
        )
    }

    override suspend fun open(id: String, edited: Boolean): RemoteFile {
        val path = "/assets/${seg(id)}/original" + if (edited) "?edited=true" else ""
        val res = api.client().newCall(api.get(path)).await()
        if (!res.isSuccessful) {
            val body = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
            res.close()
            throw ImmichApi.httpError(res.code, body)
        }
        val body = res.body ?: run { res.close(); throw IOException("Empty response") }
        return RemoteFile(body.contentLength(), res.header("Content-Type"), body.byteStream())
    }

    private fun seg(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/**
 * [DownloadSink] over the ContentResolver. Inserting into the app's own MediaStore items needs no
 * permission on Android 10+ (and works with partial media access: the app always sees what it
 * created); RELATIVE_PATH and IS_PENDING exist from Android 10.
 */
class AndroidDownloadSink(private val context: Context) : DownloadSink {
    private val resolver = context.contentResolver

    private fun collection(isVideo: Boolean): Uri =
        if (isVideo) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun freeBytes(): Long = runCatching {
        @Suppress("DEPRECATION") // Only for the free-space figure of the primary volume.
        StatFs(Environment.getExternalStorageDirectory().path).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    override fun insertPending(item: NewDownload): Long {
        val uri = resolver.insert(collection(item.isVideo), contentValues(item)) ?: throw IOException("Android didn't create the file")
        return ContentUris.parseId(uri)
    }

    override fun openOutput(id: Long, isVideo: Boolean): OutputStream =
        resolver.openOutputStream(mediaUri(id, isVideo), "w") ?: throw IOException("Couldn't open the new file")

    override fun sizeOf(id: Long, isVideo: Boolean): Long =
        resolver.openFileDescriptor(mediaUri(id, isVideo), "r")?.use { it.statSize } ?: -1

    override fun publish(id: Long, isVideo: Boolean) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (resolver.update(mediaUri(id, isVideo), values, null, null) <= 0) throw IOException("Android didn't publish the file")
    }

    override fun delete(id: Long, isVideo: Boolean) {
        resolver.delete(mediaUri(id, isVideo), null, null)
    }

    companion object {
        /** What a download is inserted with: name, mime, folder, dates, and IS_PENDING until it's complete. */
        fun contentValues(item: NewDownload) = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, item.relativePath)
            item.dateTakenMs?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            item.dateModifiedMs?.let { put(MediaStore.MediaColumns.DATE_MODIFIED, it / 1000) }
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    }
}

/**
 * The phone index side of downloads: "already here" from the match cache or a SHA-1, and the new
 * copy recorded straight away (index row, SHA-1, confirmed `immich_match`), the same way a backup
 * upload records its result.
 */
class IndexDownloadRegistry(
    private val dao: MediaDao,
    private val matches: MatchDao,
    private val indexer: MediaIndexer,
    private val now: () -> Long = System::currentTimeMillis,
) : DownloadIndex {
    override suspend fun localCopyOf(remoteId: String, sha1: String?): Long? {
        for (row in matches.byRemoteIds(listOf(remoteId))) {
            if (row.remoteId == null || row.tentative) continue
            val e = dao.byId(row.localId) ?: continue
            if (!e.trashed && e.generation == row.generation) return e.id
        }
        return sha1?.let { dao.liveBySha1(it.lowercase()) }
    }

    override suspend fun register(localId: Long, isVideo: Boolean, sha1: String, remoteId: String): Long? {
        val e = indexer.indexOne(localId) ?: run { indexer.sync(); dao.byId(localId) } ?: return null
        dao.setSha1(localId, sha1.lowercase(), e.generation)
        matches.upsert(listOf(MatchEntity(localId, e.generation, remoteId, tentative = false, checkedAt = now())))
        return e.bucketId
    }
}
