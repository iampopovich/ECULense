package io.github.iampopovich.eculense.feature.crashlog

import io.github.iampopovich.eculense.core.model.AppBuild
import io.github.iampopovich.eculense.core.navigation.CrashLogDestination
import io.github.iampopovich.eculense.core.navigation.Hub
import io.github.iampopovich.eculense.core.navigation.HubEntry
import org.koin.android.ext.koin.androidContext
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.core.module.dsl.viewModel
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.navigation3.navigation

/**
 * «Crash log» (P7): an item of the Settings hub right above «About». The writer itself is installed by the Application
 * ([CrashLog.install]); removing this module removes both.
 */
@OptIn(KoinExperimentalAPI::class)
val crashLogModule = module {
    single {
        val build = getOrNull<AppBuild>()
        CrashLog.store(androidContext(), build?.versionName ?: "?", build?.flavor ?: "?")
    }
    viewModel { CrashLogViewModel(get()) }
    navigation<CrashLogDestination> { CrashLogRoute() }
    single(named("crashlog-hub")) {
        HubEntry(Hub.SETTINGS, CrashLogDestination, R.string.crashlog_title, R.string.crashlog_hub_subtitle, R.drawable.ic_crashlog, order = 89)
    }
}
