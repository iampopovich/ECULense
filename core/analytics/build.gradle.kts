plugins {
    id("ecu.jvm.library")
}

dependencies {
    api(project(":core:model"))
    // PID decoding ranges (PidRanges) for dropping physically impossible readings (Q4); both modules are pure JVM.
    implementation(project(":core:obd"))
}
