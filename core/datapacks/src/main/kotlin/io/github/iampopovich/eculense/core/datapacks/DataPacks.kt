package io.github.iampopovich.eculense.core.datapacks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import io.github.iampopovich.eculense.core.navigation.DeepLinkIntents
import io.github.iampopovich.eculense.core.navigation.DeepLinks
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.concurrent.TimeUnit

/** Pack state for the «Data and references» screen. progress: null — not downloading, -1 — downloading, size unknown. */
data class PackState(
    val manifest: PackManifest,
    val installed: PackStore.Installed? = null,
    val progress: Int? = null,
    val updateVersion: String? = null,
    val error: String? = null,
    /** Bytes already downloaded (download in progress or a partial file is present — «Resume»). */
    val downloadedBytes: Long = 0,
) {
    val downloading: Boolean get() = progress != null

    /** A stopped/failed download left its partial file: the item offers «Resume» and «Delete». */
    val partial: Boolean get() = !downloading && installed == null && downloadedBytes > 0
}

/**
 * What screens need from packs: state, download/cancel/delete, network type. An interface so ViewModels
 * can be tested without WorkManager.
 */
interface DataPackService {
    fun observe(): Flow<List<PackState>>
    fun download(id: String, version: String? = null)
    fun cancel(id: String)
    fun delete(id: String)
    fun isMeteredNetwork(): Boolean
    suspend fun checkUpdates(): Map<String, String>
}

/**
 * On-demand data packs: download via WorkManager (survives leaving the screen), atomic version install,
 * deletion, weekly update check on unmetered networks only. Confirmation on mobile data happens on the screen
 * ([isMeteredNetwork] before calling [download]).
 */
class DataPacks(
    private val context: Context,
    val store: PackStore,
    val installer: PackInstaller,
    val catalog: List<PackManifest> = PackCatalog.all,
) : DataPackService {
    private val changes = MutableStateFlow(0)
    private val work get() = WorkManager.getInstance(context)

    fun manifest(id: String): PackManifest? = catalog.firstOrNull { it.id == id }

    fun installed(id: String): PackStore.Installed? = store.installed(id)

    fun file(id: String, name: String): File? = store.file(id, name)

    /** Any pack change (install, delete) — readers reopen their files. */
    val revisions: Flow<Int> get() = changes

    override fun observe(): Flow<List<PackState>> =
        combine(changes, work.getWorkInfosByTagFlow(TAG)) { _, infos ->
            catalog.map { m -> state(m, infos.filter { "$TAG:${m.id}" in it.tags }) }
        }

    fun observe(id: String): Flow<PackState?> =
        combine(changes, work.getWorkInfosByTagFlow(TAG)) { _, infos ->
            manifest(id)?.let { m -> state(m, infos.filter { "$TAG:${m.id}" in it.tags }) }
        }

    private fun state(m: PackManifest, infos: List<WorkInfo>): PackState {
        val running = infos.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
        val failed = infos.firstOrNull { it.state == WorkInfo.State.FAILED }
        val installed = store.installed(m.id)
        val done = running?.progress?.getLong(KEY_DONE, -1L)?.takeIf { it >= 0 }
        return PackState(
            manifest = m,
            installed = installed,
            progress = running?.let { it.progress.getInt(KEY_PROGRESS, -1) },
            updateVersion = store.availableUpdate(m.id)?.takeIf { it != installed?.version },
            error = if (running == null) failed?.outputData?.getString(KEY_ERROR) else null,
            downloadedBytes = done ?: if (installed == null) store.partialBytes(m.id) else 0L,
        )
    }

    /** version = null — the pinned version (or, for «Update», the one found by the check). */
    override fun download(id: String, version: String?) {
        // The download resumes from .part, so replacing a pending/running one loses nothing.
        work.enqueueUniqueWork("$TAG:$id", ExistingWorkPolicy.REPLACE, downloadRequest(id, version))
        UnfinishedDownloadNotice.clear(context, id)
    }

    /** Stop: the partial file stays, the item then offers «Resume» and «Delete» (D1). */
    override fun cancel(id: String) {
        work.cancelUniqueWork("$TAG:$id")
    }

    /** Deletes the pack — the installed version and/or the partial download; the item returns to «Download». */
    override fun delete(id: String) {
        cancel(id)
        UnfinishedDownloadNotice.clear(context, id)
        store.delete(id)
        work.pruneWork()
        changed()
    }

    /** Notify screens of a change (install, delete, new model in the catalog). */
    fun changed() {
        changes.value++
    }

    override fun isMeteredNetwork(): Boolean =
        context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    /** Once a week, Wi-Fi/unmetered only; only downloaded packs are checked. */
    fun scheduleUpdateCheck() {
        val request = PeriodicWorkRequestBuilder<PackUpdateWorker>(7, TimeUnit.DAYS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
            .build()
        work.enqueueUniquePeriodicWork("$TAG:update-check", ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Check for updates now (the weekly worker does the same). Returns the new versions found. */
    override suspend fun checkUpdates(): Map<String, String> {
        val found = mutableMapOf<String, String>()
        for (m in catalog) {
            val installed = store.installed(m.id) ?: continue
            val latest = runCatching { installer.latestVersion(m) }.getOrNull() ?: continue
            if (latest != installed.version) found[m.id] = latest
            store.setAvailableUpdate(m.id, latest.takeIf { it != installed.version })
        }
        changed()
        return found
    }

    companion object {
        /**
         * An interrupted or failed download is never redone automatically (Alex, D3): the partial file stays, a notification
         * says the download is not finished, and the user taps «Resume» himself.
         */
        internal fun downloadRequest(id: String, version: String?): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<PackDownloadWorker>()
                .setInputData(workDataOf(KEY_ID to id, KEY_VERSION to version))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(TAG)
                .addTag("$TAG:$id")
                .build()
        const val TAG = "datapack"
        internal const val KEY_ID = "id"
        internal const val KEY_VERSION = "version"
        internal const val KEY_PROGRESS = "progress"
        internal const val KEY_DONE = "done"
        internal const val KEY_ERROR = "error"
        internal const val LOG = "EcuDataPacks"
    }
}

/** Downloads and installs one pack; progress in percent goes to WorkInfo.progress. */
class PackDownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val packs: DataPacks by inject()

    override suspend fun doWork(): Result {
        val id = inputData.getString(DataPacks.KEY_ID) ?: return Result.failure()
        val manifest = packs.manifest(id) ?: return Result.failure(workDataOf(DataPacks.KEY_ERROR to "unknown pack $id"))
        val started = System.currentTimeMillis()
        // A run attempt above 0 means WorkManager is re-running a download that was interrupted (process killed, system
        // stop): it stays as it was left — partial file kept, a notification, the user resumes himself (D3).
        if (runAttemptCount > 0) {
            Log.i(DataPacks.LOG, "pack $id: interrupted earlier (attempt $runAttemptCount), not resuming automatically")
            if (packs.store.partialBytes(id) > 0) UnfinishedDownloadNotice.show(applicationContext, id, titleOf(manifest))
            packs.changed()
            return Result.failure(workDataOf(DataPacks.KEY_ERROR to "interrupted"))
        }
        var lastPct = -2
        var lastDone = 0L
        return try {
            setProgress(workDataOf(DataPacks.KEY_PROGRESS to -1))
            val installed = packs.installer.install(manifest, inputData.getString(DataPacks.KEY_VERSION)) { done, total ->
                val pct = total?.takeIf { it > 0 }?.let { (done * 100 / it).toInt().coerceIn(0, 100) } ?: -1
                // bytes — for «1.2 of 2.6 GB»; at most once per 4 MB so as not to hammer the WorkManager database
                if (pct != lastPct || done - lastDone >= 4L shl 20) {
                    lastPct = pct
                    lastDone = done
                    setProgressAsync(workDataOf(DataPacks.KEY_PROGRESS to pct, DataPacks.KEY_DONE to done))
                }
            }
            Log.i(DataPacks.LOG, "pack $id ${installed.version} installed: ${installed.sizeBytes} bytes in ${System.currentTimeMillis() - started} ms")
            packs.changed()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(DataPacks.LOG, "pack $id failed after ${System.currentTimeMillis() - started} ms: ${e.message}")
            if (PackInstaller.keepsPartial(e) && packs.store.partialBytes(id) > 0) UnfinishedDownloadNotice.show(applicationContext, id, titleOf(manifest))
            packs.changed()
            Result.failure(workDataOf(DataPacks.KEY_ERROR to (e.message ?: e.javaClass.simpleName)))
        }
    }

    private fun titleOf(m: PackManifest): String = if (m.titleRes != 0) applicationContext.getString(m.titleRes) else m.title
}

/**
 * «Download not finished» notification (D1/D3) on the existing «Downloads» channel: posted when a download fails or was
 * interrupted with its partial file kept; removed when the user resumes or deletes it. Tapping opens the Data packs screen (DeepLinks.DATA_PACKS).
 */
internal object UnfinishedDownloadNotice {
    const val CHANNEL = "downloads"
    private const val ID = 4202

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.pack_notif_channel), NotificationManager.IMPORTANCE_LOW))
        }
    }

    fun show(context: Context, packId: String, title: String) {
        ensureChannel(context)
        val open = DeepLinkIntents.open(context, DeepLinks.DATA_PACKS, ID)
        val text = context.getString(R.string.pack_notif_unfinished_text)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.pack_notif_unfinished_title, title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        // POST_NOTIFICATIONS may be denied: the item on the screen still shows «Resume» and «Delete».
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        runCatching { context.getSystemService(NotificationManager::class.java)?.notify(packId, ID, notification) }
            .onFailure { Log.w(DataPacks.LOG, "unfinished-download notification not posted: ${it.message}") }
    }

    fun clear(context: Context, packId: String) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(packId, ID) }
    }
}

class PackUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val packs: DataPacks by inject()

    override suspend fun doWork(): Result {
        val found = packs.checkUpdates()
        Log.i(DataPacks.LOG, "update check: ${found.keys}")
        return Result.success()
    }
}
