import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version is read from version.properties (gitignored, bumped by
// the release script) so release bumps don't dirty the tracked
// build.gradle.kts. See configs/agents/skills/android-build-files.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}


apply(from = rootProject.file("../the private build's secrets wiring"))

fun buildSecret(property: String, extract: String): String =
    (extra["buildSecretLiteral"] as groovy.lang.Closure<*>).call(property, extract) as String


android {
    namespace = "com.connor.devqueuemanager"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.connor.devqueuemanager"
        minSdk = 26
        targetSdk = 35
        versionCode = (versionProps.getProperty("versionCode") ?: "1").toInt()
        versionName = versionProps.getProperty("versionName") ?: "1.0"
        vectorDrawables { useSupportLibrary = true }

        // Dev session queue API (the queue server).
        // Client of the same backend the web page uses; never talks to
        // the database directly and never launches/stops sessions (the daemon
        // does). The viewer key is user-entered in the app's settings and
        // kept out of the repo.
        buildConfigField(
            "String",
            "DEV_QUEUE_API_KEY",
            buildSecret("devQueueViewerKey", """["queue"]["viewerKey"]""")
        )

        // GLM/Z.ai coding-plan quota (the public quota-monitor endpoint).
        // The key is user-entered in the app's settings and kept out of
        // the repo. Sent RAW in
        // the Authorization header, not Bearer.
        buildConfigField(
            "String",
            "ZAI_API_KEY",
            buildSecret("zaiQuotaKey", """["build"]["quotaKey"]""")
        )

        // E2E builds (the e2e runner always passes -Papp.e2e=true)
        // point BOTH backends at the scenario's local test doubles on the
        // host loopback alias instead of the live APIs, so write tests never
        // touch the user's real queue and the undocumented quota endpoint is
        // never hammered. Cleartext to 10.0.2.2 only is allowed for every
        // build via network_security_config.xml (harmless off-emulator).
        val e2e = providers.gradleProperty("app.e2e").orNull == "true"
        buildConfigField(
            "String",
            "DEV_QUEUE_BASE_URL",
            if (e2e) "\"http://10.0.2.2:8791/dev-queue/\""
            else "\"https://queue.example.com/\""
        )
        buildConfigField(
            "String",
            "ZAI_QUOTA_URL",
            if (e2e) "\"http://10.0.2.2:8791/api/monitor/usage/quota/limit\""
            else "\"https://api.z.ai/api/monitor/usage/quota/limit\""
        )

        // Content hash of the app source, passed by scripts/android-release as
        // -Papp.sourceHash. Baked into the APK so the release script can verify
        // the built APK matches the source it was invoked against. Defaults to
        // "dev" for normal local builds.
        buildConfigField(
            "String",
            "SOURCE_HASH",
            "\"SRCHASH:" + providers.gradleProperty("app.sourceHash").getOrElse("dev") + "\""
        )
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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

    // Rung 1 self-verification: Compose UI tests under Robolectric
    // (existence asserts only, see the clock Robolectric learning).
    testImplementation("junit:junit:4.13.2")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
