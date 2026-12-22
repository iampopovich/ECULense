package io.github.iampopovich.eculense.core.datapacks

import org.koin.android.ext.koin.androidContext
import org.koin.dsl.bind
import org.koin.dsl.module
import java.io.File

/**
 * filesDir/packs; post-processors (OBDex index, etc.) are registered by reader modules as PackPostProcessor. The models
 * of the AI assistant live in the same directory (android-ai-kit, AiStorage.modelsDirectory) under ids `model-*`.
 */
val dataPacksModule = module {
    single { PackStore(File(androidContext().filesDir, "packs")) }
    single<PackHttp> { UrlConnectionHttp() }
    single { PackInstaller(get(), get(), getAll()) }
    single<PackDbOpener> { AndroidPackDb }
    single(createdAtStart = true) { DataPacks(androidContext(), get(), get()).also { it.scheduleUpdateCheck() } } bind DataPackService::class
}
