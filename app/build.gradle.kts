import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Version is read from version.properties (gitignored, bumped by
// scripts/bin/android-release) so release bumps don't dirty the tracked
// build.gradle.kts. See configs/agents/skills/android-build-files.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}

// Machine-local build configuration (never tracked; template:
// local.properties.example at the repo root). It lives at
// ~/.config/movie-player/local.properties so every checkout and
// worktree on the machine shares one file. The build fails without
// it rather than silently running on placeholder values.
val machineConfig = Properties().apply {
    val f = File(System.getProperty("user.home"), ".config/movie-player/local.properties")
    if (!f.isFile) {
        throw GradleException(
            "Missing machine-local build config: ${f.path}\n" +
                "Copy local.properties.example to that path and fill in real values."
        )
    }
    f.inputStream().use { load(it) }
}
fun machineConfigPath(key: String): File {
    val raw = machineConfig.getProperty(key)
        ?: throw GradleException(
            "Machine-local build config is missing required key: $key\n" +
                "See local.properties.example at the repo root."
        )
    val expanded = if (raw.startsWith("~")) {
        File(System.getProperty("user.home"), raw.drop(1).trimStart('/'))
    } else {
        File(raw)
    }
    if (!expanded.isFile) {
        throw GradleException(
            "Machine-local build config key $key points at a file that " +
                "does not exist: ${expanded.path}"
        )
    }
    return expanded
}
val debugKeystore = machineConfigPath("movieplayer.debugKeystore")

android {
    namespace = "com.connor.movieplayer"
    compileSdk = 35
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.connor.movieplayer"
        minSdk = 24
        targetSdk = 35
        versionCode = (versionProps.getProperty("versionCode") ?: "1").toInt()
        versionName = versionProps.getProperty("versionName") ?: "1.0"
        vectorDrawables { useSupportLibrary = true }
        // Content hash of the app source, passed by scripts/android-release as
        // -Papp.sourceHash. Baked into the APK so the release script can verify
        // the built APK matches the source it was invoked against (see
        // read_apk_source_hash). Defaults to "dev" for normal local builds.
        buildConfigField(
            "String",
            "SOURCE_HASH",
            "\"SRCHASH:" + providers.gradleProperty("app.sourceHash").getOrElse("dev") + "\""
        )
    }

    signingConfigs {
        // Explicit debug signing from the machine-local config, so the
        // keystore (the install identity) is never a silent default.
        getByName("debug") {
            storeFile = debugKeystore
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time (Instant/OffsetDateTime in the sync timestamps and
        // telemetry) on the API 24/25 floor via desugared JDK libraries.
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }

    // Robolectric Compose UI tests (ClipNameRowTest) need resources + manifest.
    // One JVM per test class: Robolectric sandboxes share global state
    // (Espresso idling singletons, coroutines debug probes, the default
    // dispatcher's executor) that a class can leave loaded for the next,
    // which showed up as AppNotIdle cascades in full-suite runs.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.setForkEvery(1) }
        }
    }

    buildFeatures { compose = true; buildConfig = true }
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
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")

    // HTTP client for direct CouchDB playback sync
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Current TLS engine for the API 24 floor (Android 7's platform TLS
    // cannot complete handshakes against current certificates). Bundled
    // roots come from assets/cacert.pem; see docs/bundled-ca-roots.md.
    implementation("org.conscrypt:conscrypt-android:2.10.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")

    testImplementation("junit:junit:4.13.2")

    // Robolectric + Compose UI tests (see android-dev skill, self-verification
    // rung 1): render and drive composables on the JVM.
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.test.ext:junit:1.2.1")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    // Desugared java.time for the API 24/25 minSdk floor.
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    // Media3 (ExoPlayer + Media session)
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("androidx.media3:media3-session:1.5.1")
    implementation("androidx.media3:media3-common:1.5.1")
}

// Robolectric's app setup instantiates org.conscrypt.OpenSSLProvider when
// it finds the Conscrypt class on the unit-test classpath, and that class
// init loads a JNI library that only exists on Android, which failed every
// unit test. Unit tests exercise the app logic on the JVM, not the native
// TLS engine, so Conscrypt stays out of the unit-test classpaths only;
// APK packaging is untouched. install()'s catch handles the missing class.
configurations.matching { it.name.contains("UnitTest") }.all {
    exclude(group = "org.conscrypt", module = "conscrypt-android")
}

