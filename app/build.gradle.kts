import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version is read from version.properties (gitignored, bumped by the
// release script) so release bumps don't dirty the tracked
// build.gradle.kts.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

android {
    namespace = "com.connor.devqueuemanager"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.connor.devqueuemanager"
        minSdk = 24
        targetSdk = 35
        versionCode = (versionProps.getProperty("versionCode") ?: "1").toInt()
        versionName = versionProps.getProperty("versionName") ?: "1.0"
        vectorDrawables { useSupportLibrary = true }

        // No secrets and no personal hosts here: the queue server URL,
        // the viewer key, and the Z.ai quota key are entered in the
        // app's Settings screen and stored app-private
        // (SettingsStore), so they survive app updates. A fresh build
        // from this repo starts on the setup card.

        // Content hash of the app source, passed by the release script
        // as -Papp.sourceHash. Baked into the APK so the release script
        // can verify the built APK matches the source it was invoked
        // against. Defaults to "dev" for normal local builds.
        buildConfigField(
            "String",
            "SOURCE_HASH",
            "\"SRCHASH:" + providers.gradleProperty("app.sourceHash").getOrElse("dev") + "\""
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // The release script ships this variant: debug-signed so
            // it installs with the same key as the deployed build and
            // android-release's signature gate still applies (unsigned
            // release APKs produce app-release-unsigned.apk, which the
            // release script can neither find nor install).
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time (GlmQuota, QueueState) on minSdk 24: desugar the
        // JDK APIs down to the minSdk instead of rewriting call sites.
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }

    buildFeatures { compose = true; buildConfig = true }
    testOptions {
        // Robolectric needs the resource table on the JVM.
        unitTests { isIncludeAndroidResources = true }
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.unifiedpush.android:connector:3.0.10")
    implementation("androidx.lifecycle:lifecycle-process:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // HTTP client for the dev session queue API.
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // Self-verification: Compose UI tests under Robolectric
    // (existence asserts only; JVM-runnable, no device needed).
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
