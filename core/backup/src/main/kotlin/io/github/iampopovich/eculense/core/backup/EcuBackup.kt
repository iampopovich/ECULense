package io.github.iampopovich.eculense.core.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** `.eculense` manifest: restore uses it to decide whether the backup can be accepted. */
@Serializable
data class BackupManifest(
    val format: Int,
    val app: String,
    val appVersion: String,
    val schemaVersion: Int,
    val createdAtMs: Long,
    val databases: List<String>,
    val datastore: List<String>,
    /** How many secret values (API keys, tokens) were excluded — just the count, no names or values. */
    val secretsExcluded: Int,
    /** E5-lite accelerometer files (`<sessionId>.bin`) in the archive. */
    val accelFiles: List<String> = emptyList(),
    /** Bytes of accelerometer files left out because they exceeded [EcuBackup.ACCEL_CAP_BYTES]; 0 = none skipped. */
    val accelSkippedBytes: Long = 0,
    /** What the AI assistant learned ([EcuBackup.ASSISTANT_FILES]), in the archive together with the chat history. */
    val assistantFiles: List<String> = emptyList(),
)

/** Database for the backup: snapshotTo writes a consistent copy (WAL checkpoint + VACUUM INTO) and returns user_version. */
interface DbSource {
    val fileName: String
    fun snapshotTo(target: File): Int
}

/** Why a backup file was refused; the UI renders it (:feature:backup). */
sealed interface BackupProblem {
    data object NotEculense : BackupProblem
    data object UnknownFormat : BackupProblem
    data class NewerVersion(val backupSchema: Int, val appSchema: Int) : BackupProblem
    data object NoDatabase : BackupProblem
    data object VersionMismatch : BackupProblem
    data class BadSettings(val name: String) : BackupProblem
    data object NotSqlite : BackupProblem
    data object CannotCreateFile : BackupProblem
    data object CannotOpenFile : BackupProblem
}

class BackupRejectedException(val problem: BackupProblem) : Exception("backup rejected: $problem")

data class RestoreResult(val manifest: BackupManifest, val migratesFrom: Int?)

/**
 * ECULense backup (1.27 item 4): zip `.eculense` = manifest.json + databases/ecu.db (+ ai_chat.db and the
 * assistant's notes, skills and saved results if flagged) + datastore/<file>.preferences_pb without secrets. Data packs and models are not included (re-downloaded); API keys and
 * tokens — never (they stay on the phone; on restore the current secrets are kept).
 *
 * Restore (D2: never a half-restored state): the whole backup is unpacked, validated and assembled into a staging
 * directory first (databases, settings merged with this phone's secrets, accelerometer logs) — the current data is not
 * touched and the user may Stop at any point. Only then, in one step, the databases are closed, a commit marker is written
 * and the staged files are renamed over the current ones ([RestoreStaging]); the app restarts. Stop/failure before the
 * marker deletes the staging; a process killed before the marker leaves staging that the next start deletes (old data
 * is used); killed after the marker — the next start finishes the renames. Newer schema — reject, older — Room migrates.
 *
 * [checkCancelled] (export/restore): called between chunks, throws to stop (cooperative cancellation).
 */
class EcuBackup(
    private val databases: List<DbSource>,
    /** Where to restore databases: file name → path (ecu.db, ai_chat.db). */
    private val databaseTargets: Map<String, File>,
    private val dataStoreDir: File,
    private val workDir: File,
    private val schemaVersion: Int,
    private val appVersion: String,
    /** Close open databases before replacing files. */
    private val closeDatabases: () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    /** files/accel (E5-lite); null = not backed up. */
    private val accelDir: File? = null,
    private val accelCapBytes: Long = ACCEL_CAP_BYTES,
    /** Restore staging: must be on the same filesystem as the targets (renames); the app passes files/restore-staging. */
    restoreDir: File = File(workDir, "restore-staging"),
    /** Name in the archive → file on the phone ([ASSISTANT_FILES]); empty = not backed up. */
    private val assistantTargets: Map<String, File> = emptyMap(),
) {
    private val restoreStaging = RestoreStaging(restoreDir, databaseTargets, dataStoreDir, accelDir, assistantTargets)

    /** App start, before anything opens the database: discard or finish a restore the process did not live through. */
    fun recoverInterruptedRestore(): RestoreStaging.Recovery = restoreStaging.recover()

    /** D3: [checkCancelled] runs between databases and between 256 KB chunks of the archive (Stop). */
    fun export(out: OutputStream, includeAiChat: Boolean, checkCancelled: () -> Unit = {}): BackupManifest {
        val staging = File(workDir, "backup-export").apply { deleteRecursively(); mkdirs() }
        try {
            val dbFiles = mutableListOf<File>()
            var version = -1
            for (db in databases) {
                checkCancelled()
                if (db.fileName == AI_CHAT_DB && !includeAiChat) continue
                val target = File(staging, db.fileName)
                val v = runCatching { db.snapshotTo(target) }.getOrElse { e ->
                    if (db.fileName == MAIN_DB) throw e
                    -1 // AI chat not created yet — backup without it
                }
                if (v < 0 || !target.exists()) continue
                if (db.fileName == MAIN_DB) version = v
                dbFiles += target
            }
            check(version >= 0) { "no database $MAIN_DB" }
            var secrets = 0
            val prefs = mutableListOf<Pair<String, ByteArray>>()
            dataStoreDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(PREFS_SUFFIX) && it.name.removeSuffix(PREFS_SUFFIX) !in EXCLUDED_STORES }
                .sortedBy { it.name }
                .forEach { f ->
                    val split = runCatching { PrefsFile.split(f.readBytes()) }.getOrNull() ?: return@forEach // unknown file — skip it
                    secrets += split.secretCount
                    prefs += f.name to split.public
                }
            // Accelerometer logs go in only while they are small; above the cap all are skipped (noted in the manifest).
            val accel = accelDir?.listFiles().orEmpty().filter { it.isFile && ACCEL_NAME.matches(it.name) }.sortedBy { it.name }
            val accelBytes = accel.sumOf { it.length() }
            val accelIn = if (accelBytes <= accelCapBytes) accel else emptyList()
            // Read at once: the assistant may rewrite a file (through a rename) while the archive is being written.
            val assistant = if (includeAiChat) assistantTargets.filterValues { it.isFile }.mapValues { it.value.readBytes() }.filterValues(::isJsonObject) else emptyMap()
            val manifest = BackupManifest(
                format = FORMAT, app = APP, appVersion = appVersion, schemaVersion = version, createdAtMs = clock(),
                databases = dbFiles.map { it.name }, datastore = prefs.map { it.first }, secretsExcluded = secrets,
                accelFiles = accelIn.map { it.name }, accelSkippedBytes = if (accelIn.isEmpty()) accelBytes else 0,
                assistantFiles = assistant.keys.toList(),
            )
            checkCancelled()
            ZipOutputStream(out.buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST)); zip.write(json.encodeToString(BackupManifest.serializer(), manifest).toByteArray()); zip.closeEntry()
                dbFiles.forEach { f -> zip.putNextEntry(ZipEntry("$DB_DIR/${f.name}")); f.inputStream().use { copyChecked(it, zip, checkCancelled) }; zip.closeEntry() }
                prefs.forEach { (name, bytes) -> checkCancelled(); zip.putNextEntry(ZipEntry("$PREFS_DIR/$name")); zip.write(bytes); zip.closeEntry() }
                assistant.forEach { (name, bytes) -> checkCancelled(); zip.putNextEntry(ZipEntry("$ASSISTANT_DIR/$name")); zip.write(bytes); zip.closeEntry() }
                accelIn.forEach { f -> zip.putNextEntry(ZipEntry("$ACCEL_DIR/${f.name}")); f.inputStream().use { copyChecked(it, zip, checkCancelled) }; zip.closeEntry() }
            }
            return manifest
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Unpacks and validates the backup without touching current data. */
    fun inspect(input: InputStream): BackupManifest {
        val dir = File(workDir, "backup-inspect")
        return try { unpack(input, dir) {} } finally { dir.deleteRecursively() }
    }

    /**
     * Unpack + validate + assemble into staging (stoppable, current data untouched), then replace the current data in one
     * step. A [BackupRejectedException], an I/O error or a stop before the swap leaves the current data as it was.
     */
    fun restore(input: InputStream, checkCancelled: () -> Unit = {}): RestoreResult {
        val manifest = try {
            val files = restoreStaging.prepare()
            val manifest = unpack(input, files, checkCancelled)
            restoreStaging.mergeSecrets(manifest.datastore, checkCancelled)
            checkCancelled() // the last point to stop: from here the current data is replaced
            manifest
        } catch (e: Throwable) {
            restoreStaging.discard()
            throw e
        }
        closeDatabases()
        restoreStaging.commit(manifest)
        return RestoreResult(manifest, manifest.schemaVersion.takeIf { it < schemaVersion })
    }

    private fun unpack(input: InputStream, dir: File, checkCancelled: () -> Unit): BackupManifest {
        dir.deleteRecursively()
        dir.mkdirs()
        try {
            var manifestBytes: ByteArray? = null
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    checkCancelled()
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name
                    val allowed = name == MANIFEST ||
                        (name.startsWith("$DB_DIR/") && name.substringAfter('/') in KNOWN_DATABASES) ||
                        (name.startsWith("$PREFS_DIR/") && SAFE_NAME.matches(name.substringAfter('/')) && name.endsWith(PREFS_SUFFIX)) ||
                        (name.startsWith("$ASSISTANT_DIR/") && name.substringAfter('/') in ASSISTANT_FILES) ||
                        (name.startsWith("$ACCEL_DIR/") && ACCEL_NAME.matches(name.substringAfter('/')))
                    if (!allowed) continue // skip foreign and unsafe paths (../)
                    if (name == MANIFEST) manifestBytes = zip.readBytes()
                    else File(dir, name).apply { parentFile?.mkdirs() }.outputStream().use { copyChecked(zip, it, checkCancelled) }
                }
            }
            val manifest = manifestBytes?.let { runCatching { json.decodeFromString(BackupManifest.serializer(), it.decodeToString()) }.getOrNull() }
                ?: throw BackupRejectedException(BackupProblem.NotEculense)
            if (manifest.app != APP || manifest.format > FORMAT) throw BackupRejectedException(BackupProblem.UnknownFormat)
            if (manifest.schemaVersion > schemaVersion) {
                throw BackupRejectedException(BackupProblem.NewerVersion(manifest.schemaVersion, schemaVersion))
            }
            val db = File(dir, "$DB_DIR/$MAIN_DB")
            if (MAIN_DB !in manifest.databases || !db.exists()) throw BackupRejectedException(BackupProblem.NoDatabase)
            if (sqliteUserVersion(db) != manifest.schemaVersion) throw BackupRejectedException(BackupProblem.VersionMismatch)
            manifest.datastore.forEach { name ->
                val f = File(dir, "$PREFS_DIR/$name")
                if (!f.exists() || runCatching { PrefsFile.split(f.readBytes()).secretCount }.getOrDefault(1) != 0) {
                    throw BackupRejectedException(BackupProblem.BadSettings(name))
                }
            }
            manifest.assistantFiles.forEach { name ->
                val f = File(dir, "$ASSISTANT_DIR/$name")
                if (name !in ASSISTANT_FILES || !f.isFile || !isJsonObject(f.readBytes())) throw BackupRejectedException(BackupProblem.BadSettings(name))
            }
            return manifest
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    companion object {
        const val FORMAT = 1
        const val APP = "io.github.iampopovich.eculense"
        const val MAIN_DB = "ecu.db"
        const val AI_CHAT_DB = "ai_chat.db"
        const val EXTENSION = "eculense"
        private const val MANIFEST = "manifest.json"
        internal const val DB_DIR = "databases"
        internal const val PREFS_DIR = "datastore"
        private const val PREFS_SUFFIX = ".preferences_pb"
        private val KNOWN_DATABASES = setOf(MAIN_DB, AI_CHAT_DB)
        private val SAFE_NAME = Regex("[A-Za-z0-9_.-]+")
        internal val SQLITE_SIDE_FILES = listOf("-wal", "-shm", "-journal")
        internal const val ACCEL_DIR = "accel"
        internal const val ASSISTANT_DIR = "assistant"

        /**
         * What the AI assistant (:core:ai, android-ai-kit) learned: name in the archive → path under filesDir. This module
         * does not depend on it, so the paths are repeated here; AssistantFilesTest in :app compares them.
         */
        val ASSISTANT_FILES = mapOf(
            "memory.json" to "ai_memory/memory.json",
            "skills.json" to "ai_agent/skills.json",
            "artifacts.json" to "ai_agent/artifacts.json",
        )

        private fun isJsonObject(bytes: ByteArray) = runCatching { json.parseToJsonElement(bytes.decodeToString()) is JsonObject }.getOrDefault(false)
        internal val ACCEL_NAME = Regex("[0-9]{1,19}\\.bin")

        /** Copy in 256 KB chunks with a cancellation check between them (Stop for export/restore). */
        internal fun copyChecked(input: InputStream, out: OutputStream, checkCancelled: () -> Unit) {
            val buf = ByteArray(256 * 1024)
            while (true) {
                checkCancelled()
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
            }
        }

        /** Accelerometer logs are ≈ 2 MB per hour of recording: 50 MB ≈ 25 h, more is left on the phone. */
        const val ACCEL_CAP_BYTES = 50L * 1024 * 1024

        /**
         * Stores that don't go into the backup: ailocal — the downloaded model choice and this phone's benchmarks (models
         * are not copied), backup — SAF access to the backups folder (the permission is valid only on this device).
         */
        val EXCLUDED_STORES = setOf("ailocal", "backup")
        private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

        /** PRAGMA user_version from the SQLite header (offset 60, big-endian) — without opening the database. */
        fun sqliteUserVersion(file: File): Int = RandomAccessFile(file, "r").use { f ->
            val magic = ByteArray(16).also { f.readFully(it) }
            if (!magic.decodeToString().startsWith("SQLite format 3")) throw BackupRejectedException(BackupProblem.NotSqlite)
            f.seek(60)
            f.readInt()
        }
    }
}
