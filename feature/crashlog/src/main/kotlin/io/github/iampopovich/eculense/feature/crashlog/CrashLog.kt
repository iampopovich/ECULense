package io.github.iampopovich.eculense.feature.crashlog

import android.content.Context
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File

/** Installs the local crash log; called first thing in Application.onCreate (every process). */
object CrashLog {
    fun store(context: Context, appVersion: String, flavor: String): CrashLogStore =
        CrashLogStore(File(context.filesDir, CrashLogStore.DIR), header = {
            CrashHeader(
                appVersion = appVersion,
                flavor = flavor,
                androidRelease = Build.VERSION.RELEASE ?: "?",
                sdkInt = Build.VERSION.SDK_INT,
                device = listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }.joinToString(" "),
            )
        })

    /**
     * The report is written before the previous handler runs (system dialog, process kill), so it is on disk even when
     * the process dies right after. A failure while writing never hides the original crash.
     */
    fun install(context: Context, appVersion: String, flavor: String) {
        val store = store(context.applicationContext, appVersion, flavor)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { store.write(thread, error) }
            previous?.uncaughtException(thread, error)
        }
    }
}

/** Own provider class so this feature's authority never clashes with another feature's FileProvider. */
class CrashLogFileProvider : FileProvider()
