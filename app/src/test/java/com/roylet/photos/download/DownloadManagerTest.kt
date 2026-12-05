package com.roylet.photos.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.InputStream

/** "Original or edited?" once per batch, the preference, the queue, cancel and the snackbar wording. */
class DownloadManagerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val edited = setOf("e-1", "e-2")
    private val asked = ArrayList<String>()
    private val remote = object : DownloadRemote {
        override suspend fun asset(id: String): RemoteAsset {
            synchronized(asked) { asked += id }
            return RemoteAsset(id, "$id.jpg", "image/jpeg", false, id in edited, 0, 0, 10, null)
        }
        override suspend fun open(id: String, edited: Boolean): RemoteFile = RemoteFile(0, null, InputStream.nullInputStream())
    }
    private val enqueued = ArrayList<String>()
    private var cancelled = 0
    private val scheduler = object : DownloadScheduler {
        override fun enqueue(jobId: String) { enqueued += jobId }
        override fun cancelAll() { cancelled++ }
    }
    private var pref = EditedPreference.ASK
    private var location = DownloadLocation.PICTURES
    private val store by lazy { DownloadJobStore(tmp.newFolder("jobs")) }
    private var n = 0
    private val manager by lazy {
        DownloadManager(store, scheduler, { location }, { pref }, { remote }, CoroutineScope(Dispatchers.Unconfined), newId = { "job-${++n}" })
    }

    @Test fun `with edits in the batch it asks once, then queues the answer for every item`() {
        manager.request(listOf("p-1", "e-1", "p-2", "e-2"))
        val sheet = manager.sheet.value as DownloadSheet.Choose
        assertEquals(2, sheet.edited)
        assertEquals(listOf("p-1", "e-1", "p-2", "e-2"), sheet.ids)
        assertTrue(enqueued.isEmpty())
        manager.choose(DownloadVersion.EDITED)
        val job = store.load(enqueued.single())!!
        assertEquals(DownloadVersion.EDITED, job.version)
        assertEquals(listOf("p-1", "e-1", "p-2", "e-2"), job.assetIds)
        assertEquals(DownloadSheet.Progress, manager.sheet.value)
        assertTrue(manager.state.value is DownloadState.Running)
    }

    @Test fun `without edits it doesn't ask`() {
        manager.request(listOf("p-1", "p-2"))
        assertEquals(DownloadVersion.ORIGINAL, store.load(enqueued.single())!!.version)
        assertEquals(DownloadSheet.Progress, manager.sheet.value)
    }

    @Test fun `dismissing the question downloads nothing`() {
        manager.request(listOf("e-1"))
        manager.choose(null)
        assertTrue(enqueued.isEmpty())
        assertNull(manager.sheet.value)
    }

    @Test fun `a set preference skips the question and Immich isn't asked`() {
        pref = EditedPreference.ORIGINAL
        manager.request(listOf("e-1"))
        assertEquals(DownloadVersion.ORIGINAL, store.load(enqueued.single())!!.version)
        pref = EditedPreference.EDITED
        location = DownloadLocation.DCIM_IMMICH
        manager.request(listOf("e-2"))
        val second = store.load(enqueued[1])!!
        assertEquals(DownloadVersion.EDITED, second.version)
        assertEquals(DownloadLocation.DCIM_IMMICH, second.location)
        assertTrue(asked.isEmpty())
    }

    @Test fun `the finished job's snackbar names the folder and opens it`() {
        pref = EditedPreference.ORIGINAL
        manager.request((1..12).map { "p-$it" })
        val id = enqueued.single()
        val done = store.load(id)!!.let { j -> j.copy(done = j.assetIds.withIndex().associate { (i, a) -> a to 100L + i }, photos = 12, bucketId = 77) }
        manager.reportFinished(id, DownloadRun.Done(done))
        val r = manager.finished.value!!
        assertEquals("Downloaded 12 items to Pictures/Photos", r.message)
        assertEquals(77L, r.bucketId)
        assertEquals(DownloadState.Idle, manager.state.value)
        assertNull(manager.sheet.value)
        assertTrue(store.all().isEmpty())
    }

    @Test fun `only videos name Movies, Photos`() {
        val job = DownloadJob("j", listOf("v"), done = mapOf("v" to 1L), videos = 1)
        assertEquals("Downloaded 1 item to Movies/Photos", DownloadManager.resultOf(DownloadRun.Done(job), job).message)
    }

    @Test fun `cancel stops the queue and says what was kept`() {
        pref = EditedPreference.ORIGINAL
        manager.request(listOf("p-1", "p-2", "p-3"))
        val id = enqueued.single()
        manager.checkpoint(store.load(id)!!.let { it.copy(done = mapOf("p-1" to 5L)) })
        manager.cancel()
        assertEquals(1, cancelled)
        assertTrue(store.all().isEmpty())
        assertEquals("Download cancelled · 1 item saved", manager.finished.value!!.message)
        assertEquals(DownloadState.Idle, manager.state.value)
    }

    @Test fun `no space and sign-in failures are errors`() {
        val job = DownloadJob("j", listOf("a"))
        assertTrue(DownloadManager.resultOf(DownloadRun.NoSpace(2_000_000_000, 100_000_000), job).error)
        assertTrue(DownloadManager.resultOf(DownloadRun.AuthFailed("Immich rejected the API key"), job).message.contains("API key"))
    }
}
