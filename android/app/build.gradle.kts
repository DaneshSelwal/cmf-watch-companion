plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// One permanent signing key, so new builds install over old ones and keep the app's data.
// CI: SIGNING_KEYSTORE (path) + SIGNING_PASSWORD from repo secrets. Local: ../secrets/ (git-ignored).
val signingStore: File = System.getenv("SIGNING_KEYSTORE")?.let { file(it) }
    ?: rootProject.file("../secrets/cmf-companion-release.jks")
val signingPassword: String? = System.getenv("SIGNING_PASSWORD")
    ?: rootProject.file("../secrets/keystore_password.txt").takeIf { it.exists() }?.readText()?.trim()
val hasStableKey = signingStore.exists() && !signingPassword.isNullOrEmpty()
if (System.getenv("CI") != null && !hasStableKey) {
    throw GradleException("CI build without the permanent signing key: set SIGNING_KEYSTORE_B64 and SIGNING_PASSWORD secrets")
}

android {
    namespace = "io.github.daneshselwal.cmfcompanion"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.daneshselwal.cmfcompanion"
        minSdk = 33
        targetSdk = 35
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionName = "0.1.0"
        // Only 64-bit ARM phones (the Nothing Phone): keeps Flutter's engine to one copy.
        ndk { abiFilters += "arm64-v8a" }
    }
    // The NDK Flutter installs; needed to strip debug symbols from Flutter's engine (otherwise ~350 MB).
    ndkVersion = "28.2.13676358"
    packaging {
        // Vulkan debugging layer Flutter's debug engine brings along; not needed on the phone.
        jniLibs { excludes += "**/libVkLayer_khronos_validation.so" }
    }

    signingConfigs {
        if (hasStableKey) create("stable") {
            storeFile = signingStore
            storePassword = signingPassword
            keyAlias = "cmfcompanion"
            keyPassword = signingPassword
        }
    }
    buildTypes {
        getByName("debug") {
            if (hasStableKey) signingConfig = signingConfigs.getByName("stable")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation(project(":flutter"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // Newest Health Connect client that builds with compileSdk 35 / AGP 8.7 (1.1.0 needs 36 / 8.9).
    implementation("androidx.health.connect:connect-client:1.1.0-alpha12")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
}
