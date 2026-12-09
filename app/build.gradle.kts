import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Release signing is read from an untracked keystore.properties at the repo root:
//   storeFile=/home/you/.android/hearth-release.p12   (PKCS12 or JKS)
//   storePassword=...
//   keyAlias=launcher
//   keyPassword=...
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use(::load)
}

// Release version comes from -Phearth.version=X.Y.Z (CI passes the git tag without its
// leading "v"). versionCode is derived from it so every release upgrades the previous one:
// 1.2.3 -> 1_002_003. Local builds default to 0.0.0-dev / versionCode 1.
val hearthVersion: String = providers.gradleProperty("hearth.version").getOrElse("0.0.0-dev")
val hearthVersionCode: Int = run {
    val match = Regex("""^(\d+)\.(\d+)\.(\d+)$""").matchEntire(hearthVersion)
        ?: return@run 1
    val (major, minor, patch) = match.destructured.toList().map(String::toInt)
    require(minor < 1000 && patch < 1000) { "minor/patch must be < 1000: $hearthVersion" }
    major * 1_000_000 + minor * 1_000 + patch
}

// CI sets -Phearth.requireReleaseSigning=true so a missing keystore fails the build instead
// of silently producing a debug-signed release.
val requireReleaseSigning = providers.gradleProperty("hearth.requireReleaseSigning").orNull == "true"
if (requireReleaseSigning && keystoreProps.isEmpty) {
    throw GradleException("hearth.requireReleaseSigning is set but keystore.properties is missing")
}

android {
    namespace = "art.calebstew.launcher"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0" // keep in sync with flake.nix

    defaultConfig {
        applicationId = "art.calebstew.launcher"
        minSdk = 31
        targetSdk = 37
        versionCode = hearthVersionCode
        versionName = hearthVersion
    }

    signingConfigs {
        if (keystoreProps.isNotEmpty()) {
            create("release") {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without keystore.properties, sign with the debug key so `installRelease` works
            // for trying optimised builds (debug Compose builds are noticeably janky).
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }

    // Robolectric tests (the Compose ones) need the app's resources.
    testOptions { unitTests { isIncludeAndroidResources = true } }

    lint {
        // Lint main sources only: analysing the test source sets was ~16 s of each CI run.
        ignoreTestSources = true
        // User-visible text lives in res/values/strings.xml. These only see XML, Views and
        // the resources themselves; Compose Text("...") is caught by HardcodedTextTest.
        error += listOf(
            "HardcodedText",
            "SetTextI18n",
            "MissingQuantity",
            "ImpliedQuantity",
            "StringFormatCount",
            "StringFormatMatches",
            "StringFormatInvalid",
            "UnusedQuantity",
        )
    }
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
    // Real org.json for JVM unit tests (android.jar only has stubs).
    testImplementation(libs.orgjson)
    // Compose layout and touch tests on the JVM (Robolectric).
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    // The empty activity those tests are hosted in.
    debugImplementation(libs.compose.ui.test.manifest)
}
