package io.github.iampopovich.eculense.core.backup

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import io.github.iampopovich.eculense.core.data.CarScannerImporter
import io.github.iampopovich.eculense.core.database.EcuDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module
import java.io.File
import kotlin.system.exitProcess

/** The app's own database, via the Room connection: WAL checkpoint and VACUUM INTO without a second writer. */
internal class RoomDbSource(private val db: () -> EcuDatabase) : DbSource {
    override val fileName = EcuDatabase.FILE_NAME
    override fun snapshotTo(target: File): Int {
        val sdb = db().openHelper.writableDatabase
        target.delete()
        sdb.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() }
        if (Build.VERSION.SDK_INT >= 30) {
            sdb.execSQL("VACUUM INTO '${target.path.replace("'", "''")}'") // SQLite ≥ 3.27 (Android 11+)
        } else {
            // old SQLite without VACUUM INTO: after checkpoint(TRUNCATE) the main file contains everything
            sdb.query("PRAGMA wal_checkpoint(TRUNCATE)").use { it.moveToFirst() }
            File(sdb.path ?: error("database has no path")).copyTo(target, overwrite = true)
        }
        return EcuBackup.sqliteUserVersion(target)
    }
}

/** A database foreign to this module (AI chat history from :core:ai): read-only, we don't touch the Room journal. */
internal class FileDbSource(private val file: File) : DbSource {
    override val fileName: String = file.name
    override fun snapshotTo(target: File): Int {
        if (!file.exists()) return -1
        target.delete()
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            if (Build.VERSION.SDK_INT >= 30) db.execSQL("VACUUM INTO '${target.path.replace("'", "''")}'") else return -1
        }
        return EcuBackup.sqliteUserVersion(target)
    }
}

/** Car Scanner backup folder (SAF tree with persistent access) and the «AI chat history» flag for the ECULense copy. */
class BackupPrefs(private val store: DataStore<Preferences>) {
    val folderUri: Flow<String?> = store.data.map { it[FOLDER] }
    val includeAiChat: Flow<Boolean> = store.data.map { it[AI_CHAT] ?: false }

    /**
     * D3: SAF document of an export that has not finished (set before it starts, cleared on success). Survives a process
     * kill, so the reminder (notification + prompt on the Backup screen) comes back until Retry succeeds or Dismiss.
     */
    val unfinishedExport: Flow<String?> = store.data.map { it[UNFINISHED_EXPORT] }

    /** The «Backup not finished» notification for [unfinishedExport] was already posted (no repeat on every start). */
    val unfinishedExportNotified: Flow<Boolean> = store.data.map { it[UNFINISHED_NOTIFIED] ?: false }

    suspend fun setFolder(uri: String?) {
        store.edit { if (uri == null) it.remove(FOLDER) else it[FOLDER] = uri }
    }

    suspend fun setIncludeAiChat(value: Boolean) {
        store.edit { it[AI_CHAT] = value }
    }

    suspend fun setUnfinishedExport(uri: String?) {
        store.edit {
            if (uri == null) it.remove(UNFINISHED_EXPORT) else it[UNFINISHED_EXPORT] = uri
            it.remove(UNFINISHED_NOTIFIED)
        }
    }

    suspend fun setUnfinishedExportNotified() {
        store.edit { it[UNFINISHED_NOTIFIED] = true }
    }

    private companion object {
        val FOLDER = stringPreferencesKey("carscanner_folder")
        val AI_CHAT = booleanPreferencesKey("include_ai_chat")
        val UNFINISHED_EXPORT = stringPreferencesKey("unfinished_export_uri")
        val UNFINISHED_NOTIFIED = booleanPreferencesKey("unfinished_export_notified")
    }
}

/** ECULense copy via SAF: Uri from «Save as» / the picked file. */
interface BackupService {
    /** Stoppable: cancelling the caller stops between chunks; the partial document stays (D3: Dismiss deletes it). */
    suspend fun export(uri: Uri, includeAiChat: Boolean): BackupManifest
    suspend fun inspect(uri: Uri): BackupManifest
    suspend fun restore(uri: Uri): RestoreResult
    /** Restart after restore: database and settings have changed, the process starts over. */
    fun restartApp()

    /** D3: show (or remove) the «Backup not finished» notification. */
    fun unfinishedExportNotice(show: Boolean) = Unit

    /** D3: invalidate an unfinished backup — delete the partial document (already gone is fine), release its access. */
    suspend fun discardDocument(uri: String) = Unit

    /** A finished backup document: the write access kept for a possible Dismiss is no longer needed. */
    fun releaseDocument(uri: String) = Unit
}

/** D3: an export the previous process did not finish (killed) gets its notification on the next app start, once. */
suspend fun remindUnfinishedExport(prefs: BackupPrefs, service: BackupService) {
    if (prefs.unfinishedExport.first() != null && !prefs.unfinishedExportNotified.first()) {
        service.unfinishedExportNotice(true)
        prefs.setUnfinishedExportNotified()
    }
}

internal class AndroidBackupService(private val context: Context, private val backup: EcuBackup) : BackupService {
    override suspend fun export(uri: Uri, includeAiChat: Boolean): BackupManifest = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        (context.contentResolver.openOutputStream(uri, "wt") ?: throw BackupRejectedException(BackupProblem.CannotCreateFile))
            .use { backup.export(it, includeAiChat) { job.ensureActive() } }
    }

    override fun unfinishedExportNotice(show: Boolean) = BackupNotices.unfinishedExport(context, show)

    override suspend fun discardDocument(uri: String) = withContext(Dispatchers.IO) {
        val doc = Uri.parse(uri)
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc) }
            .onFailure { android.util.Log.i("EcuBackup", "partial backup not deleted (already gone or no access): ${it.javaClass.simpleName}") }
        releaseDocument(uri)
    }

    override fun releaseDocument(uri: String) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
    }

    override suspend fun inspect(uri: Uri): BackupManifest = withContext(Dispatchers.IO) {
        (context.contentResolver.openInputStream(uri) ?: throw BackupRejectedException(BackupProblem.CannotOpenFile)).use { backup.inspect(it) }
    }

    override suspend fun restore(uri: Uri): RestoreResult {
        // Stop works until the swap; once the files are being replaced the restore always finishes (NonCancellable), so
        // the caller's restart that follows can't be skipped by a late Stop.
        val job = currentCoroutineContext().job
        return withContext(Dispatchers.IO + NonCancellable) {
            (context.contentResolver.openInputStream(uri) ?: throw BackupRejectedException(BackupProblem.CannotOpenFile)).use {
                backup.restore(it) { job.ensureActive() }
            }
        }
    }

    override fun restartApp() {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.startActivity(Intent.makeRestartActivityTask(launch.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        exitProcess(0)
    }
}

private const val RESTORE_DIR = "restore-staging"

private fun databaseTargets(context: Context): Map<String, File> = mapOf(
    EcuBackup.MAIN_DB to context.getDatabasePath(EcuDatabase.FILE_NAME),
    EcuBackup.AI_CHAT_DB to context.getDatabasePath(EcuBackup.AI_CHAT_DB),
)

private fun assistantTargets(context: Context): Map<String, File> = EcuBackup.ASSISTANT_FILES.mapValues { File(context.filesDir, it.value) }

/**
 * App start, main process, BEFORE Koin (its eager singletons open the database): a restore the process did not live
 * through is discarded (no commit marker — the old data stays) or finished (marker written — the swap completes). D2.
 */
fun recoverInterruptedRestore(context: Context): RestoreStaging.Recovery =
    RestoreStaging(
        dir = File(context.filesDir, RESTORE_DIR),
        databaseTargets = databaseTargets(context),
        dataStoreDir = File(context.filesDir, "datastore"),
        accelDir = File(context.filesDir, "accel"),
        assistantTargets = assistantTargets(context),
    ).recover().also { if (it != RestoreStaging.Recovery.NOTHING) android.util.Log.i("EcuBackup", "interrupted restore: $it") }

val backupModule = module {
    single { BackupPrefs(PreferenceDataStoreFactory.create { androidContext().preferencesDataStoreFile("backup") }) }
    single {
        val importer = get<CarScannerImporter>()
        ImportRunner({ uri, name, onProgress -> importer.import(Uri.parse(uri), name, onProgress) }, get())
    }
    single<ImportService> { CarScannerImports(androidContext()) }
    single {
        val context = androidContext()
        val koin = getKoin()
        val chat = context.getDatabasePath(EcuBackup.AI_CHAT_DB)
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
        EcuBackup(
            databases = listOf(RoomDbSource { koin.get() }, FileDbSource(chat)),
            databaseTargets = databaseTargets(context),
            dataStoreDir = File(context.filesDir, "datastore"),
            workDir = context.cacheDir,
            schemaVersion = EcuDatabase.VERSION,
            appVersion = version,
            closeDatabases = { runCatching { koin.get<EcuDatabase>().close() } },
            accelDir = File(context.filesDir, "accel"),
            restoreDir = File(context.filesDir, RESTORE_DIR),
            assistantTargets = assistantTargets(context),
        )
    }
    single<BackupService> { AndroidBackupService(androidContext(), get()) }
    single<StorageService> { AndroidStorageService(androidContext(), getOrNull<io.github.iampopovich.eculense.core.data.SessionRecorder>()) }
}
