package com.roylet.photos.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.roylet.photos.MainActivity
import com.roylet.photos.PhotosApp
import com.roylet.photos.R
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Jobs run one after another under the unique work `download` (APPEND_OR_REPLACE), on any network. */
class WorkDownloadScheduler(context: Context) : DownloadScheduler {
    private val app = context.applicationContext

    override fun enqueue(jobId: String) {
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_JOB to jobId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    override fun cancelAll() {
        WorkManager.getInstance(app).cancelUniqueWork(NAME)
        DownloadNotifications.clear(app)
    }

    companion object {
        const val NAME = "download"
        const val TAG = "download"
    }
}

/**
 * One [DownloadJob]: a foreground worker with "Downloading 3 of 12" and Cancel. A refused
 * foreground start (Android 12+ from the background) runs as normal work. Transient failures
 * retry with backoff and resume at the next item (the job file keeps what's done).
 */
class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val container get() = (applicationContext as PhotosApp).container

    override suspend fun getForegroundInfo(): ForegroundInfo =
        DownloadNotifications.foregroundInfo(DownloadNotifications.progress(applicationContext, null))

    override suspend fun doWork(): Result {
        val downloads = container.downloads
        val jobId = inputData.getString(KEY_JOB) ?: return Result.success()
        val job = downloads.load(jobId) ?: return Result.success() // cancelled
        runCatching { setForeground(getForegroundInfo()) }.onFailure { Log.i(TAG, "Running without a foreground service", it) }
        var lastPost = 0L
        var current = job
        val run = try {
            container.downloadEngine.run(
                job,
                shouldStop = { isStopped },
                onCheckpoint = { current = it; downloads.checkpoint(it) },
                onProgress = { p ->
                    downloads.report(current, p)
                    val t = System.currentTimeMillis()
                    if (t - lastPost > 700 || p.bytes == p.length) {
                        lastPost = t
                        DownloadNotifications.update(applicationContext, p)
                    }
                },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            DownloadNotifications.clear(applicationContext)
            throw e
        }
        DownloadNotifications.clear(applicationContext)
        return when (run) {
            DownloadRun.Stopped -> Result.retry() // WorkManager stopped it (a cancel removes the job file first)
            is DownloadRun.Retry -> if (runAttemptCount < MAX_ATTEMPTS) {
                downloads.reportWaiting(current, run.message); Result.retry()
            } else {
                downloads.reportFinished(jobId, run); Result.success()
            }
            else -> { downloads.reportFinished(jobId, run); Result.success() }
        }
    }

    companion object {
        private const val TAG = "DownloadWorker"
        const val KEY_JOB = "job"
        const val MAX_ATTEMPTS = 6
    }
}

object DownloadNotifications {
    private const val CHANNEL = "downloads"
    private const val PROGRESS_ID = 32_000
    const val ACTION_CANCEL = "com.roylet.photos.download.CANCEL"

    private fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Progress while Immich photos are saved to this phone"
            },
        )
    }

    fun foregroundInfo(n: Notification): ForegroundInfo =
        if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(PROGRESS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(PROGRESS_ID, n)

    /** "Downloading 3 of 12", the file name, and Cancel. */
    fun progress(context: Context, p: DownloadProgress?): Notification {
        channel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(if (p == null) "Downloading" else title(p))
            .setContentText(p?.name ?: "Getting ready")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 9,
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .addAction(
                0, "Cancel",
                PendingIntent.getBroadcast(
                    context, ACTION_CANCEL.hashCode(),
                    Intent(context, DownloadActionReceiver::class.java).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        if (p == null) b.setProgress(0, 0, true) else b.setProgress(1000, (p.overall * 1000).toInt(), false)
        return b.build()
    }

    fun title(p: DownloadProgress) = if (p.total == 1) "Downloading" else "Downloading ${p.current} of ${p.total}"

    fun update(context: Context, p: DownloadProgress) {
        runCatching { context.getSystemService(NotificationManager::class.java).notify(PROGRESS_ID, progress(context, p)) }
    }

    fun clear(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java).cancel(PROGRESS_ID) }
    }
}

/** The notification's Cancel. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadNotifications.ACTION_CANCEL) return
        val container = (context.applicationContext as PhotosApp).container
        container.uiScope.launch { container.downloads.cancel() }
        DownloadNotifications.clear(context)
    }
}
