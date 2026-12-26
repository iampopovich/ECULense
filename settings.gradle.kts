pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.mik3y")
                includeGroup("com.github.iampopovich")
            }
        }
    }
}

rootProject.name = "ECULense"
// Optional, for working on the assistant library together with the app: aikit.dir in local.properties points to a clone
// of android-ai-kit, which then replaces the released version from gradle/libs.versions.toml.
java.util.Properties().apply { file("local.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
    .getProperty("aikit.dir")?.let { dir ->
        includeBuild(dir) {
            dependencySubstitution { substitute(module("com.github.iampopovich:android-ai-kit")).using(project(":aikit")) }
        }
    }
include(":app")
include(":core:model")
include(":core:ui")
include(":core:navigation")
include(":core:obd")
include(":core:obdtext")
include(":core:bluetooth")
include(":core:usb")
include(":core:wifi")
include(":core:ble")
include(":core:service")
include(":core:database")
include(":core:data")
include(":core:demo")
include(":core:carscanner")
include(":core:analytics")
include(":core:analyticstext")
include(":core:ai")
include(":core:aitools")
include(":core:datapacks")
include(":core:vehicledb")
include(":core:dtcdb")
include(":core:obdb")
include(":core:background")
include(":core:backup")
include(":core:sensors")
include(":core:secrets")
include(":core:mqtt")
include(":feature:dashboard")
include(":feature:connect")
include(":feature:obdlog")
include(":feature:cardata")
include(":feature:pitstop")
include(":feature:settings")
include(":feature:dtc")
include(":feature:sessions")
include(":feature:car")
include(":feature:stats")
include(":feature:analysis")
include(":feature:aisettings")
include(":feature:aichat")
include(":feature:datapacks")
include(":feature:maintenance")
include(":feature:backup")
include(":feature:health")
include(":feature:fuel")
include(":feature:widget")
include(":feature:mqtt")
include(":feature:crashlog")

