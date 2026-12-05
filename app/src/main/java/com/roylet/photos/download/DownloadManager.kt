package com.roylet.photos.download

import android.util.Log
import com.roylet.photos.immich.ImmichApi
import com.roylet.photos.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** What the in-app progress sheet shows. */
sealed interface DownloadState {
    data object Idle : DownloadState
    /** Asking Immich which items have edits (before "Original or edited?"). */
    data class Preparing(val count: Int) : DownloadState
    data class Running(val progress: DownloadProgress, val folder: String) : DownloadState
    /** A transient failure: WorkManager tries again with backoff, resuming at the next item. */
    data class Waiting(val message: String, val done: Int, val total: Int) : DownloadState
}

/** Which sheet is up: "Original or edited?" for a batch, or the progress. */
sealed interface DownloadSheet {
    data class Choose(val ids: List<String>, val edited: Int) : DownloadSheet
    data object Progress : DownloadSheet
}

/** How a download ended, for the snackbar ("Downloaded 12 items to Pictures/Photos · VIEW"). */
data class DownloadResult(val message: String, val bucketId: Long? = null, val error: Boolean = false, val downloaded: Int = 0)

/** The jobs, one JSON file each, so a retried or restarted worker resumes where it stopped. */
class DownloadJobStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized fun save(job: DownloadJob) {
        dir.mkdirs()
        val tmp = File(dir, "${job.id}.json.tmp")
        tmp.writeText(json.encodeToString(DownloadJob.serializer(), job))
        if (!tmp.renameTo(File(dir, "${job.id}.json"))) { File(dir, "${job.id}.json").writeText(tmp.readText()); tmp.delete() }
    }

    @Synchronized fun load(id: String): DownloadJob? =
        runCatching { json.decodeFromString(DownloadJob.serializer(), File(dir, "$id.json").readText()) }.getOrNull()

    @Synchronized fun delete(id: String) { File(dir, "$id.json").delete() }

    @Synchronized fun all(): List<String> = dir.listFiles { f -> f.name.endsWith(".json") }?.map { it.name.removeSuffix(".json") }.orEmpty()

    @Synchronized fun clear() { dir.listFiles()?.forEach { it.delete() } }
}

/** Runs jobs one after another in the background (WorkManager in the app). */
interface DownloadScheduler {
    fun enqueue(jobId: String)
    fun cancelAll()
}

/** What the viewer and the selection bar call; [DownloadManager] in the app. */
interface DownloadRequests {
    /** Downloads these Immich assets (none of them on the phone yet), asking "Original or edited?" when it applies. */
    fun request(remoteIds: List<String>)
}

/**
 * "Download to device" (docs/SOURCES.md §12): takes requests from the viewer and the selection
 * bar, asks "Original or edited?" once per batch when the preference says Ask and Immich has
 * edits, queues a [DownloadJob] per request and reports the worker's progress to the sheet, the
 * notification and, at the end, the snackbar.
 */
class DownloadManager(
    private val store: DownloadJobStore,
    private val scheduler: DownloadScheduler,
    private val location: () -> DownloadLocation,
    private val preference: () -> EditedPreference,
    private val remote: () -> DownloadRemote?,
    private val scope: CoroutineScope,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** After a job finished with new files: sync the index (folders, counts) once more. */
    private val onFinished: () -> Unit = {},
) : DownloadRequests {
    private val _state = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val state: StateFlow<DownloadState> = _state.asStateFlow()

    private val _sheet = MutableStateFlow<DownloadSheet?>(null)
    val sheet: StateFlow<DownloadSheet?> = _sheet.asStateFlow()

    private val _finished = MutableStateFlow<DownloadResult?>(null)
    /** The last job's outcome, until the snackbar shows it ([consumeFinished]). */
    val finished: StateFlow<DownloadResult?> = _finished.asStateFlow()

    fun consumeFinished() { _finished.value = null }

    override fun request(remoteIds: List<String>) {
        if (remoteIds.isEmpty()) return
        when (preference()) {
            EditedPreference.ORIGINAL -> start(remoteIds, DownloadVersion.ORIGINAL)
            EditedPreference.EDITED -> start(remoteIds, DownloadVersion.EDITED)
            EditedPreference.ASK -> scope.launch {
                val busy = _state.value != DownloadState.Idle
                if (!busy) _state.value = DownloadState.Preparing(remoteIds.size)
                _sheet.value = DownloadSheet.Progress
                val edited = countEdited(remoteIds)
                if (!busy && _state.value is DownloadState.Preparing) _state.value = DownloadState.Idle
                if (edited > 0) _sheet.value = DownloadSheet.Choose(remoteIds, edited)
                else start(remoteIds, DownloadVersion.ORIGINAL)
            }
        }
    }

    /** How many of [ids] Immich has edited (`asset.isEdited`); unreachable ones count as not. */
    suspend fun countEdited(ids: List<String>): Int {
        val r = remote() ?: return 0
        return coroutineScope {
            ids.chunked(8).sumOf { chunk ->
                chunk.map { id -> async { runCatching { r.asset(id).isEdited }.getOrDefault(false) } }.awaitAll().count { it }
            }
        }
    }

    /** The answer to "Original or edited?". Null: dismissed, nothing is downloaded. */
    fun choose(version: DownloadVersion?) {
        val c = _sheet.value as? DownloadSheet.Choose ?: return
        if (version == null) { _sheet.value = null; return }
        start(c.ids, version)
    }

    fun start(remoteIds: List<String>, version: DownloadVersion) {
        val job = DownloadJob(newId(), remoteIds, version, location())
        store.save(job)
        scheduler.enqueue(job.id)
        _sheet.value = DownloadSheet.Progress
        if (_state.value == DownloadState.Idle || _state.value is DownloadState.Preparing) {
            _state.value = DownloadState.Running(DownloadProgress(1, remoteIds.size, null, 0, -1), job.location.label)
        }
    }

    /** The sheet goes away; the download carries on (the notification shows it). */
    fun hideSheet() { _sheet.value = null }

    /** Stops every queued and running job. What's saved stays on the phone. */
    fun cancel() {
        val kept = store.all().mapNotNull(store::load).sumOf { it.downloaded }
        scheduler.cancelAll()
        store.clear()
        _state.value = DownloadState.Idle
        _sheet.value = null
        _finished.value = DownloadResult(if (kept > 0) "Download cancelled · ${Format.plural(kept, "item")} saved" else "Download cancelled", downloaded = kept)
    }

    /* ---- From the worker ---- */

    fun load(jobId: String): DownloadJob? = store.load(jobId)

    fun checkpoint(job: DownloadJob) { if (store.load(job.id) != null) store.save(job) }

    fun report(job: DownloadJob, p: DownloadProgress) { _state.value = DownloadState.Running(p, job.location.label) }

    fun reportWaiting(job: DownloadJob, message: String) {
        _state.value = DownloadState.Waiting(message, job.done.size + job.failed.size, job.assetIds.size)
    }

    /** A job ended (not retrying): its file is removed and the snackbar gets the outcome. */
    fun reportFinished(jobId: String, run: DownloadRun) {
        val job = (run as? DownloadRun.Done)?.job ?: store.load(jobId)
        store.delete(jobId)
        if (store.all().isEmpty()) { _state.value = DownloadState.Idle; if (_sheet.value == DownloadSheet.Progress) _sheet.value = null }
        _finished.value = resultOf(run, job)
        if ((job?.downloaded ?: 0) > 0) runCatching(onFinished).onFailure { Log.w(TAG, "onFinished failed", it) }
    }

    companion object {
        private const val TAG = "DownloadManager"

        fun resultOf(run: DownloadRun, job: DownloadJob?): DownloadResult {
            val n = job?.downloaded ?: 0
            val folder = job?.location?.folderLabel(job.photos, job.videos) ?: DownloadLocation.PICTURES.label
            val saved = if (n > 0) " · ${Format.plural(n, "item")} saved" else ""
            return when (run) {
                is DownloadRun.Done -> {
                    val failed = run.job.failed.size
                    val skipped = run.job.skipped.size
                    when {
                        n > 0 -> DownloadResult(
                            "Downloaded ${Format.plural(n, "item")} to $folder" + if (failed > 0) " · $failed failed" else "",
                            bucketId = run.job.bucketId, error = false, downloaded = n,
                        )
                        failed > 0 -> DownloadResult("Couldn't download ${Format.plural(failed, "item")}: ${run.job.failed.values.first()}", error = true)
                        skipped > 0 -> DownloadResult(Downloads.ALREADY_HERE)
                        else -> DownloadResult("Nothing to download")
                    }
                }
                is DownloadRun.NoSpace -> DownloadResult(
                    "Not enough space on this phone: needs ${Format.bytes(run.needed)}, ${Format.bytes(run.free)} free$saved", job?.bucketId, error = true, downloaded = n,
                )
                is DownloadRun.AuthFailed -> DownloadResult("Download stopped: ${run.message}$saved", job?.bucketId, error = true, downloaded = n)
                is DownloadRun.Retry -> DownloadResult("Download failed: ${run.message}$saved", job?.bucketId, error = true, downloaded = n)
                DownloadRun.Stopped -> DownloadResult("Download stopped$saved", job?.bucketId, downloaded = n)
            }
        }

        fun describe(e: Throwable) = ImmichApi.describe(e)
    }
}
