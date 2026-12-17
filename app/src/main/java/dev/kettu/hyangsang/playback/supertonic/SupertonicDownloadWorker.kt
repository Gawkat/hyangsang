package dev.kettu.hyangsang.playback.supertonic

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.kettu.hyangsang.HyangsangApplication
import dev.kettu.hyangsang.R
import dev.kettu.hyangsang.data.prefs.SpeechEngineChoice
import dev.kettu.hyangsang.network.withUserAgent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads the Supertonic model and unpacks it, with a notification showing how far it got.
 * A dropped connection is retried, carrying on from where it stopped. Once the model is in
 * place, reading aloud switches to Supertonic.
 */
class SupertonicDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val notifications = context.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        val root = SupertonicModel.root(applicationContext)
        val downloads = SupertonicDownload.downloadDir(root)
        try {
            showProgress(null)
            if (!withContext(Dispatchers.IO) { downloadAndInstall(root, downloads) }) return Result.failure()
        } catch (e: CancellationException) {
            // Cancelled from the settings, rather than stopped by the system to carry on later
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && stopReason == WorkInfo.STOP_REASON_CANCELLED_BY_APP) {
                withContext(Dispatchers.IO + NonCancellable) { downloads.deleteRecursively() }
            }
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't download the model, attempt ${runAttemptCount + 1}", e)
            return if (runAttemptCount + 1 < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
        val container = (applicationContext as HyangsangApplication).container
        container.userPreferencesRepository.setSpeechEngine(SpeechEngineChoice.SUPERTONIC)
        container.supertonicVoiceData.refresh()
        return Result.success()
    }

    // Downloads the zip into downloads, carrying on with what's there, and unpacks it into place.
    // False if what was downloaded isn't the model, which is deleted so the next try starts over
    private suspend fun downloadAndInstall(root: File, downloads: File): Boolean {
        val zip = File(downloads, "model.zip")
        var shown = -1
        SupertonicDownload.download(client, SupertonicDownload.URL, zip) { done, total ->
            val percent = total?.let { (done * 100 / it).toInt() } ?: -1
            if (percent == shown) return@download
            shown = percent
            runBlocking {
                setProgress(workDataOf(PROGRESS_DONE to done, PROGRESS_TOTAL to (total ?: -1L)))
                if (percent >= 0) showProgress(percent)
            }
        }
        if (SupertonicDownload.sha256(zip) != SupertonicDownload.SHA256) {
            Log.w(TAG, "The downloaded model doesn't match its hash")
            downloads.deleteRecursively()
            return false
        }
        val unpacked = File(downloads, "unpacked")
        SupertonicDownload.unpack(zip, unpacked)
        if (!SupertonicModel.isInstalled(unpacked)) {
            Log.w(TAG, "The downloaded model is missing files")
            downloads.deleteRecursively()
            return false
        }
        SupertonicDownload.install(unpacked, SupertonicModel.dir(applicationContext), root)
        downloads.deleteRecursively()
        return true
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(null)

    private suspend fun showProgress(percent: Int?) {
        try {
            setForeground(foregroundInfo(percent))
        } catch (e: IllegalStateException) {
            // Not allowed from the background on newer Android versions. The download carries on
            // without the notification
            Log.w(TAG, "Couldn't show the download's notification", e)
        }
    }

    private fun foregroundInfo(percent: Int?): ForegroundInfo {
        createChannel()
        val context = applicationContext
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(context.getString(R.string.supertonic_download_notification))
            .setProgress(100, percent ?: 0, percent == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(
                0,
                context.getString(android.R.string.cancel),
                WorkManager.getInstance(context).createCancelPendingIntent(id)
            )
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            applicationContext.getString(R.string.downloads_notification_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        notifications.createNotificationChannel(channel)
    }

    companion object {
        private const val TAG = "SupertonicDownload"
        const val WORK_NAME = "supertonic_download"
        const val PROGRESS_DONE = "done"
        const val PROGRESS_TOTAL = "total"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 2
        private const val MAX_ATTEMPTS = 10

        private val client by lazy {
            OkHttpClient.Builder()
                .withUserAgent()
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}
