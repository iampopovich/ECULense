plugins {
    id("ecu.android.feature")
}

// Local crash log (P7): uncaught-exception writer installed by the Application + the «Crash log» screen in the Settings
// hub. Removable: drop this module from settings.gradle.kts/app, its line in AppModules and CrashLog.install in
// EcuLenseApplication.
dependencies {
    implementation(libs.androidx.core.ktx) // FileProvider for sharing one report
}
