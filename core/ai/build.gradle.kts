plugins {
    id("ecu.android.library")
    alias(libs.plugins.kotlin.serialization)
    // AI chat history has its own database ai_chat.db (removed together with the module).
    id("ecu.android.room")
}

dependencies {
    // AppLanguage: the answer language is read from the current app locale on every question.
    implementation(project(":core:model"))
    // Keystore cipher for API keys (shared module; the AI package re-exports it as typealiases).
    api(project(":core:secrets"))
    // The shared assistant: connection, chat, experts, memory, screens. The features use its screens directly.
    api("io.github.iampopovich:aikit")
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)
    androidTestImplementation(libs.androidx.room.testing)
}
