package io.github.iampopovich.eculense

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import io.github.iampopovich.eculense.core.backup.recoverInterruptedRestore
import io.github.iampopovich.eculense.feature.crashlog.CrashLog
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin

class EcuLenseApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // P7: local crash log first (every process), chained before the previous handler. Stack traces only.
        CrashLog.install(this, BuildConfig.VERSION_NAME, BuildConfig.FLAVOR)
        // Helper processes (the `:bench` local model test — native code may crash or eat memory)
        // do not bring up the app graph: no WorkManager or database there, Koin is not needed.
        if (!isMainProcess()) return
        // D2: before anything opens the database — drop or finish a restore the previous process did not live through.
        recoverInterruptedRestore(this)
        startKoin {
            androidLogger()
            androidContext(this@EcuLenseApplication)
            modules(appModules)
        }
    }

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) {
            getProcessName()
        } else {
            getSystemService(ActivityManager::class.java)?.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name == null || name == packageName
    }
}
