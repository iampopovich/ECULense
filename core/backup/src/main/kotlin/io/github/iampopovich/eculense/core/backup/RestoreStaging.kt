package io.github.iampopovich.eculense.core.backup

import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.ACCEL_DIR
import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.ACCEL_NAME
import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.ASSISTANT_DIR
import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.DB_DIR
import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.PREFS_DIR
import io.github.iampopovich.eculense.core.backup.EcuBackup.Companion.SQLITE_SIDE_FILES
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Staging of a restore (D2). `<dir>/files` holds the complete new state (databases/, datastore/ with this phone's secrets
 * merged in, accel/, assistant/); `<dir>/COMMIT` is the single commit point, written atomically only after everything is staged.
 *
 * - no marker: the restore never finished → [discard] (current data was not touched);
 * - marker present: the swap was decided → [apply] renames every staged file over its target; it is idempotent (a moved
 *   file is no longer in staging), so a process killed mid-swap finishes it on the next start ([recover]).
 *
 * `dir` must be on the same filesystem as the targets: the swap is a set of renames, not copies.
 */
class RestoreStaging(
    val dir: File,
    private val databaseTargets: Map<String, File>,
    private val dataStoreDir: File,
    private val accelDir: File?,
    private val assistantTargets: Map<String, File> = emptyMap(),
) {
    enum class Recovery { NOTHING, DISCARDED, COMPLETED }

    private val files get() = File(dir, "files")
    private val marker get() = File(dir, COMMIT)

    /** Empty staging for a new restore (a leftover of an earlier attempt is dropped). */
    fun prepare(): File {
        discard()
        return files.apply { mkdirs() }
    }

    fun discard() {
        dir.deleteRecursively()
    }

    /** Secrets are excluded from backups: the staged settings keep this phone's ones (the API key stays here). */
    fun mergeSecrets(datastore: List<String>, checkCancelled: () -> Unit) {
        for (name in datastore) {
            checkCancelled()
            val current = File(dataStoreDir, name)
            val staged = File(files, "$PREFS_DIR/$name")
            val keepSecrets = if (current.exists()) runCatching { PrefsFile.split(current.readBytes()).secret }.getOrDefault(ByteArray(0)) else ByteArray(0)
            if (keepSecrets.isNotEmpty()) staged.appendBytes(keepSecrets)
        }
    }

    /** The one step: commit marker, then the renames. Throws only if the filesystem refuses (then [recover] retries). */
    fun commit(manifest: BackupManifest) {
        val plan = buildList {
            manifest.databases.forEach { add("db:$it") }
            manifest.datastore.forEach { add("prefs:$it") }
            manifest.accelFiles.filter { ACCEL_NAME.matches(it) }.forEach { add("accel:$it") }
            manifest.assistantFiles.forEach { add("assistant:$it") }
        }
        val tmp = File(dir, "$COMMIT.tmp")
        tmp.writeText(plan.joinToString("\n"))
        Files.move(tmp.toPath(), marker.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        apply()
    }

    /** App start: a restore without the marker is discarded, one with the marker is finished. */
    fun recover(): Recovery = when {
        marker.isFile -> { apply(); Recovery.COMPLETED }
        dir.exists() -> { discard(); Recovery.DISCARDED }
        else -> Recovery.NOTHING
    }

    private fun apply() {
        val plan = marker.readLines().filter { it.isNotBlank() }
        fun names(kind: String) = plan.filter { it.startsWith("$kind:") }.map { it.substringAfter(':') }
        for (name in names("db")) {
            val target = databaseTargets[name] ?: continue
            val staged = File(files, "$DB_DIR/$name")
            if (!staged.isFile) continue // already moved before a kill
            target.parentFile?.mkdirs()
            // the old database's journal must not be replayed onto the restored file
            SQLITE_SIDE_FILES.forEach { File(target.path + it).delete() }
            move(staged, target)
        }
        for (name in names("prefs")) {
            val staged = File(files, "$PREFS_DIR/$name")
            if (staged.isFile) move(staged, File(dataStoreDir.apply { mkdirs() }, name))
        }
        for (name in names("assistant")) {
            val target = assistantTargets[name] ?: continue
            val staged = File(files, "$ASSISTANT_DIR/$name")
            if (staged.isFile) move(staged, target.apply { parentFile?.mkdirs() })
        }
        // Session ids belong to the restored database: this phone's logs would attach to other trips.
        accelDir?.let { target ->
            val keep = names("accel").toSet()
            target.listFiles().orEmpty().filter { it.isFile && ACCEL_NAME.matches(it.name) && it.name !in keep }.forEach { it.delete() }
            for (name in keep) {
                val staged = File(files, "$ACCEL_DIR/$name")
                if (staged.isFile) move(staged, File(target.apply { mkdirs() }, name))
            }
        }
        dir.deleteRecursively()
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        const val COMMIT = "COMMIT"
    }
}
