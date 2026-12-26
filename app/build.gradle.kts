plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// versionCode = number of git commits (section 10.1 of the plan).
val gitCommitCount: Int = providers.exec {
    commandLine("git", "rev-list", "--count", "HEAD")
    isIgnoreExitValue = true
}.standardOutput.asText.map { it.trim().toIntOrNull() ?: 1 }.getOrElse(1)

val releaseKeystoreFile = file(
    System.getenv("HORIGIN_KS_FILE")
        ?: (System.getenv("HOME") + "/.horigin/keystore/horigin-release.jks"),
)
val hasReleaseSigning = releaseKeystoreFile.isFile &&
    !System.getenv("HORIGIN_KS_PASS").isNullOrEmpty() &&
    !System.getenv("HORIGIN_KEY_ALIAS").isNullOrEmpty() &&
    !System.getenv("HORIGIN_KEY_PASS").isNullOrEmpty()

android {
    // Only what the app speaks: with the libraries' 80 languages inside, a phone set to Chinese, then Vietnamese, got English.
    androidResources { localeFilters += listOf("en", "vi") }

    namespace = "com.horigin.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.horigin.app"
        minSdk = 30
        targetSdk = 37
        versionCode = maxOf(gitCommitCount, 144)
        versionName = "1.1.0"
    }

    signingConfigs {
        create("release") {
            // Secrets come from the environment only (~/.horigin/secrets.env or GitHub Actions Secrets).
            storeFile = releaseKeystoreFile
            storePassword = System.getenv("HORIGIN_KS_PASS")
            keyAlias = System.getenv("HORIGIN_KEY_ALIAS")
            keyPassword = System.getenv("HORIGIN_KEY_PASS")
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = true
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.11.0")
    implementation("androidx.savedstate:savedstate:1.5.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // Blur behind the drop card (overlay/BackdropBlur.kt); there is no public API for a part of a window.
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.2")

    // Which hand holds the phone (grip/GripSense.kt); does nothing on other makers' phones.
    implementation("com.hihonor.mcs:smartgripkit:1.0.0.302")

    testImplementation("junit:junit:4.13.2")
    // The real one: the android.jar of unit tests only has empty stubs.
    testImplementation("org.json:json:20250517")
}
