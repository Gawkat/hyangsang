package dev.kettu.hyangsang.playback.supertonic

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext

/** Whether the Supertonic model is on the device, or being downloaded. */
sealed interface SupertonicDataState {
    data object NotInstalled : SupertonicDataState

    /** Downloading, with the bytes so far and the total once known, or waiting for a connection. */
    data class Downloading(val done: Long, val total: Long?, val waiting: Boolean) : SupertonicDataState

    /** The last download failed and won't be tried again by itself. */
    data object Failed : SupertonicDataState

    data class Installed(val bytes: Long) : SupertonicDataState
}

/** Downloading and deleting the Supertonic model, and what's on the device. */
class SupertonicVoiceData(private val context: Context) {
    private val workManager = WorkManager.getInstance(context)

    // The model's size on the device, or null without it. Null until first read
    private val installed = MutableStateFlow<Long?>(null)
    private var read = false

    val state: Flow<SupertonicDataState> = combine(
        workManager.getWorkInfosForUniqueWorkFlow(SupertonicDownloadWorker.WORK_NAME),
        installed
    ) { works, bytes ->
        if (!read) refresh()
        val work = works.lastOrNull()
        when (work?.state) {
            WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> {
                val done = work.progress.getLong(SupertonicDownloadWorker.PROGRESS_DONE, 0)
                val total = work.progress.getLong(SupertonicDownloadWorker.PROGRESS_TOTAL, -1).takeIf { it > 0 }
                SupertonicDataState.Downloading(done, total, waiting = work.state != WorkInfo.State.RUNNING)
            }
            else -> when {
                bytes != null -> SupertonicDataState.Installed(bytes)
                work?.state == WorkInfo.State.FAILED -> SupertonicDataState.Failed
                else -> SupertonicDataState.NotInstalled
            }
        }
    }.distinctUntilChanged()

    /** Reads what's on the device again, such as after a download. */
    suspend fun refresh() {
        read = true
        installed.value = withContext(Dispatchers.IO) {
            val dir = SupertonicModel.dir(context)
            if (SupertonicModel.isInstalled(dir)) SupertonicDownload.size(dir) else null
        }
    }

    fun download() {
        val request = OneTimeWorkRequestBuilder<SupertonicDownloadWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        workManager.enqueueUniqueWork(SupertonicDownloadWorker.WORK_NAME, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelDownload() {
        workManager.cancelUniqueWork(SupertonicDownloadWorker.WORK_NAME)
    }

    /** Deletes the model, and any download in progress. */
    suspend fun delete() {
        cancelDownload()
        withContext(Dispatchers.IO) { SupertonicModel.root(context).listFiles()?.forEach { it.deleteRecursively() } }
        workManager.pruneWork()
        refresh()
    }
}
