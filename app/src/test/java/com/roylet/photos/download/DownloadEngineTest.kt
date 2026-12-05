package com.roylet.photos.download

import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.roylet.photos.backup.BackupEngine
import com.roylet.photos.backup.BackupRun
import com.roylet.photos.backup.BackupSelection
import com.roylet.photos.backup.ImmichBackupRemote
import com.roylet.photos.backup.LocalFile
import com.roylet.photos.domain.timeline.TimelineAsset
import com.roylet.photos.domain.source.AssetRef
import com.roylet.photos.immich.ImmichApi
import com.roylet.photos.local.FakeMediaStore
import com.roylet.photos.local.FakeMediaStore.Companion.photo
import com.roylet.photos.local.MatchEntity
import com.roylet.photos.local.MediaDatabase
import com.roylet.photos.local.MediaIndexer
import com.roylet.photos.local.MediaRow
import com.roylet.photos.local.PhotosDatabase
import com.roylet.photos.local.Sha1Hasher
import com.roylet.photos.merge.ImmichMatcher
import com.roylet.photos.merge.RemoteCandidate
import com.roylet.photos.merge.RemoteLookup
import com.roylet.photos.ui.permissions.MediaAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import java.util.Collections

/**
 * A MediaStore for downloads that records what's asked of it, in order. Publishing an item puts it
 * in [store] (the fake MediaStore the indexer reads), as Android would.
 */
class FakeDownloadSink(private val store: FakeMediaStore) : DownloadSink {
    val log = Collections.synchronizedList(ArrayList<String>())
    val inserted = ArrayList<NewDownload>()
    val pending = HashMap<Long, Boolean>()
    val files = HashMap<Long, ByteArrayOutputStream>()
    var nextId = 500L
    var free = 10L * 1024 * 1024 * 1024
    /** The stored file reads back this many bytes short (a truncated write). */
    var shortBy = 0
    /** Stops the download after this many bytes were written (simulates a cancel mid-file). */
    var onWrite: (Long) -> Unit = {}

    override fun freeBytes(): Long = free

    override fun insertPending(item: NewDownload): Long {
        val id = nextId++
        inserted += item
        pending[id] = true
        files[id] = ByteArrayOutputStream()
        log += "insert $id pending ${item.relativePath}${item.displayName}"
        return id
    }

    override fun openOutput(id: Long, isVideo: Boolean): OutputStream = object : OutputStream() {
        val out = files.getValue(id)
        override fun write(b: Int) { out.write(b); onWrite(out.size().toLong()) }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); onWrite(out.size().toLong()) }
    }

    override fun sizeOf(id: Long, isVideo: Boolean): Long = (files.getValue(id).size() - shortBy).toLong()

    override fun publish(id: Long, isVideo: Boolean) {
        pending[id] = false
        log += "publish $id"
        val item = inserted[(id - 500).toInt()]
        store.put(
            MediaRow(
                id = id, isVideo = isVideo, dateTaken = item.dateTakenMs, dateAdded = 1_800_000_000, dateModified = item.dateModifiedMs?.div(1000),
                mimeType = item.mimeType, displayName = item.displayName, sizeBytes = files.getValue(id).size().toLong(),
                bucketId = bucketOf(item.relativePath), bucketName = item.relativePath.trimEnd('/').substringAfterLast('/'), relativePath = item.relativePath,
            ),
        )
    }

    override fun delete(id: Long, isVideo: Boolean) { pending.remove(id); files.remove(id); log += "delete $id" }

    fun bytesOf(id: Long): ByteArray = files.getValue(id).toByteArray()

    companion object {
        fun bucketOf(path: String) = path.trimEnd('/').lowercase().hashCode().toLong()
    }
}

/**
 * The download engine against a MockWebServer Immich, the fake MediaStore sink and real Room
 * databases: insert values and the IS_PENDING lifecycle, size checks and clean-up, skip-if-here,
 * resume, original vs edited, the match cache, and backup leaving downloads alone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadEngineTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val index = MediaDatabase.inMemory(context)
    private val appDb = PhotosDatabase.inMemory(context)
    private val store = FakeMediaStore()
    private val indexer = MediaIndexer(index.media(), store, { MediaAccess.Partial }, CoroutineScope(Dispatchers.Unconfined), { ZoneId.of("UTC") })
    private val sink = FakeDownloadSink(store)
    private val registry = IndexDownloadRegistry(index.media(), index.matches(), indexer, now = { 42L })
    private val server = MockWebServer()
    private val api by lazy { ImmichApi(server.url("/").toString(), "key-1") }

    private class Asset(val id: String, val name: String, val mime: String, val bytes: ByteArray, val video: Boolean = false, val edited: Boolean = false) {
        val editedBytes = "edited rendition of $id".toByteArray()
        val sha get() = Sha1Hasher.sha1Hex(ByteArrayInputStream(bytes))
    }

    private val assets = LinkedHashMap<String, Asset>()
    /** Status codes to answer the next `/original` of an asset with (then 200). */
    private val failures = Collections.synchronizedMap(HashMap<String, ArrayDeque<Int>>())
    /** Assets whose `/original` cuts off after half the bytes. */
    private val truncate = Collections.synchronizedSet(HashSet<String>())
    private val originals = Collections.synchronizedList(ArrayList<RecordedRequest>())
    private val uploads = Collections.synchronizedList(ArrayList<RecordedRequest>())
    private val registered = ArrayList<Long>()

    private fun add(a: Asset) { assets[a.id] = a }

    private fun json(a: Asset) = """
        {"id":"${a.id}","type":"${if (a.video) "VIDEO" else "IMAGE"}","originalFileName":"${a.name}","originalMimeType":"${a.mime}",
         "checksum":"${Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-1").digest(a.bytes))}",
         "fileCreatedAt":"2026-07-14T09:30:00.000Z","fileModifiedAt":"2026-07-15T10:00:00.000Z","isEdited":${a.edited},
         "exifInfo":{"fileSizeInByte":${a.bytes.size},"dateTimeOriginal":"2026-07-14T09:29:58.000Z"}}
    """.trimIndent()

    private fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (request.method == "POST" && path == "/api/assets") { uploads += request; return MockResponse().setResponseCode(201).setBody("""{"id":"new","status":"created"}""") }
                if (path == "/api/assets/bulk-upload-check") return MockResponse().setBody("""{"results":[]}""")
                val m = Regex("/api/assets/([^/]+)(/original)?").matchEntire(path) ?: return MockResponse().setResponseCode(404)
                val a = assets[m.groupValues[1]] ?: return MockResponse().setResponseCode(404).setBody("""{"message":"Not found"}""")
                if (m.groupValues[2].isEmpty()) return MockResponse().setBody(json(a))
                originals += request
                failures[a.id]?.removeFirstOrNull()?.let { return MockResponse().setResponseCode(it).setBody("""{"message":"busy"}""") }
                val edited = request.requestUrl!!.queryParameter("edited") == "true"
                val body = if (edited) a.editedBytes else a.bytes
                if (a.id in truncate) {
                    return MockResponse().setBody(Buffer().write(body.copyOf(body.size / 2))).setHeader("Content-Length", body.size)
                        .setSocketPolicy(SocketPolicy.DISCONNECT_AT_END)
                }
                return MockResponse().setBody(Buffer().write(body)).setHeader("Content-Type", if (edited) "image/jpeg" else a.mime)
            }
        }
        server.start()
    }

    @After fun tearDown() { server.shutdown(); index.close(); appDb.close() }

    private fun engine(retries: Int = 2) = DownloadEngine(
        remote = { ImmichDownloadRemote(api) }, sink = sink, index = registry,
        retries = retries, sleep = {}, reserveBytes = 1024, now = { 0L }, onRegistered = { registered += it }, registerEveryMs = 0,
    )

    private fun job(vararg ids: String, version: DownloadVersion = DownloadVersion.ORIGINAL, location: DownloadLocation = DownloadLocation.PICTURES) =
        DownloadJob("job-1", ids.toList(), version, location)

    private fun run(job: DownloadJob, retries: Int = 2, shouldStop: () -> Boolean = { false }, checkpoints: MutableList<DownloadJob> = ArrayList()) =
        runBlocking { engine(retries).run(job, shouldStop, onCheckpoint = { checkpoints += it }) }

    private val photoA = Asset("a-1", "PXL_20260714_093000.jpg", "image/jpeg", ByteArray(700_000) { (it % 251).toByte() })
    private val videoB = Asset("b-2", "PXL_20260714_beach.mp4", "video/mp4", ByteArray(1_300_000) { (it % 197).toByte() }, video = true)
    private val heicC = Asset("c-3", "IMG_4021.HEIC", "image/heic", "heic bytes of c".toByteArray(), edited = true)

    @Test fun `a photo goes to Pictures, Photos pending with its name, mime and dates, then is published`() {
        add(photoA); start()
        val r = run(job("a-1")) as DownloadRun.Done
        val item = sink.inserted.single()
        assertEquals("PXL_20260714_093000.jpg", item.displayName)
        assertEquals("image/jpeg", item.mimeType)
        assertEquals("Pictures/Photos/", item.relativePath)
        assertFalse(item.isVideo)
        assertEquals(Instant.parse("2026-07-14T09:29:58Z").toEpochMilli(), item.dateTakenMs) // EXIF DateTimeOriginal
        assertEquals(Instant.parse("2026-07-15T10:00:00Z").toEpochMilli(), item.dateModifiedMs)
        assertEquals(listOf("insert 500 pending Pictures/Photos/PXL_20260714_093000.jpg", "publish 500"), sink.log)
        assertEquals(false, sink.pending[500])
        assertTrue(photoA.bytes.contentEquals(sink.bytesOf(500))) // a byte copy: the file's own EXIF is untouched
        assertEquals(mapOf("a-1" to 500L), r.job.done)
        assertEquals(1, r.job.downloaded)
        assertEquals(FakeDownloadSink.bucketOf("Pictures/Photos/"), r.job.bucketId)
        assertEquals("/api/assets/a-1/original", originals.single().path)
        assertEquals("key-1", originals.single().getHeader("x-api-key"))
    }

    @Test fun `videos go to Movies, Photos, or both to DCIM, Immich`() {
        add(photoA); add(videoB); start()
        run(job("b-2"))
        assertEquals("Movies/Photos/", sink.inserted.single().relativePath)
        assertEquals("video/mp4", sink.inserted.single().mimeType)
        assertTrue(sink.inserted.single().isVideo)
        run(job("a-1", "b-2", location = DownloadLocation.DCIM_IMMICH).copy(id = "job-2"))
        // b-2 is on the phone now (the first run registered it): only a-1 is fetched.
        assertEquals(listOf("DCIM/Immich/"), sink.inserted.drop(1).map { it.relativePath })
    }

    @Test fun `the insert values carry the folder, mime, dates and IS_PENDING`() {
        val v = AndroidDownloadSink.contentValues(
            NewDownload("IMG_1.HEIC", "image/heic", false, "Pictures/Photos/", dateTakenMs = 1_784_021_398_000, dateModifiedMs = 1_784_109_600_000),
        )
        assertEquals("IMG_1.HEIC", v.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertEquals("image/heic", v.getAsString(MediaStore.MediaColumns.MIME_TYPE))
        assertEquals("Pictures/Photos/", v.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals(1_784_021_398_000, v.getAsLong(MediaStore.MediaColumns.DATE_TAKEN))
        assertEquals(1_784_109_600, v.getAsLong(MediaStore.MediaColumns.DATE_MODIFIED)) // seconds
        assertEquals(1, v.getAsInteger(MediaStore.MediaColumns.IS_PENDING))
    }

    @Test fun `a short write is caught by the size check and the pending item is deleted`() {
        add(photoA); start()
        sink.shortBy = 10
        val r = run(job("a-1"), retries = 1) as DownloadRun.Done
        assertEquals(listOf("insert 500 pending Pictures/Photos/PXL_20260714_093000.jpg", "delete 500", "insert 501 pending Pictures/Photos/PXL_20260714_093000.jpg", "delete 501"), sink.log)
        assertTrue(sink.pending.isEmpty())
        assertTrue(r.job.failed.containsKey("a-1"))
        assertTrue(r.job.done.isEmpty())
        assertTrue(runBlocking { index.matches().byRemoteIds(listOf("a-1")) }.isEmpty())
    }

    @Test fun `a connection cut short of Content-Length deletes the pending item and retries later`() {
        add(photoA); start()
        truncate += "a-1"
        val r = run(job("a-1"), retries = 1)
        assertTrue(r is DownloadRun.Retry)
        assertTrue(sink.log.none { it.startsWith("publish") })
        assertTrue(sink.pending.isEmpty()) // both attempts' rows were removed
        assertEquals(2, sink.inserted.size)
    }

    @Test fun `bytes that don't match Immich's checksum are never published`() {
        add(photoA); start()
        // Immich's checksum says one thing, the bytes another (e.g. a proxy rewriting the body).
        val tampered = object : DownloadRemote {
            val real = ImmichDownloadRemote(api)
            override suspend fun asset(id: String) = real.asset(id).copy(sha1 = "0".repeat(40))
            override suspend fun open(id: String, edited: Boolean) = real.open(id, edited)
        }
        val r = runBlocking { DownloadEngine({ tampered }, sink, registry, retries = 0, sleep = {}, reserveBytes = 0).run(job("a-1")) } as DownloadRun.Done
        assertTrue(sink.log.none { it.startsWith("publish") })
        assertTrue(sink.pending.isEmpty())
        assertTrue("a-1" in r.job.failed)
    }

    @Test fun `not enough space stops before anything is written`() {
        add(videoB); start()
        sink.free = 1_000_000 // the clip is 1.3 MB
        val r = run(job("b-2"))
        assertTrue(r is DownloadRun.NoSpace)
        assertTrue(sink.inserted.isEmpty())
        assertTrue(originals.isEmpty())
    }

    @Test fun `items already on the phone are skipped, by match cache or by SHA-1`() {
        add(photoA); add(videoB); start()
        // a-1: the phone has a file with the same SHA-1 (hashed by the matching job).
        store.put(photo(7, name = "copy.jpg"))
        runBlocking { indexer.sync() }
        runBlocking { index.media().setSha1(7, photoA.sha, index.media().byId(7)!!.generation) }
        // b-2: a confirmed match row for another phone item.
        store.put(photo(8, name = "PXL_20260714_beach.mp4"))
        runBlocking { indexer.sync() }
        runBlocking { index.matches().upsert(listOf(MatchEntity(8, index.media().byId(8)!!.generation, "b-2", tentative = false, checkedAt = 1))) }

        val r = run(job("a-1", "b-2")) as DownloadRun.Done
        assertTrue(sink.inserted.isEmpty())
        assertTrue(originals.isEmpty())
        assertEquals(mapOf("a-1" to 7L, "b-2" to 8L), r.job.done)
        assertEquals(setOf("a-1", "b-2"), r.job.skipped)
        assertEquals(0, r.job.downloaded)
        assertEquals(Downloads.ALREADY_HERE, DownloadManager.resultOf(r, r.job).message)
    }

    @Test fun `a tentative guess doesn't count as already here`() {
        add(photoA); start()
        store.put(photo(7, name = "PXL_20260714_093000.jpg"))
        runBlocking { indexer.sync() }
        runBlocking { index.matches().upsert(listOf(MatchEntity(7, index.media().byId(7)!!.generation, "a-1", tentative = true, checkedAt = 1))) }
        run(job("a-1"))
        assertEquals(1, sink.inserted.size)
    }

    @Test fun `transient errors are retried with backoff, then the run resumes from the next item`() {
        add(photoA); add(videoB); add(heicC); start()
        failures["b-2"] = ArrayDeque(listOf(503, 503, 503))
        val checkpoints = ArrayList<DownloadJob>()
        val first = run(job("a-1", "b-2", "c-3"), retries = 2, checkpoints = checkpoints)
        assertTrue(first is DownloadRun.Retry)
        val saved = checkpoints.last()
        assertEquals(setOf("a-1"), saved.done.keys)
        assertEquals(3, originals.count { it.path!!.startsWith("/api/assets/b-2") }) // 1 + 2 retries
        // Later (WorkManager's retry): the server is back; a-1 isn't fetched again.
        originals.clear()
        val second = run(saved) as DownloadRun.Done
        assertEquals(listOf("/api/assets/b-2/original", "/api/assets/c-3/original"), originals.map { it.path })
        assertEquals(setOf("a-1", "b-2", "c-3"), second.job.done.keys)
        assertEquals(3, second.job.downloaded)
        assertEquals(1, second.job.videos)
        assertEquals(2, second.job.photos)
        assertEquals("Downloaded 3 items to Pictures/Photos", DownloadManager.resultOf(second, second.job).message)
    }

    @Test fun `a transient blip is retried in place`() {
        add(photoA); start()
        failures["a-1"] = ArrayDeque(listOf(502))
        val r = run(job("a-1")) as DownloadRun.Done
        assertEquals(1, r.job.downloaded)
        assertEquals(2, originals.size)
    }

    @Test fun `a stop mid-file removes the pending item and keeps what's done`() {
        add(photoA); add(videoB); start()
        var stop = false
        sink.onWrite = { written -> if (sink.inserted.size == 2 && written > 300_000) stop = true }
        val checkpoints = ArrayList<DownloadJob>()
        val r = run(job("a-1", "b-2"), shouldStop = { stop }, checkpoints = checkpoints)
        assertEquals(DownloadRun.Stopped, r)
        assertEquals(listOf("insert 500 pending Pictures/Photos/PXL_20260714_093000.jpg", "publish 500", "insert 501 pending Movies/Photos/PXL_20260714_beach.mp4", "delete 501"), sink.log)
        assertEquals(setOf("a-1"), checkpoints.last().done.keys)
    }

    @Test fun `404 skips the item and the rest still download`() {
        add(photoA); start()
        val r = run(job("gone", "a-1")) as DownloadRun.Done
        assertTrue("gone" in r.job.failed)
        assertEquals(setOf("a-1"), r.job.done.keys)
        assertEquals(1, r.job.downloaded)
    }

    @Test fun `401 ends the run without touching the phone`() {
        add(photoA); start()
        failures["a-1"] = ArrayDeque(listOf(401))
        val r = run(job("a-1"))
        assertTrue(r is DownloadRun.AuthFailed)
        assertTrue(sink.inserted.isEmpty())
    }

    @Test fun `the original is fetched unless the job asked for edited versions`() {
        add(heicC); add(photoA); start()
        run(job("c-3", "a-1", version = DownloadVersion.ORIGINAL))
        assertEquals(listOf(null, null), originals.map { it.requestUrl!!.queryParameter("edited") })
        assertEquals("IMG_4021.HEIC", sink.inserted[0].displayName)
        assertEquals("image/heic", sink.inserted[0].mimeType)
    }

    @Test fun `edited versions are fetched with edited=true, only for edited assets, named after their type`() {
        add(heicC); add(photoA); start()
        val r = run(job("c-3", "a-1", version = DownloadVersion.EDITED)) as DownloadRun.Done
        assertEquals(listOf("true", null), originals.map { it.requestUrl!!.queryParameter("edited") })
        assertEquals("IMG_4021.jpg", sink.inserted[0].displayName) // Immich served a JPEG rendition
        assertEquals("image/jpeg", sink.inserted[0].mimeType)
        assertTrue(heicC.editedBytes.contentEquals(sink.bytesOf(500)))
        assertEquals(2, r.job.downloaded)
        // The rendition is recorded as the asset's phone copy too.
        assertEquals("c-3", runBlocking { index.matches().byLocalIds(listOf(500)) }.single().remoteId)
    }

    @Test fun `a download is registered in the match cache at once, so the merged timeline pairs it`() {
        add(photoA); start()
        run(job("a-1"))
        val row = runBlocking { index.media().byId(500) }!!
        assertEquals(photoA.sha, row.sha1) // the SHA-1 of the new file, computed while streaming
        assertEquals(row.generation, row.sha1Generation)
        val match = runBlocking { index.matches().byLocalIds(listOf(500)) }.single()
        assertEquals("a-1", match.remoteId)
        assertFalse(match.tentative)
        assertEquals(row.generation, match.generation)
        assertEquals(listOf(500L), registered)
        // The matcher answers from the cache without asking Immich: "Both" in the merged timeline.
        val lookup = object : RemoteLookup {
            override suspend fun month(bucketKey: String): List<RemoteCandidate> = error("no lookup needed")
            override suspend fun bySha1(hexes: List<String>): Map<String, String> = error("no lookup needed")
        }
        val matcher = ImmichMatcher(index.matches(), index.media(), lookup)
        val pairs = runBlocking { matcher.matchMonth("2026-07-01T00:00:00.000Z", listOf(500), setOf("a-1", "other")) }
        assertEquals("a-1", pairs[500]!!.remoteId)
        assertFalse(pairs[500]!!.tentative)
        // Nothing left for the hashing job to do for it.
        assertTrue(runBlocking { index.media().needingSha1(10) }.none { it.id == 500L })
    }

    @Test fun `backup never re-uploads a downloaded file`() {
        add(photoA); add(videoB); start()
        run(job("a-1", "b-2", location = DownloadLocation.DCIM_IMMICH))
        val bucket = FakeDownloadSink.bucketOf("DCIM/Immich/")
        assertTrue(runBlocking { index.backup().pending(listOf(bucket), true, 0, 50) }.isEmpty())
        val backup = BackupEngine(
            media = index.media(), queue = index.backup(), matches = index.matches(), store = appDb.backup(),
            remote = { ImmichBackupRemote(api) }, open = { ByteArrayInputStream(sink.bytesOf(it.id)) },
            fileInfo = { LocalFile(sink.bytesOf(it.id).size.toLong(), 0) },
        )
        val result = runBlocking { backup.run(BackupSelection(listOf(bucket), includeVideos = true)) }
        assertEquals(BackupRun.Done(0, 0, 0, 0), result)
        assertTrue(uploads.isEmpty())
    }

    @Test fun `availability - phone and merged items are already here, Immich-only ones download`() {
        val remote = TimelineAsset(id = "u-1", ratio = 1f, isImage = true, isFavorite = false)
        val local = TimelineAsset(id = "local:5", ratio = 1f, isImage = true, isFavorite = false)
        val both = TimelineAsset(id = "local:6", ratio = 1f, isImage = true, isFavorite = false, localRef = AssetRef.local(6), remoteRef = AssetRef.immich("u-6"))
        assertEquals(DownloadAvailability.Available, Downloads.availability(remote))
        assertEquals(DownloadAvailability.AlreadyOnDevice, Downloads.availability(local))
        assertEquals(DownloadAvailability.AlreadyOnDevice, Downloads.availability(both))
        assertEquals("u-1", Downloads.remoteIdToFetch(remote, remote.id))
        assertNull(Downloads.remoteIdToFetch(both, both.id))
        assertEquals(listOf("u-9"), Downloads.toFetch(listOf("local:5", "u-9"), null))
    }

    @Test fun `names and mimes`() {
        assertEquals("IMG_1.jpg", DownloadEngine.nameFor("IMG_1.HEIC", "image/jpeg", false))
        assertEquals("IMG_1.jpeg", DownloadEngine.nameFor("IMG_1.jpeg", "image/jpeg", false))
        assertEquals("clip.MOV", DownloadEngine.nameFor("clip.MOV", "video/quicktime", true))
        assertEquals("video/quicktime", DownloadEngine.guessMime("clip.mov", true))
        assertNotNull(DownloadEngine.guessMime("x", false))
    }
}
