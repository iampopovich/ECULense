package io.github.iampopovich.eculense.core.datapacks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.net.ConnectivityManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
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
    /** Reference data ([PackGroup.REFERENCE]). */
    fun observe(): Flow<List<PackState>>
    fun observe(group: PackGroup): Flow<List<PackState>> = observe()
    fun download(id: String, version: String? = null)
    fun cancel(id: String)
    fun delete(id: String)
    fun isMeteredNetwork(): Boolean
    suspend fun checkUpdates(): Map<String, String>
}

/**
 * On-demand data packs: download via WorkManager (survives leaving the screen), atomic version install,
 * deletion, weekly update check on unmetered networks only. Confirmation on mobile data happens on the screen
 * ([isMeteredNetwork] before calling [download]). [sources] — catalogs that change at runtime (AI models from :core:ailocal).
 */
class DataPacks(
    private val context: Context,
    val store: PackStore,
    val installer: PackInstaller,
    private val base: List<PackManifest> = PackCatalog.all,
    private val sources: List<PackSource> = emptyList(),
) : DataPackService {
    private val changes = MutableStateFlow(0)
    private val work get() = WorkManager.getInstance(context)

    val catalog: List<PackManifest> get() = base + sources.flatMap { it.manifests() }

    fun manifest(id: String): PackManifest? = catalog.firstOrNull { it.id == id }

    fun installed(id: String): PackStore.Installed? = store.installed(id)

    fun file(id: String, name: String): File? = store.file(id, name)

    /** Any pack change (install, delete) — readers reopen their files. */
    val revisions: Flow<Int> get() = changes

    override fun observe(): Flow<List<PackState>> = observe(PackGroup.REFERENCE)

    override fun observe(group: PackGroup): Flow<List<PackState>> =
        combine(changes, work.getWorkInfosByTagFlow(TAG)) { _, infos ->
            catalog.filter { it.group == group }.map { m -> state(m, infos.filter { "$TAG:${m.id}" in it.tags }) }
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
        val resumable = manifest(id)?.resumable == true
        // The download resumes from .part, so replacing a pending/running one loses nothing.
        work.enqueueUniqueWork("$TAG:$id", ExistingWorkPolicy.REPLACE, downloadRequest(id, version, resumable))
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
         * Multi-gigabyte packs (models) use an expedited task: it starts immediately while the user is still in the app
         * (they just tapped «Download») and manages to become a foreground service — Android 12+/16 forbids starting
         * a foreground service from the background (`mAllowStartForeground false`). If there is no expedited quota — a regular
         * task; without a foreground service the system may stop it after ~10 minutes.
         * An interrupted or failed download is never redone automatically (Alex, D3): the partial file stays, a notification
         * says the download is not finished, and the user taps «Resume» himself.
         */
        internal fun downloadRequest(id: String, version: String?, resumable: Boolean): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<PackDownloadWorker>()
                .setInputData(workDataOf(KEY_ID to id, KEY_VERSION to version))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .apply { if (resumable) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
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
            // Multi-gigabyte file: foreground task (WorkManager gives a regular one 10 minutes) with a progress notification.
            // Allowed while the app is on screen (started by a tap — expedited); Android 12+ won't let a retry from the
            // background into the foreground — then we download as a regular task in chunks until the system stops it, and resume.
            if (manifest.resumable) runCatching { setForeground(foregroundInfo(titleOf(manifest), -1)) }
                .onSuccess { Log.i(DataPacks.LOG, "pack $id: foreground download (attempt $runAttemptCount)") }
                .onFailure { Log.w(DataPacks.LOG, "foreground not allowed, continuing in background: ${it.message}") }
            setProgress(workDataOf(DataPacks.KEY_PROGRESS to -1))
            val installed = packs.installer.install(manifest, inputData.getString(DataPacks.KEY_VERSION)) { done, total ->
                val pct = total?.takeIf { it > 0 }?.let { (done * 100 / it).toInt().coerceIn(0, 100) } ?: -1
                // bytes — for «1.2 of 2.6 GB»; at most once per 4 MB so as not to hammer the WorkManager database
                if (pct != lastPct || done - lastDone >= 4L shl 20) {
                    val pctChanged = pct != lastPct
                    lastPct = pct
                    lastDone = done
                    setProgressAsync(workDataOf(DataPacks.KEY_PROGRESS to pct, DataPacks.KEY_DONE to done))
                    if (manifest.resumable && pctChanged) runCatching { setForegroundAsync(foregroundInfo(titleOf(manifest), pct)) }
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

    /** Before Android 12 an expedited task runs as a foreground service — WorkManager asks for the notification here. */
    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(inputData.getString(DataPacks.KEY_ID)?.let { packs.manifest(it) }?.let { titleOf(it) } ?: applicationContext.getString(R.string.pack_notif_fallback_title), -1)

    private fun titleOf(m: PackManifest): String = if (m.titleRes != 0) applicationContext.getString(m.titleRes) else m.title

    private fun foregroundInfo(title: String, pct: Int): ForegroundInfo {
        UnfinishedDownloadNotice.ensureChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, UnfinishedDownloadNotice.CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(applicationContext.getString(R.string.pack_notif_title, title))
            .setContentText(if (pct >= 0) "$pct %" else applicationContext.getString(R.string.pack_notif_preparing))
            .setProgress(100, pct.coerceAtLeast(0), pct < 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val NOTIFICATION_ID = 4201
    }
}

/**
 * «Download not finished» notification (D1/D3) on the existing «Downloads» channel: posted when a download fails or was
 * interrupted with its partial file kept; removed when the user resumes or deletes it. Tapping opens the app.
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
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, ID, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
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
