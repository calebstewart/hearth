// Generates app/src/main/generated/baselineProfiles/baseline-prof.txt (and the startup profile) by
// running BaselineProfileGenerator's journeys on a device, and measures start-up with
// StartupBenchmark. See "Baseline profile" in the README: run it on the emulator
// (scripts/emulator.sh profile, or the baseline-profile label in CI).
plugins {
    alias(libs.plugins.android.test)
    alias(libs.plugins.androidx.baselineprofile)
}

android {
    namespace = "art.calebstew.launcher.baselineprofile"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0" // keep in sync with flake.nix

    defaultConfig {
        // Baseline profiles are installed (and generated) from API 28; the app's own minSdk
        // is higher anyway.
        minSdk = 31
        targetSdk = 37
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    targetProjectPath = ":app"
}

kotlin {
    jvmToolchain(21)
}

baselineProfile {
    // A device that is already running: the emulator from scripts/emulator.sh, which keeps
    // adb (and so Gradle) away from any phone. Gradle managed devices would download their
    // own system image, which the read-only Nix SDK can't take.
    useConnectedDevices = true
}

dependencies {
    implementation(libs.androidx.test.ext.junit)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}
