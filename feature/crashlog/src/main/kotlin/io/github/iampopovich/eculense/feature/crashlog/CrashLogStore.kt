package io.github.iampopovich.eculense.feature.crashlog

import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Technical facts written above the stack trace. Never user data (no VIN, GPS, keys, car names). */
data class CrashHeader(
    val appVersion: String,
    val flavor: String,
    val androidRelease: String,
    val sdkInt: Int,
    val device: String,
)

/** One saved report: the file, its exception line (list title) and the time from its name. */
data class CrashReport(val file: File, val title: String, val atMs: Long)

/**
 * Local crash log in [dir] (files/crashes): one text file per uncaught exception, named by time so the names sort
 * chronologically, at most [keep] files (the oldest are deleted). Nothing leaves the phone unless the user shares a
 * report. Content = [CrashHeader] + thread + stack trace; VIN-like tokens and API-key-like tokens in exception
 * messages are masked as a safety net.
 */
class CrashLogStore(
    private val dir: File,
    private val header: () -> CrashHeader,
    private val clock: () -> Long = System::currentTimeMillis,
    private val keep: Int = KEEP,
) {
    fun write(thread: Thread, error: Throwable): File {
        val now = clock()
        dir.mkdirs()
        var file = File(dir, fileName(now))
        var n = 1
        while (file.exists()) file = File(dir, fileName(now).removeSuffix(".txt") + "-${n++}.txt")
        file.writeText(format(header(), thread.name, error, now))
        files().drop(keep).forEach { it.delete() }
        return file
    }

    /** Newest first. */
    fun files(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.name }

    fun reports(): List<CrashReport> = files().map { f ->
        val text = runCatching { f.readText() }.getOrDefault("")
        CrashReport(f, title(text) ?: f.name, timeOf(f.name) ?: f.lastModified())
    }

    fun clear() {
        files().forEach { it.delete() }
    }

    companion object {
        const val DIR = "crashes"
        const val KEEP = 20
        private const val NAME_PATTERN = "yyyyMMdd-HHmmss-SSS"

        private fun fileName(atMs: Long) = SimpleDateFormat(NAME_PATTERN, Locale.US).format(Date(atMs)) + ".txt"

        private fun timeOf(name: String): Long? =
            runCatching { SimpleDateFormat(NAME_PATTERN, Locale.US).parse(name.take(NAME_PATTERN.length))?.time }.getOrNull()

        fun format(header: CrashHeader, threadName: String, error: Throwable, atMs: Long): String {
            val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
            return buildString {
                appendLine("ECULense ${header.appVersion} (${header.flavor})")
                appendLine("Time: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date(atMs))}")
                appendLine("Android ${header.androidRelease} (API ${header.sdkInt})")
                appendLine("Device: ${header.device}")
                appendLine("Thread: $threadName")
                appendLine()
                append(mask(trace))
            }
        }

        /** The exception line: the first non-blank line after the header block. */
        fun title(text: String): String? =
            text.lines().dropWhile { it.isNotBlank() }.firstOrNull { it.isNotBlank() }?.trim()

        // VIN: 17 characters of A-Z (without I, O, Q) and digits, as a separate token.
        private val VIN = Regex("(?<![A-Za-z0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])")
        // API keys of the supported providers (sk-..., sk-or-..., AIza..., Bearer tokens).
        private val KEY = Regex("(sk-[A-Za-z0-9_\\-]{8,}|AIza[A-Za-z0-9_\\-]{20,}|Bearer\\s+[A-Za-z0-9._\\-]{8,})")

        fun mask(text: String): String = text
            .replace(KEY, "<key>")
            .replace(VIN) { m -> if (m.value.any(Char::isLetter) && m.value.any(Char::isDigit)) "<vin>" else m.value }
    }
}
